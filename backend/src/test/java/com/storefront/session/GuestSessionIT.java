package com.storefront.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.servlet.http.Cookie;

import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.storefront.testsupport.IntegrationTest;

/** T07: guest session, cookie security and CSRF protection (NFR-8a); the session is what keeps a cart between visits (FR-2.3). */
@IntegrationTest
class GuestSessionIT {

	static final String COOKIE = "__Host-sid";
	static final String SESSION_URL = "/api/v1/session";

	@Autowired
	MockMvc mvc;
	@Autowired
	JdbcClient jdbc;
	@Autowired
	GuestSessionService service;

	@BeforeEach
	void clean() {
		jdbc.sql("TRUNCATE guest_session CASCADE").update();
	}

	/** What a browser holds after starting a session. */
	record Started(String token, String csrf, String setCookie) {
		Cookie cookie() {
			return new Cookie(COOKIE, token);
		}
	}

	/** Every started session comes from its own client address, so the creation rate limit (tested in SessionRateLimitIT) never interferes. */
	private static final AtomicInteger NEXT_CLIENT = new AtomicInteger();

	private static RequestPostProcessor newClient() {
		int n = NEXT_CLIENT.incrementAndGet();
		return request -> {
			request.setRemoteAddr("10.77." + (n / 250) + "." + (n % 250 + 1));
			return request;
		};
	}

	private Started start() throws Exception {
		MvcResult result = mvc.perform(post(SESSION_URL).with(newClient())).andExpect(status().isCreated()).andReturn();
		String setCookie = result.getResponse().getHeader("Set-Cookie");
		String token = setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'));
		String csrf = JsonPath.read(result.getResponse().getContentAsString(), "$.csrfToken");
		return new Started(token, csrf, setCookie);
	}

	private long sessionCount() {
		return jdbc.sql("SELECT count(*) FROM guest_session").query(Long.class).single();
	}

	private MockHttpServletRequestBuilder request(HttpMethod method, String url) {
		return MockMvcRequestBuilders.request(method, url);
	}

	// ---- starting and reading a session ----

	@Test
	void lookingWithoutACookieCreatesNothing() throws Exception {
		mvc.perform(get(SESSION_URL))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.active").value(false))
			.andExpect(jsonPath("$.csrfToken").doesNotExist())
			.andExpect(header().doesNotExist("Set-Cookie"));
		assertThat(sessionCount()).isZero();
	}

	@Test
	void startingASessionSetsASecureCookieAndReturnsTheCsrfToken() throws Exception {
		MvcResult result = mvc.perform(post(SESSION_URL).with(newClient()))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.active").value(true))
			.andExpect(jsonPath("$.csrfToken").isNotEmpty())
			.andExpect(jsonPath("$.expiresAt").isNotEmpty())
			.andReturn();

		String cookie = result.getResponse().getHeader("Set-Cookie");
		assertThat(cookie).startsWith(COOKIE + "=");
		assertThat(cookie).contains("HttpOnly").contains("Secure").contains("SameSite=Lax").contains("Path=/");
		assertThat(cookie).doesNotContain("Domain="); // required by the __Host- prefix
		assertThat(cookie).contains("Max-Age=" + Duration.ofDays(30).toSeconds());
		assertThat(sessionCount()).isEqualTo(1);
	}

	@Test
	void theRawTokenIsNeverStored() throws Exception {
		Started started = start();

		String stored = jdbc.sql("SELECT encode(token_hash, 'hex') || ' ' || csrf_token || ' ' || id FROM guest_session")
			.query(String.class)
			.single();
		assertThat(stored).doesNotContain(started.token());
		// what is stored is the SHA-256 hash of the token
		long matches = jdbc.sql("SELECT count(*) FROM guest_session WHERE token_hash = :h")
			.param("h", SessionTokens.hash(started.token()))
			.query(Long.class)
			.single();
		assertThat(matches).isEqualTo(1);
	}

	@Test
	void sessionAndCsrfTokensAreDifferent() throws Exception {
		Started started = start();
		assertThat(started.csrf()).isNotEqualTo(started.token());
	}

