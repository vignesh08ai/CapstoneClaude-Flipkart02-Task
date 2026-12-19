package com.storefront.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.storefront.testsupport.IntegrationTest;

/**
 * Sessions under simultaneous use (NFR-8a, NFR-3). Real shoppers open several tabs and a busy shop has many visitors
 * at once, so session creation and renewal must stay correct when requests overlap.
 */
@IntegrationTest
@org.junit.jupiter.api.Timeout(value = 120, unit = TimeUnit.SECONDS) // a deadlock must fail the test, never hang the build
class SessionConcurrencyIT {

	static final int THREADS = 16;

	@Autowired
	MockMvc mvc;
	@Autowired
	JdbcClient jdbc;

	@BeforeEach
	void clean() {
		jdbc.sql("TRUNCATE guest_session CASCADE").update();
	}

	/** Runs the tasks at the same moment on separate threads and returns their results. */
	private <T> List<T> inParallel(int count, java.util.function.IntFunction<Callable<T>> task) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(THREADS);
		// Only as many tasks as there are threads can be waiting at the starting line at once. Waiting for
		// more would never finish, because the extra tasks cannot start until a thread is free.
		CountDownLatch ready = new CountDownLatch(Math.min(count, THREADS));
		CountDownLatch go = new CountDownLatch(1);
		List<Future<T>> futures = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			Callable<T> work = task.apply(i);
			futures.add(pool.submit(() -> {
				ready.countDown();
				go.await();
				return work.call();
			}));
		}
		if (!ready.await(30, TimeUnit.SECONDS)) {
			pool.shutdownNow();
			throw new AssertionError("the test threads did not start; the test itself is broken");
		}
		go.countDown();
		List<T> results = new ArrayList<>();
		try {
			for (Future<T> f : futures) {
				results.add(f.get(60, TimeUnit.SECONDS));
			}
		}
		finally {
			pool.shutdownNow();
		}
		return results;
	}

	private static String tokenOf(MockHttpServletResponse response) {
		String cookie = response.getHeader("Set-Cookie");
		return cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
	}

	@Test
	void manyVisitorsStartingSessionsAtOnceEachGetTheirOwnDistinctSession() throws Exception {
		AtomicInteger n = new AtomicInteger();
		List<MockHttpServletResponse> responses = inParallel(60, (i) -> () -> mvc.perform(post("/api/v1/session").with((request) -> {
			int k = n.incrementAndGet();
			request.setRemoteAddr("10.55." + (k / 250) + "." + (k % 250 + 1)); // each visitor has their own address
			return request;
		})).andReturn().getResponse());

		assertThat(responses).allSatisfy((r) -> assertThat(r.getStatus()).isEqualTo(201));
		Set<String> tokens = new HashSet<>();
		Set<String> csrf = new HashSet<>();
		for (MockHttpServletResponse r : responses) {
			tokens.add(tokenOf(r));
			csrf.add(com.jayway.jsonpath.JsonPath.read(contentOf(r), "$.csrfToken"));
		}
		assertThat(tokens).as("no two visitors share a session token").hasSize(60);
		assertThat(csrf).as("no two visitors share a CSRF token").hasSize(60);
		assertThat(jdbc.sql("SELECT count(*) FROM guest_session").query(Long.class).single()).isEqualTo(60);
	}

	private static String contentOf(MockHttpServletResponse r) {
		try {
			return r.getContentAsString();
		}
		catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	@Test
	void sameVisitorInManyTabsAtTheMomentOfRenewalIsRenewedOnceAndNeverBroken() throws Exception {
		MockHttpServletResponse started = mvc.perform(post("/api/v1/session")).andReturn().getResponse();
		Cookie cookie = new Cookie("__Host-sid", tokenOf(started));
		// the session is due for renewal, so every tab will try to renew it together
		jdbc.sql("UPDATE guest_session SET last_seen_at = now() - interval '3 hours', expires_at = now() + interval '1 day'").update();

		List<MockHttpServletResponse> responses = inParallel(40, (i) -> () -> mvc.perform(get("/test-support/session").cookie(cookie)).andReturn().getResponse());

		assertThat(responses).allSatisfy((r) -> assertThat(r.getStatus()).as("no tab gets an error while the session is being renewed").isEqualTo(200));
		assertThat(jdbc.sql("SELECT count(*) FROM guest_session").query(Long.class).single()).as("still exactly one session").isEqualTo(1);
		Instant expires = jdbc.sql("SELECT expires_at FROM guest_session").query((rs, i) -> rs.getObject(1, OffsetDateTime.class).toInstant()).single();
		assertThat(expires).as("renewed to a full 30 days").isAfter(Instant.now().plusSeconds(29L * 24 * 3600));
		// every tab that renewed was told to refresh its cookie, with the same token
		for (MockHttpServletResponse r : responses) {
			String refreshed = r.getHeader("Set-Cookie");
			if (refreshed != null) {
				assertThat(refreshed).startsWith("__Host-sid=" + cookie.getValue() + ";");
			}
		}
	}

	@Test
	void endingASessionWhileOtherTabsAreUsingItDoesNotCrashAnyone() throws Exception {
		MockHttpServletResponse started = mvc.perform(post("/api/v1/session")).andReturn().getResponse();
		Cookie cookie = new Cookie("__Host-sid", tokenOf(started));
		String csrf = com.jayway.jsonpath.JsonPath.read(contentOf(started), "$.csrfToken");

		List<Integer> statuses = inParallel(30, (i) -> () -> (i == 15
				? mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/v1/session").cookie(cookie).header("X-CSRF-Token", csrf))
				: mvc.perform(get("/test-support/session").cookie(cookie))).andReturn().getResponse().getStatus());

		// each request either saw the session (200 / 204) or found it already gone (401), and nothing else
		assertThat(statuses).allSatisfy((s) -> assertThat(s).isIn(200, 204, 401));
		assertThat(statuses).contains(204);
		assertThat(jdbc.sql("SELECT count(*) FROM guest_session").query(Long.class).single()).isZero();
	}

	@Test
	void theRateLimiterNeverLetsMoreThroughThanItsLimitEvenUnderPressure() throws Exception {
		// 12 clients, each firing 40 requests at once from a single address; the limit is 20 a minute per address
		int clients = 12;
		AtomicInteger created = new AtomicInteger();
		AtomicInteger refused = new AtomicInteger();
		inParallel(clients * 40, (i) -> () -> {
			int status = mvc.perform(post("/api/v1/session").with((request) -> {
				request.setRemoteAddr("10.99.1." + (i % clients + 1));
				return request;
			})).andReturn().getResponse().getStatus();
			(status == 201 ? created : refused).incrementAndGet();
			assertThat(status).isIn(201, 429);
			return status;
		});

		assertThat(created.get()).as("each of the 12 addresses gets exactly its 20, never more").isEqualTo(clients * 20);
		assertThat(refused.get()).isEqualTo(clients * 20);
		assertThat(jdbc.sql("SELECT count(*) FROM guest_session").query(Long.class).single()).isEqualTo(clients * 20);
	}
}
