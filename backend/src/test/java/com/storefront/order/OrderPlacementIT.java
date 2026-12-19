package com.storefront.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;

import com.storefront.testsupport.CheckoutTestBase;

/**
 * T20, T23: placing an order (FR-3.1 to FR-3.7, FR-4.2, FR-5.2, FR-2.6, FR-2.9). Standard catalogue: see {@link CheckoutTestBase}.
 */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
class OrderPlacementIT extends CheckoutTestBase {

	private static final String ORDER_ID = "^SF-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$";

	// ---- the happy path ----

	@Test
	void aCodOrderSplitsPerSellerTakesStockEmptiesTheCartAndShowsAnOrderId() throws Exception {
		Shopper s = shopper();
		addToCart(s, "P1-M", 2).andExpect(status().isOk());   // Metro Retail, 2 x 499 = 998
		addToCart(s, "P8-M", 1).andExpect(status().isOk());   // Sunrise, 899
		long total = cartTotal(s);
		assertThat(total).isEqualTo(99_800 + 89_900);          // both shipments are Rs 500 or more: free delivery

		place(s, newKey(), orderBody(total, "COD", null))
			.andExpect(status().isCreated())
			.andExpect(header().string("Cache-Control", containsString("no-store")))
			.andExpect(header().string("Location", matchesPattern("/api/v1/orders/SF-.*")))
			.andExpect(jsonPath("$.orderId").value(matchesPattern(ORDER_ID)))
			.andExpect(jsonPath("$.status").value("PLACED"))
			.andExpect(jsonPath("$.payment.method").value("COD"))
			.andExpect(jsonPath("$.payment.state").value("PENDING"))
			.andExpect(jsonPath("$.shipments.length()").value(2))
			.andExpect(jsonPath("$.shipments[0].sellerName").value("Metro Retail"))
			.andExpect(jsonPath("$.shipments[0].status").value("PLACED"))
			.andExpect(jsonPath("$.shipments[0].events[0].status").value("PLACED"))
			.andExpect(jsonPath("$.shipments[0].lines[0].sku").value("P1-M"))
			.andExpect(jsonPath("$.shipments[0].lines[0].quantity").value(2))
			.andExpect(jsonPath("$.shipments[1].sellerName").value("Sunrise"))
			.andExpect(jsonPath("$.totals.totalPaise").value(total))
			.andExpect(jsonPath("$.contact.name").value("Asha Verma"))
			.andExpect(jsonPath("$.address.pin").value("411001"));

		assertThat(stock("P1-M")).isEqualTo(8);
		assertThat(stock("P8-M")).isEqualTo(8);
		assertThat(cartQuantity(s, "P1-M")).isZero();
		assertThat(orderCount()).isEqualTo(1);
		assertThat(jdbc.sql("SELECT count(*) FROM sub_order").query(Long.class).single()).isEqualTo(2);
		assertThat(jdbc.sql("SELECT count(*) FROM sub_order_status_event WHERE status = 'PLACED'").query(Long.class).single()).isEqualTo(2);
	}