	@Test
	void startingAgainWithTheCookieReturnsTheSameSession() throws Exception {
		Started started = start();

		mvc.perform(post(SESSION_URL).cookie(started.cookie()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.csrfToken").value(started.csrf()))
			.andExpect(header().doesNotExist("Set-Cookie"));
		assertThat(sessionCount()).isEqualTo(1);
	}

	@Test
	void readingWithTheCookieShowsTheSession() throws Exception {
		Started started = start();

		mvc.perform(get(SESSION_URL).cookie(started.cookie()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.active").value(true))
			.andExpect(jsonPath("$.csrfToken").value(started.csrf()));
	}

	@Test
	void eachVisitorGetsTheirOwnSession() throws Exception {
		Started a = start();
		Started b = start();

		assertThat(a.token()).isNotEqualTo(b.token());
		assertThat(a.csrf()).isNotEqualTo(b.csrf());
		assertThat(sessionCount()).isEqualTo(2);
	}

	@Test
	void sessionResponsesAreNeverCached() throws Exception {
		mvc.perform(post(SESSION_URL).with(newClient())).andExpect(header().string("Cache-Control", containsString("no-store")));
		mvc.perform(get(SESSION_URL)).andExpect(header().string("Cache-Control", containsString("no-store")));
	}

	// ---- protected endpoints: session required ----

	@Test
	void protectedEndpointNeedsASession() throws Exception {
		mvc.perform(get("/test-support/session"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));
	}

	@Test
	void protectedEndpointAcceptsTheSessionAndIdentifiesIt() throws Exception {
		Started started = start();
		String id = jdbc.sql("SELECT id::text FROM guest_session").query(String.class).single();

		mvc.perform(get("/test-support/session").cookie(started.cookie()))
			.andExpect(status().isOk())
			.andExpect(content().string(id));
	}

	@Test
	void forgedUnknownAndMalformedCookiesAreRejectedCleanly() throws Exception {
		start();
		for (String bad : new String[] { SessionTokens.generate(), "garbage", "", "x".repeat(5000),
				"'; DROP TABLE guest_session; --" }) {
			mvc.perform(get("/test-support/session").cookie(new Cookie(COOKIE, bad)))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));
		}
		assertThat(sessionCount()).isEqualTo(1);
	}

	@Test
	void aCookieWithTheWrongNameIsIgnored() throws Exception {
		Started started = start();
		mvc.perform(get("/test-support/session").cookie(new Cookie("sid", started.token())))
			.andExpect(status().isUnauthorized());
	}

	// ---- CSRF ----

	@Test
	void everyStateChangingMethodNeedsTheCsrfToken() throws Exception {
		Started started = start();
		for (HttpMethod method : new HttpMethod[] { HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE }) {
			mvc.perform(request(method, "/test-support/session").cookie(started.cookie()))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("CSRF_INVALID"));
		}
	}

	@Test
	void aWrongCsrfTokenIsRejected() throws Exception {
		Started started = start();
		for (String wrong : new String[] { "wrong", SessionTokens.generate(), started.csrf() + "x", started.token(), "" }) {
			mvc.perform(post("/test-support/session").cookie(started.cookie()).header("X-CSRF-Token", wrong))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("CSRF_INVALID"));
		}
	}

	@Test
	void theCorrectCsrfTokenIsAccepted() throws Exception {
		Started started = start();
		for (HttpMethod method : new HttpMethod[] { HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE }) {
			mvc.perform(request(method, "/test-support/session").cookie(started.cookie()).header("X-CSRF-Token", started.csrf()))
				.andExpect(status().isOk());
		}
	}

	@Test
	void anotherVisitorsCsrfTokenDoesNotWork() throws Exception {
		Started victim = start();
		Started attacker = start();

		mvc.perform(post("/test-support/session").cookie(victim.cookie()).header("X-CSRF-Token", attacker.csrf()))
			.andExpect(status().isForbidden());
	}

	@Test
	void readingNeverNeedsTheCsrfToken() throws Exception {
		Started started = start();
		mvc.perform(get("/test-support/session").cookie(started.cookie())).andExpect(status().isOk());
		mvc.perform(request(HttpMethod.HEAD, "/test-support/session").cookie(started.cookie())).andExpect(status().isOk());
	}

