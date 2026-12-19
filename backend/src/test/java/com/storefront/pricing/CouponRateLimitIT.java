package com.storefront.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;

import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.storefront.testsupport.IntegrationTest;

/** D-33: one client address cannot guess coupon codes in bulk. The limit here is 3 a minute. */
@IntegrationTest
@TestPropertySource(properties = "storefront.rate-limit.coupon-apply-per-minute=3")
class CouponRateLimitIT {

	@Autowired
	MockMvc mvc;
	@Autowired
	JdbcClient jdbc;

	@BeforeEach
	void clean() {
		jdbc.sql("TRUNCATE guest_session CASCADE").update();
	}

	private static RequestPostProcessor from(String address) {
		return request -> {
			request.setRemoteAddr(address);
			return request;
		};
	}

	private record Shopper(Cookie cookie, String csrf) {
	}

	private Shopper shopper(String address) throws Exception {
		MvcResult result = mvc.perform(post("/api/v1/session").with(from(address))).andExpect(status().isCreated()).andReturn();
		String setCookie = result.getResponse().getHeader("Set-Cookie");
		return new Shopper(new Cookie("__Host-sid", setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'))),
				JsonPath.read(result.getResponse().getContentAsString(), "$.csrfToken"));
	}

	private ResultActions apply(Shopper s, String address, String code) throws Exception {
		return mvc.perform(post("/api/v1/cart/coupon").with(from(address)).cookie(s.cookie()).header("X-CSRF-Token", s.csrf())
			.contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + code + "\"}"));
	}

	@Test
	void theFourthAttemptFromOneAddressInAMinuteIsRefusedWithRetryAfterWhetherOrNotTheCodesWereRight() throws Exception {
		Shopper s = shopper("10.30.0.1");
		for (int i = 0; i < 3; i++) {
			apply(s, "10.30.0.1", "GUESS" + i).andExpect(status().isNotFound());
		}
		apply(s, "10.30.0.1", "GUESS3").andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("RATE_LIMITED"))
			.andExpect(header().exists("Retry-After"));
		assertThat(jdbc.sql("SELECT count(*) FROM cart WHERE coupon_id IS NOT NULL").query(Long.class).single()).isZero();
	}

	@Test
	void anotherAddressIsNotAffectedByTheFirstOnesAttempts() throws Exception {
		Shopper a = shopper("10.30.1.1");
		for (int i = 0; i < 4; i++) {
			apply(a, "10.30.1.1", "GUESS" + i);
		}
		Shopper b = shopper("10.30.1.2");
		apply(b, "10.30.1.2", "GUESS").andExpect(status().isNotFound());
	}

	@Test
	void aRequestWithoutASessionIsRefusedBeforeAnAttemptIsCounted() throws Exception {
		for (int i = 0; i < 6; i++) {
			mvc.perform(post("/api/v1/cart/coupon").with(from("10.30.2.1")).contentType(MediaType.APPLICATION_JSON)
				.content("{\"code\":\"X\"}")).andExpect(status().isUnauthorized());
		}
		Shopper s = shopper("10.30.2.1");
		apply(s, "10.30.2.1", "GUESS").andExpect(status().isNotFound());
	}
}