	@Test
	void theOrderIdIsNotSequentialAndOrdersCanBeRead() throws Exception {
		Shopper s = shopper();
		String first = orderId(placeOne(s, "P6-PB"));
		String second = orderId(placeOne(s, "P6-PB"));
		assertThat(first).matches(ORDER_ID).isNotEqualTo(second);
		// not derived from the counter: both are random, the internal key never appears
		assertThat(first).doesNotContain("0001");
		mvc.perform(get("/api/v1/orders/" + first).cookie(s.cookie()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.orderId").value(first));
	}

	@Test
	void perShipmentTotalsAreIdenticalToTheCartsPricedBreakdown() throws Exception {
		Shopper s = shopper();
		insertCoupon("SAVE10", "PERCENT", 10, 15_000L, 0, null, 0);
		addToCart(s, "P1-L", 1);   // Metro Retail 549 -> below 500 after coupon? 54900 - share
		addToCart(s, "P6-PB", 1);  // BlueOak 299
		addToCart(s, "P2-32", 1);  // BlueOak 1999
		addToCart(s, "P7-250", 3); // Lotus Home 597
		applyCoupon(s, "save10").andExpect(status().isOk());
		String before = cart(s);

		String order = place(s, newKey(), orderBody(cartTotal(s), "COD", null)).andExpect(status().isCreated())
			.andReturn().getResponse().getContentAsString();

		List<Map<String, Object>> cartShipments = JsonPath.read(before, "$.shipments");
		List<Map<String, Object>> orderShipments = JsonPath.read(order, "$.shipments");
		assertThat(orderShipments).hasSameSizeAs(cartShipments);
		for (int i = 0; i < cartShipments.size(); i++) {
			Map<String, Object> c = cartShipments.get(i);
			Map<String, Object> o = orderShipments.get(i);
			assertThat(o.get("sellerName")).isEqualTo(c.get("sellerName"));
			assertThat(((Number) o.get("itemsValuePaise")).longValue()).isEqualTo(((Number) c.get("itemsValuePaise")).longValue());
			assertThat(((Number) o.get("couponSharePaise")).longValue()).isEqualTo(((Number) c.get("couponSharePaise")).longValue());
			assertThat(((Number) o.get("deliveryChargePaise")).longValue()).isEqualTo(((Number) c.get("deliveryChargePaise")).longValue());
			assertThat(((Number) o.get("totalPaise")).longValue()).isEqualTo(((Number) c.get("totalPaise")).longValue());
		}
		assertThat(JsonPath.<Number>read(order, "$.totals.totalPaise").longValue())
			.isEqualTo(JsonPath.<Number>read(before, "$.totals.grandTotalPaise").longValue());
		assertThat(JsonPath.<Number>read(order, "$.totals.couponDiscountPaise").longValue())
			.isEqualTo(JsonPath.<Number>read(before, "$.totals.couponDiscountPaise").longValue());
		// FR-2.8: the shares on the lines add up to the coupon discount
		List<Number> shares = JsonPath.read(order, "$.shipments[*].lines[*].couponSharePaise");
		assertThat(shares.stream().mapToLong(Number::longValue).sum())
			.isEqualTo(JsonPath.<Number>read(order, "$.totals.couponDiscountPaise").longValue());
		// FR-2.9 per seller: Lotus Home 597 - share is >= 500? the order says so exactly as the cart did
		assertThat(JsonPath.<List<Number>>read(order, "$.shipments[*].deliveryChargePaise"))
			.containsExactlyElementsOf(JsonPath.<List<Number>>read(before, "$.shipments[*].deliveryChargePaise"));
	}

	@Test
	void theReturnWindowIsCopiedOntoTheLineAndLaterChangesDoNotAlterIt() throws Exception {
		Shopper s = shopper();
		addToCart(s, "P1-M", 1);   // fashion: 15 days
		addToCart(s, "P4-STD", 1); // electronics: 10 days
		addToCart(s, "P7-250", 1); // grocery: 0 = not returnable
		String id = orderId(placeCod(s, newKey()).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());

		// The category table is shared by every test class, so the original windows are put back whatever happens.
		Map<String, Integer> original = new java.util.HashMap<>();
		jdbc.sql("SELECT slug, return_window_days FROM category").query((rs, n) -> original.put(rs.getString(1), rs.getInt(2))).list();
		try {
			jdbc.sql("UPDATE category SET return_window_days = 99").update();
			String json = mvc.perform(get("/api/v1/orders/" + id).cookie(s.cookie())).andReturn().getResponse().getContentAsString();
			assertThat(JsonPath.<List<Integer>>read(json, "$.shipments[*].lines[?(@.sku == 'P1-M')].returnWindowDays")).containsExactly(15);
			assertThat(JsonPath.<List<Integer>>read(json, "$.shipments[*].lines[?(@.sku == 'P4-STD')].returnWindowDays")).containsExactly(10);
			assertThat(JsonPath.<List<Integer>>read(json, "$.shipments[*].lines[?(@.sku == 'P7-250')].returnWindowDays")).containsExactly(0);
		}
		finally {
			original.forEach((slug, days) -> jdbc.sql("UPDATE category SET return_window_days = :d WHERE slug = :s").param("d", days).param("s", slug).update());
		}
	}

	@Test
	void pricesAreCopiedSoALaterPriceChangeDoesNotAlterThePlacedOrder() throws Exception {
		Shopper s = shopper();
		String id = orderId(placeOne(s, "P4-STD"));
		jdbc.sql("UPDATE variant SET price_paise = 1000, mrp_paise = 1000 WHERE sku = 'P4-STD'").update();
		mvc.perform(get("/api/v1/orders/" + id).cookie(s.cookie()))
			.andExpect(jsonPath("$.shipments[0].lines[0].unitPricePaise").value(399_900))
			.andExpect(jsonPath("$.shipments[0].lines[0].mrpPaise").value(499_900));
	}

	@ParameterizedTest
	@CsvSource({ "UPI,,CAPTURED", "UPI,tok_success,CAPTURED", "CARD,,CAPTURED", "CARD,tok_success,CAPTURED", "COD,,PENDING" })
	void everyPaymentMethodCanBeUsed(String method, String token, String state) throws Exception {
		Shopper s = shopper();
		addToCart(s, "P6-PB", 1);
		place(s, newKey(), orderBody(cartTotal(s), method, token))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.payment.method").value(method))
			.andExpect(jsonPath("$.payment.state").value(state));
		assertThat(jdbc.sql("SELECT state FROM payment_attempt WHERE order_id IS NOT NULL").query(String.class).single()).isEqualTo(state);
	}

	@Test
	void anOrderInHindiKeepsTheHindiTitleItWasPlacedWith() throws Exception {
		Shopper s = shopper();
		addToCart(s, "P8-M", 1);
		mvc.perform(post("/api/v1/orders").param("lang", "hi").cookie(s.cookie()).header("X-CSRF-Token", s.csrf())
			.header("Idempotency-Key", newKey()).contentType(MediaType.APPLICATION_JSON).content(orderBody(cartTotal(s), "COD", null))
			.with(r -> {
				r.setRemoteAddr(s.address());
				return r;
			}))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.shipments[0].lines[0].title").value("कीराया इको कुर्ता"));
	}

	// ---- coupon (FR-2.6, D-32) ----

	@Test
	void aCouponIsUsedOnceAtPlacementNotWhenApplied() throws Exception {
		Shopper s = shopper();
		insertCoupon("SAVE10", "PERCENT", 10, 15_000L, 0, 5, 1);
		addToCart(s, "P4-STD", 1);
		applyCoupon(s, "SAVE10").andExpect(status().isOk());
		assertThat(usedCount("SAVE10")).isEqualTo(1);

		placeCod(s, newKey()).andExpect(status().isCreated())
			.andExpect(jsonPath("$.coupon.code").value("SAVE10"))
			.andExpect(jsonPath("$.coupon.discountPaise").value(15_000))
			.andExpect(jsonPath("$.totals.totalPaise").value(399_900 - 15_000));
		assertThat(usedCount("SAVE10")).isEqualTo(2);
	}

	@Test
	void aCouponThatStoppedBeingValidRefusesTheOrderAndChangesNothing() throws Exception {
		Shopper s = shopper();
		insertCoupon("LAST", "FLAT", 10_000, null, 0, 1, 0);
		addToCart(s, "P4-STD", 1);
		applyCoupon(s, "LAST").andExpect(status().isOk());
		long total = cartTotal(s);
		jdbc.sql("UPDATE coupon SET used_count = 1").update();   // someone else used the last use

		place(s, newKey(), orderBody(total, "COD", null))
			.andExpect(status().isUnprocessableEntity())
			.andExpect(jsonPath("$.code").value("COUPON_USAGE_LIMIT_REACHED"));
		jdbc.sql("UPDATE coupon SET used_count = 0, valid_to = now() - interval '1 hour', valid_from = now() - interval '2 days'").update();
		place(s, newKey(), orderBody(total, "COD", null))
			.andExpect(status().isUnprocessableEntity())
			.andExpect(jsonPath("$.code").value("COUPON_EXPIRED"));
		assertThat(orderCount()).isZero();
		assertThat(stock("P4-STD")).isEqualTo(20);
		assertThat(cartQuantity(s, "P4-STD")).isEqualTo(1);
	}

	@Test
	void theCouponUsageLimitHoldsWhenManyOrdersRaceForTheLastUses() throws Exception {
		insertCoupon("RACE", "FLAT", 1_000, null, 0, 3, 0);
		int buyers = 12;
		List<Shopper> shoppers = new java.util.ArrayList<>();
		for (int i = 0; i < buyers; i++) {
			Shopper s = shopper();
			addToCart(s, "P7-250", 1).andExpect(status().isOk());
			applyCoupon(s, "RACE").andExpect(status().isOk());   // applying reserves nothing (D-32)
			shoppers.add(s);
		}
		List<Integer> results = ParallelCalls.run(shoppers, s -> place(s, newKey(), orderBody(cartTotal(s), "COD", null)).andReturn().getResponse().getStatus());

		assertThat(results.stream().filter(c -> c == 201).count()).isEqualTo(3);
		assertThat(results.stream().filter(c -> c == 422).count()).isEqualTo(buyers - 3);
		assertThat(usedCount("RACE")).isEqualTo(3);
		assertThat(orderCount()).isEqualTo(3);
		assertThat(stock("P7-250")).isEqualTo(30 - 3);
	}

	// ---- stock (FR-3.3, FR-3.4) ----

	@Test
	void insufficientStockIsRefusedWithAClearMessageAndTheCartIsAdjusted() throws Exception {
		Shopper slow = shopper();
		Shopper fast = shopper();
		addToCart(slow, "P1-L", 3).andExpect(status().isOk());    // all 3 in stock
		addToCart(slow, "P6-PB", 2).andExpect(status().isOk());
		addToCart(fast, "P1-L", 2).andExpect(status().isOk());
		placeCod(fast, newKey()).andExpect(status().isCreated());  // 1 left

		long total = cartTotal(slow);
		place(slow, newKey(), orderBody(total, "COD", null))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("INSUFFICIENT_STOCK"))
			.andExpect(jsonPath("$.message").value(containsString("Urbanwave Classic T-Shirt (you wanted 3, only 1 left)")))
			.andExpect(jsonPath("$.details.cartAdjusted").value(true))
			.andExpect(jsonPath("$.details.lines.length()").value(1))
			.andExpect(jsonPath("$.details.lines[0].action").value("REDUCED"))
			.andExpect(jsonPath("$.details.lines[0].available").value(1))
			.andExpect(jsonPath("$.correlationId").exists());

		assertThat(cartQuantity(slow, "P1-L")).as("lowered to what is left").isEqualTo(1);
		assertThat(cartQuantity(slow, "P6-PB")).as("an untouched line stays as it was").isEqualTo(2);
		assertThat(stock("P1-L")).as("nothing taken by the refused order").isEqualTo(1);
		assertThat(stock("P6-PB")).isEqualTo(15);
		assertThat(orderCount()).isEqualTo(1);
	}

	@Test
	void aSoldOutLineIsRemovedFromTheCartAndEveryShortLineIsListed() throws Exception {
		Shopper s = shopper();
		addToCart(s, "P1-L", 2);
		addToCart(s, "P5-128", 2);
		addToCart(s, "P6-PB", 1);
		jdbc.sql("UPDATE inventory SET available = 0 WHERE variant_id = :v").param("v", variant("P1-L")).update();
		jdbc.sql("UPDATE inventory SET available = 1 WHERE variant_id = :v").param("v", variant("P5-128")).update();

		place(s, newKey(), orderBody(cartTotal(s), "COD", null))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("INSUFFICIENT_STOCK"))
			.andExpect(jsonPath("$.details.lines.length()").value(2))
			.andExpect(jsonPath("$.message").value(containsString("(sold out)")));

		assertThat(cartQuantity(s, "P1-L")).isZero();
		assertThat(cartQuantity(s, "P5-128")).isEqualTo(1);
		assertThat(cartQuantity(s, "P6-PB")).isEqualTo(1);
		assertThat(stock("P6-PB")).as("the line that was fine was rolled back too").isEqualTo(15);
	}

