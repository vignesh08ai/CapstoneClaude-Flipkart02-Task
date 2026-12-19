package com.storefront.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;

import com.storefront.order.OrderPlacementIT.ParallelCalls;
import com.storefront.testsupport.CheckoutTestBase;

/**
 * T23, T24: idempotency (FR-3.6), real concurrency (FR-3.3, NFR-2), access control (NFR-8b), rate limit and
 * personal data (NFR-8c).
 */
@Timeout(value = 180, unit = TimeUnit.SECONDS)
class OrderSafetyIT extends CheckoutTestBase {

	// ---- idempotency (FR-3.6) ----

	@Test
	void theSameKeyWithTheSameRequestReturnsTheOriginalOrderAndCreatesNothing() throws Exception {
		Shopper s = shopper();
		addToCart(s, "P6-PB", 2);
		long total = cartTotal(s);
		String key = newKey();
		String body = orderBody(total, "COD", null);

		String first = place(s, key, body).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		String second = place(s, key, body).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

		assertThat(JsonPath.<String>read(second, "$.orderId")).isEqualTo(JsonPath.<String>read(first, "$.orderId"));
		assertThat(JsonPath.<Object>read(second, "$.totals.totalPaise")).isEqualTo(JsonPath.<Object>read(first, "$.totals.totalPaise"));
		assertThat(orderCount()).isEqualTo(1);
		assertThat(stock("P6-PB")).as("stock taken once").isEqualTo(13);
	}