	@Test
	void csrfIsCheckedAfterTheSessionSoAnonymousCallsGetUnauthorizedNotForbidden() throws Exception {
		mvc.perform(post("/test-support/session").header("X-CSRF-Token", "anything"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));
	}

	// ---- expiry and renewal ----

	@Test
	void anExpiredSessionIsRejectedEvenThoughTheRowStillExists() throws Exception {
		Started started = start();
		jdbc.sql("UPDATE guest_session SET expires_at = now() - interval '1 second'").update();

		mvc.perform(get("/test-support/session").cookie(started.cookie())).andExpect(status().isUnauthorized());
		mvc.perform(get(SESSION_URL).cookie(started.cookie())).andExpect(jsonPath("$.active").value(false));
		assertThat(sessionCount()).isEqualTo(1);
	}

	@Test
	void postingWithAnExpiredCookieStartsAFreshSession() throws Exception {
		Started old = start();
		jdbc.sql("UPDATE guest_session SET expires_at = now() - interval '1 day'").update();

		MvcResult result = mvc.perform(post(SESSION_URL).cookie(old.cookie()).with(newClient())).andExpect(status().isCreated()).andReturn();
		assertThat(result.getResponse().getHeader("Set-Cookie")).doesNotContain(old.token());
	}

	@Test
	void aVisitRenewsTheSessionButOnlyOncePerInterval() throws Exception {
		Started started = start();

		// seen a moment ago: no database write
		Instant before = lastSeen();
		mvc.perform(get("/test-support/session").cookie(started.cookie())).andExpect(status().isOk());
		assertThat(lastSeen()).isEqualTo(before);

		// last seen two hours ago: renewed to a full 30 days from now
		jdbc.sql("UPDATE guest_session SET last_seen_at = now() - interval '2 hours', expires_at = now() + interval '1 day'")
			.update();
		mvc.perform(get("/test-support/session").cookie(started.cookie())).andExpect(status().isOk());

		assertThat(lastSeen()).isAfter(Instant.now().minus(Duration.ofMinutes(1)));
		assertThat(expiresAt()).isAfter(Instant.now().plus(Duration.ofDays(29)));
	}

	@Test
	void cleanupRemovesOnlyExpiredSessions() throws Exception {
		Started live = start();
		start();
		start();
		jdbc.sql("UPDATE guest_session SET expires_at = now() - interval '1 hour' WHERE token_hash <> :live")
			.param("live", SessionTokens.hash(live.token()))
			.update();

		assertThat(service.deleteExpired()).isEqualTo(2);

		assertThat(sessionCount()).isEqualTo(1);
		mvc.perform(get("/test-support/session").cookie(live.cookie())).andExpect(status().isOk());
		assertThat(service.deleteExpired()).isZero();
	}

	// ---- F1: the browser's cookie must live as long as the server's session ----

	@Test
	void aRenewingVisitSendsTheCookieAgainForAFullThirtyDays() throws Exception {
		Started started = start();
		jdbc.sql("UPDATE guest_session SET last_seen_at = now() - interval '2 hours', expires_at = now() + interval '1 day'")
			.update();

		MvcResult visit = mvc.perform(get("/test-support/session").cookie(started.cookie()))
			.andExpect(status().isOk())
			.andReturn();

		String cookie = visit.getResponse().getHeader("Set-Cookie");
		assertThat(cookie).as("a renewed session must refresh the browser's cookie").isNotNull();
		assertThat(cookie).startsWith(COOKIE + "=" + started.token() + ";");
		assertThat(cookie).contains("Max-Age=" + Duration.ofDays(30).toSeconds());
		assertThat(cookie).contains("HttpOnly").contains("Secure").contains("SameSite=Lax").contains("Path=/");
	}

	@Test
	void aVisitThatDoesNotRenewDoesNotResendTheCookie() throws Exception {
		Started started = start();

		mvc.perform(get("/test-support/session").cookie(started.cookie()))
			.andExpect(status().isOk())
			.andExpect(header().doesNotExist("Set-Cookie"));
	}