	@Test
	void ifThePriceChangedNothingIsOrderedAndTheNewTotalIsReported() throws Exception {
		Shopper s = shopper();
		addToCart(s, "P6-PB", 1);
		long shown = cartTotal(s);
		jdbc.sql("UPDATE variant SET price_paise = price_paise + 5000 WHERE sku = 'P6-PB'").update();

		place(s, newKey(), orderBody(shown, "COD", null))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("PRICE_CHANGED"))
			.andExpect(jsonPath("$.details.expectedTotalPaise").value(shown))
			.andExpect(jsonPath("$.details.currentTotalPaise").value(shown + 5000));
		assertThat(orderCount()).isZero();
		assertThat(stock("P6-PB")).isEqualTo(15);
		// confirming the new total works
		place(s, newKey(), orderBody(shown + 5000, "COD", null)).andExpect(status().isCreated());
	}

	@Test
	void anEmptyCartCannotBeOrdered() throws Exception {
		place(shopper(), newKey(), orderBody(0, "COD", null))
			.andExpect(status().isUnprocessableEntity())
			.andExpect(jsonPath("$.code").value("CART_EMPTY"));
	}

	// ---- payment (FR-3.2, FR-3.5) ----

	@ParameterizedTest
	@CsvSource({ "CARD,tok_declined,PAYMENT_DECLINED", "UPI,tok_declined,PAYMENT_DECLINED", "CARD,tok_insufficient_funds,PAYMENT_INSUFFICIENT_FUNDS",
			"UPI,tok_timeout,PAYMENT_TIMEOUT", "CARD,tok_unknown_thing,PAYMENT_DECLINED" })
	void aFailedPaymentLeavesNoOrderNoStockChangeNoCouponUseAndTheCartIntact(String method, String token, String code) throws Exception {
		Shopper s = shopper();
		insertCoupon("PAYFAIL", "FLAT", 1_000, null, 0, 5, 0);
		addToCart(s, "P1-M", 2);
		addToCart(s, "P8-M", 1);
		applyCoupon(s, "PAYFAIL").andExpect(status().isOk());
		long total = cartTotal(s);

		place(s, newKey(), orderBody(total, method, token))
			.andExpect(status().isPaymentRequired())
			.andExpect(jsonPath("$.code").value(code))
			.andExpect(jsonPath("$.message").value(containsString("not been charged")));

		assertThat(orderCount()).isZero();
		assertThat(stock("P1-M")).isEqualTo(10);
		assertThat(stock("P8-M")).isEqualTo(9);
		assertThat(usedCount("PAYFAIL")).isZero();
		assertThat(cartQuantity(s, "P1-M")).isEqualTo(2);
		assertThat(cartTotal(s)).isEqualTo(total);
		assertThat(jdbc.sql("SELECT count(*) FROM sub_order").query(Long.class).single()).isZero();
		// the attempt is kept as a record without an order and without personal data
		assertThat(jdbc.sql("SELECT state || ':' || method FROM payment_attempt WHERE order_id IS NULL").query(String.class).single())
			.isEqualTo("FAILED:" + method);
	}

	@Test
	void afterAFailureTheShopperCanRetryWithTheSameKeyOrAnotherMethod() throws Exception {
		Shopper s = shopper();
		addToCart(s, "P6-PB", 1);
		long total = cartTotal(s);
		String key = newKey();
		place(s, key, orderBody(total, "CARD", "tok_declined")).andExpect(status().isPaymentRequired());
		// same attempt, another token: the failed attempt left no order, so the key is still free
		place(s, key, orderBody(total, "CARD", "tok_success")).andExpect(status().isCreated());
		assertThat(orderCount()).isEqualTo(1);
		assertThat(stock("P6-PB")).isEqualTo(14);
	}

	@Test
	void aSlowGatewayCountsAsAFailedPaymentAfterTheTimeLimitWithNothingLeftReserved() throws Exception {
		Shopper s = shopper();
		addToCart(s, "P6-PB", 1);
		long started = System.nanoTime();
		place(s, newKey(), orderBody(cartTotal(s), "CARD", "tok_slow"))
			.andExpect(status().isPaymentRequired())
			.andExpect(jsonPath("$.code").value("PAYMENT_TIMEOUT"));
		assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).as("answers at the 3 s limit, not after the 4 s delay").isLessThan(3_900);
		assertThat(orderCount()).isZero();
		assertThat(stock("P6-PB")).isEqualTo(15);
	}

	// ---- helpers ----

	private String placeOne(Shopper s, String sku) throws Exception {
		addToCart(s, sku, 1).andExpect(status().isOk());
		return placeCod(s, newKey()).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
	}

	private static String orderId(String json) {
		return JsonPath.read(json, "$.orderId");
	}

	private int usedCount(String code) {
		return jdbc.sql("SELECT used_count FROM coupon WHERE code = :c").param("c", code).query(Integer.class).single();
	}

	/** Runs one call per shopper at the same moment. */
	static final class ParallelCalls {
		private ParallelCalls() {
		}

		interface Call<T> {
			T run(Shopper shopper) throws Exception;
		}

		static <T> List<T> run(List<Shopper> shoppers, Call<T> call) throws Exception {
			java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(shoppers.size());
			java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(shoppers.size());
			java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
			try {
				List<java.util.concurrent.Future<T>> futures = new java.util.ArrayList<>();
				for (Shopper s : shoppers) {
					futures.add(pool.submit(() -> {
						ready.countDown();
						go.await();
						return call.run(s);
					}));
				}
				ready.await();
				go.countDown();
				List<T> results = new java.util.ArrayList<>();
				for (java.util.concurrent.Future<T> f : futures) {
					results.add(f.get(90, TimeUnit.SECONDS));
				}
				return results;
			}
			finally {
				pool.shutdownNow();
			}
		}
	}
}