	@Test
	void theSameKeyWithADifferentRequestIsAConflict() throws Exception {
		Shopper s = shopper();
		addToCart(s, "P6-PB", 1);
		long total = cartTotal(s);
		String key = newKey();
		place(s, key, orderBody(total, "COD", null)).andExpect(status().isCreated());

		place(s, key, orderBody(total, "CARD", null))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
		place(s, key, orderBody(total, "COD", null).replace("Asha Verma", "Someone Else"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
		assertThat(orderCount()).isEqualTo(1);
	}

	@Test
	void theKeyIsRequiredAndMustBeWellFormed() throws Exception {
		Shopper s = shopper();
		addToCart(s, "P6-PB", 1);
		String body = orderBody(cartTotal(s), "COD", null);
		mvc.perform(post("/api/v1/orders").cookie(s.cookie()).header("X-CSRF-Token", s.csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));
		place(s, "short", body).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"));
		assertThat(orderCount()).isZero();
	}

	@Test
	void twoShoppersMayUseTheSameKeyWithoutTouchingEachOther() throws Exception {
		Shopper a = shopper();
		Shopper b = shopper();
		addToCart(a, "P6-PB", 1);
		addToCart(b, "P6-PB", 1);
		String key = newKey();
		String idA = JsonPath.read(placeCod(a, key).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.orderId");
		String idB = JsonPath.read(placeCod(b, key).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.orderId");
		assertThat(idA).isNotEqualTo(idB);
	}

	@Test
	void aRealDoubleSubmitWithOneKeyMakesExactlyOneOrder() throws Exception {
		Shopper s = shopper();
		addToCart(s, "P6-PB", 2);
		String key = newKey();
		String body = orderBody(cartTotal(s), "COD", null);
		List<Shopper> same = new ArrayList<>();
		for (int i = 0; i < 8; i++) {
			same.add(s);
		}
		List<String[]> results = ParallelCalls.run(same, sh -> {
			var response = place(sh, key, body).andReturn().getResponse();
			return new String[] { String.valueOf(response.getStatus()), response.getContentAsString() };
		});

		assertThat(results.stream().filter(r -> r[0].equals("201")).count()).isEqualTo(1);
		assertThat(results.stream().filter(r -> r[0].equals("200")).count()).isEqualTo(7);
		assertThat(results.stream().map(r -> JsonPath.<String>read(r[1], "$.orderId")).distinct().count()).isEqualTo(1);
		assertThat(orderCount()).isEqualTo(1);
		assertThat(stock("P6-PB")).isEqualTo(13);
	}

	@Test
	void twoTabsPlacingTheSameCartWithDifferentKeysMakeOneOrder() throws Exception {
		Shopper s = shopper();
		addToCart(s, "P6-PB", 1);
		String body = orderBody(cartTotal(s), "COD", null);
		List<Shopper> same = List.of(s, s, s, s);
		List<Integer> codes = ParallelCalls.run(same, sh -> place(sh, newKey(), body).andReturn().getResponse().getStatus());
		assertThat(codes.stream().filter(c -> c == 201).count()).isEqualTo(1);
		assertThat(codes.stream().filter(c -> c == 422).count()).as("the others find the cart already emptied").isEqualTo(3);
		assertThat(orderCount()).isEqualTo(1);
		assertThat(stock("P6-PB")).isEqualTo(14);
	}

	// ---- no overselling (FR-3.3, NFR-2, T24) ----

	@Test
	void manyBuyersRacingForLimitedStockNeverOversellAndTheNumbersAddUp() throws Exception {
		int initial = 5;
		jdbc.sql("UPDATE inventory SET available = :n WHERE variant_id = :v").param("n", initial).param("v", variant("P5-128")).update();
		int buyers = 24;
		List<Shopper> shoppers = new ArrayList<>();
		for (int i = 0; i < buyers; i++) {
			Shopper s = shopper();
			// Half the carts add the variants in the opposite order: the order flow must still take locks in one fixed order.
			if (i % 2 == 0) {
				addToCart(s, "P5-128", 2).andExpect(status().isOk());
				addToCart(s, "P8-M", 1).andExpect(status().isOk());
			}
			else {
				addToCart(s, "P8-M", 1).andExpect(status().isOk());
				addToCart(s, "P5-128", 2).andExpect(status().isOk());
			}
			shoppers.add(s);
		}
		List<Integer> codes = ParallelCalls.run(shoppers, s -> placeCod(s, newKey()).andReturn().getResponse().getStatus());

		long created = codes.stream().filter(c -> c == 201).count();
		assertThat(codes).as("only success or a clean stock refusal, never a server error or a deadlock").allMatch(c -> c == 201 || c == 409);
		assertThat(created).as("5 units of P5-128 at 2 each: exactly 2 orders fit").isEqualTo(2);
		assertThat(stock("P5-128")).isEqualTo(1);
		assertThat(stock("P8-M")).isEqualTo(9 - 2);
		long soldP5 = jdbc.sql("SELECT COALESCE(sum(quantity), 0) FROM order_line l WHERE l.variant_id = :v").param("v", variant("P5-128")).query(Long.class).single();
		assertThat(soldP5 + stock("P5-128")).as("sold + remaining = what there was").isEqualTo(initial);
		assertThat(orderCount()).isEqualTo(created);
		assertThat(jdbc.sql("SELECT count(*) FROM inventory WHERE available < 0").query(Long.class).single()).isZero();
		// every refused buyer had the cart adjusted to what was left (nothing for P5-128 beyond 1)
		for (int i = 0; i < buyers; i++) {
			if (codes.get(i) == 409) {
				assertThat(cartQuantity(shoppers.get(i), "P5-128")).isLessThanOrEqualTo(1);
			}
		}
	}

	@Test
	void theLastUnitGoesToExactlyOneOfManyBuyers() throws Exception {
		jdbc.sql("UPDATE inventory SET available = 1 WHERE variant_id = :v").param("v", variant("P6-PB")).update();
		List<Shopper> shoppers = new ArrayList<>();
		for (int i = 0; i < 20; i++) {
			Shopper s = shopper();
			addToCart(s, "P6-PB", 1).andExpect(status().isOk());
			shoppers.add(s);
		}
		List<Integer> codes = ParallelCalls.run(shoppers, s -> placeCod(s, newKey()).andReturn().getResponse().getStatus());
		assertThat(codes.stream().filter(c -> c == 201).count()).isEqualTo(1);
		assertThat(codes.stream().filter(c -> c == 409).count()).isEqualTo(19);
		assertThat(stock("P6-PB")).isZero();
		assertThat(orderCount()).isEqualTo(1);
	}

	@Test
	void failedPaymentsUnderLoadLeaveStockExactlyAsItWas() throws Exception {
		List<Shopper> shoppers = new ArrayList<>();
		for (int i = 0; i < 12; i++) {
			Shopper s = shopper();
			addToCart(s, "P6-PB", 1).andExpect(status().isOk());
			shoppers.add(s);
		}
		List<Integer> codes = ParallelCalls.run(shoppers, s -> place(s, newKey(), orderBody(cartTotal(s), "CARD", "tok_declined")).andReturn().getResponse().getStatus());
		assertThat(codes).allMatch(c -> c == 402);
		assertThat(stock("P6-PB")).isEqualTo(15);
		assertThat(orderCount()).isZero();
	}

	// ---- access control (NFR-8b) ----

	@Test
	void anotherSessionCannotReadAnOrderAndGetsTheSameAnswerAsForAnUnknownOne() throws Exception {
		Shopper owner = shopper();
		Shopper other = shopper();
		addToCart(owner, "P6-PB", 1);
		String id = JsonPath.read(placeCod(owner, newKey()).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.orderId");

		mvc.perform(get("/api/v1/orders/" + id).cookie(owner.cookie())).andExpect(status().isOk());
		String foreign = mvc.perform(get("/api/v1/orders/" + id).cookie(other.cookie())).andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND")).andReturn().getResponse().getContentAsString();
		String unknown = mvc.perform(get("/api/v1/orders/SF-AAAA-AAAA-AAAA").cookie(other.cookie())).andExpect(status().isNotFound())
			.andReturn().getResponse().getContentAsString();
		assertThat(JsonPath.<String>read(foreign, "$.message")).isEqualTo(JsonPath.<String>read(unknown, "$.message"));
		assertThat(JsonPath.<String>read(foreign, "$.code")).isEqualTo(JsonPath.<String>read(unknown, "$.code"));
		assertThat(foreign).doesNotContain("Asha").doesNotContain("9876543210");
		mvc.perform(get("/api/v1/orders/" + id)).andExpect(status().isUnauthorized());
	}

	@Test
	void notAnOrderNumberIsNotFoundWithoutTouchingTheDatabaseLookup() throws Exception {
		Shopper s = shopper();
		for (String bad : new String[] { "1", "SF-1", "sf-aaaa-aaaa", "SF-AAAA-AAAA-AAAI", "SF-AAAA-AAAA-AAAA-AAAA", "%27%20OR%201=1", "..%2F..%2Fsession" }) {
			mvc.perform(get("/api/v1/orders/" + bad).cookie(s.cookie())).andExpect(status().isNotFound());
		}
	}

	@Test
	void placingNeedsASessionAndTheCsrfToken() throws Exception {
		Shopper s = shopper();
		addToCart(s, "P6-PB", 1);
		String body = orderBody(cartTotal(s), "COD", null);
		mvc.perform(post("/api/v1/orders").header("Idempotency-Key", newKey()).contentType(MediaType.APPLICATION_JSON).content(body))
			.andExpect(status().isUnauthorized());
		mvc.perform(post("/api/v1/orders").cookie(s.cookie()).header("Idempotency-Key", newKey()).contentType(MediaType.APPLICATION_JSON).content(body))
			.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_INVALID"));
		mvc.perform(post("/api/v1/orders").cookie(s.cookie()).header("X-CSRF-Token", "wrong").header("Idempotency-Key", newKey())
			.contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
		assertThat(orderCount()).isZero();
	}

	@Test
	void anOrderCannotBeBuiltFromAnotherSessionsCart() throws Exception {
		Shopper owner = shopper();
		Shopper thief = shopper();
		addToCart(owner, "P6-PB", 1);
		place(thief, newKey(), orderBody(cartTotal(owner), "COD", null)).andExpect(status().isUnprocessableEntity())
			.andExpect(jsonPath("$.code").value("CART_EMPTY"));
		assertThat(cartQuantity(owner, "P6-PB")).isEqualTo(1);
	}

	@Test
	void theOrderSurvivesTheEndOfItsSession() throws Exception {
		Shopper s = shopper();
		addToCart(s, "P6-PB", 1);
		placeCod(s, newKey()).andExpect(status().isCreated());
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/v1/session").cookie(s.cookie()).header("X-CSRF-Token", s.csrf()))
			.andExpect(status().is2xxSuccessful());
		assertThat(orderCount()).isEqualTo(1);
		assertThat(jdbc.sql("SELECT count(*) FROM orders WHERE guest_session_id IS NULL").query(Long.class).single()).isEqualTo(1);
	}

	// ---- rate limit ----

	@Test
	void orderAttemptsAreLimitedPerClientAddress() throws Exception {
		Shopper s = shopper();
		for (int i = 0; i < 10; i++) {
			place(s, newKey(), orderBody(0, "COD", null)).andExpect(status().isUnprocessableEntity());
		}
		place(s, newKey(), orderBody(0, "COD", null))
			.andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("RATE_LIMITED"))
			.andExpect(header().exists("Retry-After"));
	}

	// ---- personal data (NFR-8c) ----

	@Test
	void personalDataNeverReachesTheLogs() throws Exception {
		Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
		ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		Level before = root.getLevel();
		// What a production server writes: INFO and above (the default). Debug output of the framework is not enabled in production.
		root.setLevel(Level.INFO);
		root.addAppender(appender);
		try {
			Shopper s = shopper();
			addToCart(s, "P6-PB", 2);
			long total = cartTotal(s);
			place(s, newKey(), orderBody(total, "CARD", "tok_declined")).andExpect(status().isPaymentRequired());
			place(s, newKey(), orderBody(total, "CARD", "tok_success")).andExpect(status().isCreated());
			place(s, newKey(), orderBody(total, "COD", null).replace("411001", "012345")).andExpect(status().isBadRequest());
			place(s, newKey(), orderBody(total, "COD", null)).andExpect(status().isUnprocessableEntity());
		}
		finally {
			root.detachAppender(appender);
			root.setLevel(before);
		}
		assertThat(appender.list).as("something was logged, so the check is real").isNotEmpty();
		String everything = appender.list.stream().map(ILoggingEvent::getFormattedMessage).reduce("", (a, b) -> a + "\n" + b);
		for (String personal : new String[] { "Asha", "Verma", "9876543210", "asha@example.in", "MG Road", "Flat 4B", "post office", "Pune", "411001" }) {
			assertThat(everything).as("the log must not contain '%s'", personal).doesNotContain(personal);
		}
		assertThat(everything).contains("Order SF-");
	}
}