	@Test
	void readingTheSessionStatusAlsoRefreshesTheCookieWhenRenewing() throws Exception {
		Started started = start();
		jdbc.sql("UPDATE guest_session SET last_seen_at = now() - interval '2 hours'").update();

		MvcResult result = mvc.perform(get(SESSION_URL).cookie(started.cookie())).andExpect(status().isOk()).andReturn();
		assertThat(result.getResponse().getHeader("Set-Cookie")).contains("Max-Age=" + Duration.ofDays(30).toSeconds());

		jdbc.sql("UPDATE guest_session SET last_seen_at = now() - interval '2 hours'").update();
		MvcResult post = mvc.perform(post(SESSION_URL).cookie(started.cookie())).andExpect(status().isOk()).andReturn();
		assertThat(post.getResponse().getHeader("Set-Cookie")).contains("Max-Age=" + Duration.ofDays(30).toSeconds());
	}

	@Test
	void aStaleCookieIsClearedWhenCheckingTheSession() throws Exception {
		Started started = start();
		jdbc.sql("UPDATE guest_session SET expires_at = now() - interval '1 minute'").update();

		MvcResult result = mvc.perform(get(SESSION_URL).cookie(started.cookie()))
			.andExpect(jsonPath("$.active").value(false))
			.andReturn();
		assertThat(result.getResponse().getHeader("Set-Cookie")).startsWith(COOKIE + "=;").contains("Max-Age=0");
	}

	@Test
	void aJunkCookieIsClearedToo() throws Exception {
		MvcResult result = mvc.perform(get(SESSION_URL).cookie(new Cookie(COOKIE, "junk")))
			.andExpect(jsonPath("$.active").value(false))
			.andReturn();
		assertThat(result.getResponse().getHeader("Set-Cookie")).contains("Max-Age=0");
	}

	@Test
	void unauthorizedResponsesSayHowToAuthenticate() throws Exception {
		mvc.perform(get("/test-support/session"))
			.andExpect(status().isUnauthorized())
			.andExpect(header().string("WWW-Authenticate", containsString("Session")));
	}

	// ---- ending a session ----

	@Test
	void endingASessionDeletesItAndClearsTheCookie() throws Exception {
		Started started = start();

		MvcResult result = mvc.perform(delete(SESSION_URL).cookie(started.cookie()).header("X-CSRF-Token", started.csrf()))
			.andExpect(status().isNoContent())
			.andReturn();

		String cleared = result.getResponse().getHeader("Set-Cookie");
		assertThat(cleared).startsWith(COOKIE + "=;").contains("Max-Age=0").contains("HttpOnly").contains("Secure");
		assertThat(sessionCount()).isZero();
		mvc.perform(get("/test-support/session").cookie(started.cookie())).andExpect(status().isUnauthorized());
	}

	@Test
	void endingASessionNeedsTheCsrfToken() throws Exception {
		Started started = start();

		mvc.perform(delete(SESSION_URL).cookie(started.cookie())).andExpect(status().isForbidden());
		mvc.perform(delete(SESSION_URL)).andExpect(status().isUnauthorized());
		assertThat(sessionCount()).isEqualTo(1);
	}

	// ---- nothing sensitive leaks ----

	@Test
	void errorsNeverEchoTheTokensBack() throws Exception {
		Started started = start();
		mvc.perform(post("/test-support/session").cookie(started.cookie()).header("X-CSRF-Token", "wrong"))
			.andExpect(content().string(not(containsString(started.token()))))
			.andExpect(content().string(not(containsString(started.csrf()))));
	}

	@Test
	void sessionIdIsAUuid() throws Exception {
		start();
		UUID id = jdbc.sql("SELECT id FROM guest_session").query(UUID.class).single();
		assertThat(id).isNotNull();
	}

	// ---- helpers ----

	private Instant lastSeen() {
		return jdbc.sql("SELECT last_seen_at FROM guest_session").query((rs, i) -> rs.getObject(1, OffsetDateTime.class).toInstant()).single();
	}

	private Instant expiresAt() {
		return jdbc.sql("SELECT expires_at FROM guest_session").query((rs, i) -> rs.getObject(1, OffsetDateTime.class).toInstant()).single();
	}
}
