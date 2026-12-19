package com.storefront.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.storefront.testsupport.IntegrationTest;

/** F4 and NFR-8a: one client cannot fill the sessions table by starting sessions in a loop. */
@IntegrationTest
@TestPropertySource(properties = "storefront.rate-limit.session-create-per-minute=3")
class SessionRateLimitIT {

	@Autowired
	MockMvc mvc;
	@Autowired
	JdbcClient jdbc;
	@Autowired
	com.storefront.common.ratelimit.FixedWindowRateLimiter sessionCreateLimiter;

	@BeforeEach
	void clean() {
		jdbc.sql("TRUNCATE guest_session CASCADE").update();
	}

	/** Pretends the request came from the given client address. Each test uses its own so tests do not share a allowance. */
	private static RequestPostProcessor from(String address) {
		return request -> {
			request.setRemoteAddr(address);
			return request;
		};
	}

	private long sessionCount() {
		return jdbc.sql("SELECT count(*) FROM guest_session").query(Long.class).single();
	}

	@Test
	void theFourthNewSessionFromOneAddressIsRefusedWithRetryAfter() throws Exception {
		for (int i = 0; i < 3; i++) {
			mvc.perform(post("/api/v1/session").with(from("10.20.0.1"))).andExpect(status().isCreated());
		}

		mvc.perform(post("/api/v1/session").with(from("10.20.0.1")))
			.andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("RATE_LIMITED"))
			.andExpect(header().exists("Retry-After"))
			.andExpect(header().doesNotExist("Set-Cookie"));
		assertThat(sessionCount()).as("the refused request created nothing").isEqualTo(3);
	}

	@Test
	void retryAfterIsAPositiveNumberOfSecondsNoLongerThanTheWindow() throws Exception {
		for (int i = 0; i < 3; i++) {
			mvc.perform(post("/api/v1/session").with(from("10.20.0.2")));
		}
		MvcResult blocked = mvc.perform(post("/api/v1/session").with(from("10.20.0.2"))).andReturn();

		long seconds = Long.parseLong(blocked.getResponse().getHeader("Retry-After"));
		assertThat(seconds).isBetween(1L, 60L);
	}

	@Test
	void otherAddressesAreNotAffected() throws Exception {
		for (int i = 0; i < 4; i++) {
			mvc.perform(post("/api/v1/session").with(from("10.20.0.3")));
		}

		mvc.perform(post("/api/v1/session").with(from("10.20.0.4"))).andExpect(status().isCreated());
	}

	@Test
	void visitorsWhoAlreadyHaveASessionAreNeverCounted() throws Exception {
		MvcResult first = mvc.perform(post("/api/v1/session").with(from("10.20.0.5"))).andExpect(status().isCreated()).andReturn();
		String setCookie = first.getResponse().getHeader("Set-Cookie");
		Cookie cookie = new Cookie("__Host-sid", setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';')));

		// many shoppers behind one address (an office, a mobile carrier) keep working once they have a session
		for (int i = 0; i < 20; i++) {
			mvc.perform(post("/api/v1/session").with(from("10.20.0.5")).cookie(cookie)).andExpect(status().isOk());
			mvc.perform(get("/api/v1/session").with(from("10.20.0.5")).cookie(cookie)).andExpect(status().isOk());
		}
		assertThat(sessionCount()).isEqualTo(1);
	}

	@Test
	void theLimitOnlyAppliesToStartingSessionsNotToBrowsing() throws Exception {
		for (int i = 0; i < 4; i++) {
			mvc.perform(post("/api/v1/session").with(from("10.20.0.6")));
		}

		mvc.perform(get("/api/v1/products").with(from("10.20.0.6"))).andExpect(status().isOk());
		mvc.perform(get("/api/v1/session").with(from("10.20.0.6"))).andExpect(status().isOk());
	}
}
