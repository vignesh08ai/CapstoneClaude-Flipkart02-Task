package com.storefront.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.servlet.http.Cookie;

import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.storefront.testsupport.StandardCatalogueTest;

/**
 * T15 and T15a through the API: the priced cart (FR-2.2, FR-2.5, FR-2.7 to FR-2.10) and coupons (FR-2.6).
 * Standard catalogue (selling price, seller): P1-M 49,900 and P1-L 54,900 (Metro Retail), P2-32 199,900
 * (BlueOak), P6-PB 29,900 (BlueOak), P7-250 19,900 (Lotus Home), P4-STD 399,900 (Northstar), P5-128 1,999,900
 * (Northstar). Sold out: P3-BLK. Test coupons are inserted here, so the tests do not depend on the sample ones.
 */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
class PricingIT extends StandardCatalogueTest {

	static final String CART = "/api/v1/cart";
	static final String COOKIE = "__Host-sid";
	private static final AtomicInteger NEXT_CLIENT = new AtomicInteger();

	record Shopper(Cookie cookie, String csrf, RequestPostProcessor from) {
	}

	@BeforeEach
	void clean() {
		jdbc.sql("TRUNCATE guest_session CASCADE").update();
		jdbc.sql("DELETE FROM coupon").update();
		coupon("SAVE10", "PERCENT", 10, 15_000L, 0, "2026-01-01", "2099-12-31", null, 0);
		coupon("FLAT100", "FLAT", 10_000, null, 99_900, "2026-01-01", "2099-12-31", null, 0);
		coupon("OLDDEAL", "PERCENT", 20, null, 0, "2025-01-01", "2025-12-31", null, 0);
		coupon("SOON50", "PERCENT", 50, null, 0, "2099-01-01", "2099-12-31", null, 0);
		coupon("USEDUP", "FLAT", 5_000, null, 0, "2026-01-01", "2099-12-31", 100, 100);
	}

	private void coupon(String code, String type, long value, Long cap, long min, String from, String to, Integer limit, int used) {
		jdbc.sql("""
				INSERT INTO coupon (code, type, value, max_discount_paise, min_order_paise, valid_from, valid_to, usage_limit, used_count)
				VALUES (:code, :type, :value, :cap, :min, CAST(:from AS timestamptz), CAST(:to AS timestamptz), :limit, :used)
				""")
			.param("code", code).param("type", type).param("value", value).param("cap", cap).param("min", min)
			.param("from", from + "T00:00:00Z").param("to", to + "T00:00:00Z").param("limit", limit).param("used", used)
			.update();
	}

	/** A browser with its own session and its own client address (so no rate limit gets in the way). */
	private Shopper shopper() throws Exception {
		int n = 4000 + NEXT_CLIENT.incrementAndGet();
		String address = "10.77." + (n / 250) + "." + (n % 250 + 1);
		RequestPostProcessor from = request -> {
			request.setRemoteAddr(address);
			return request;
		};
		MvcResult result = mvc.perform(post("/api/v1/session").with(from)).andExpect(status().isCreated()).andReturn();
		String setCookie = result.getResponse().getHeader("Set-Cookie");
		String token = setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'));
		return new Shopper(new Cookie(COOKIE, token), JsonPath.read(result.getResponse().getContentAsString(), "$.csrfToken"), from);
	}

	private long variant(String sku) {
		return jdbc.sql("SELECT id FROM variant WHERE sku = :sku").param("sku", sku).query(Long.class).single();
	}

	/** Adds a variant of an existing product at a chosen price, with stock, for boundary tests. */
	private long newVariant(String productRef, String sku, long price) {
		long id = jdbc.sql("""
				INSERT INTO variant (product_id, sku, mrp_paise, price_paise)
				SELECT id, :sku, :price, :price FROM product WHERE external_ref = :ref RETURNING id
				""").param("sku", sku).param("price", price).param("ref", productRef).query(Long.class).single();
		jdbc.sql("INSERT INTO inventory (variant_id, available) VALUES (:id, 50)").param("id", id).update();
		return id;
	}

	private ResultActions add(Shopper s, long variantId, int quantity) throws Exception {
		return mvc.perform(post(CART + "/items").with(s.from()).cookie(s.cookie()).header("X-CSRF-Token", s.csrf())
			.contentType(MediaType.APPLICATION_JSON).content("{\"variantId\":" + variantId + ",\"quantity\":" + quantity + "}"));
	}

	private ResultActions setQty(Shopper s, long variantId, int quantity) throws Exception {
		return mvc.perform(patch(CART + "/items/" + variantId).with(s.from()).cookie(s.cookie()).header("X-CSRF-Token", s.csrf())
			.contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":" + quantity + "}"));
	}

	private ResultActions removeLine(Shopper s, long variantId) throws Exception {
		return mvc.perform(delete(CART + "/items/" + variantId).with(s.from()).cookie(s.cookie()).header("X-CSRF-Token", s.csrf()));
	}

	private ResultActions apply(Shopper s, String code) throws Exception {
		return mvc.perform(post(CART + "/coupon").with(s.from()).cookie(s.cookie()).header("X-CSRF-Token", s.csrf())
			.contentType(MediaType.APPLICATION_JSON).content("{\"code\":" + net.minidev.json.JSONValue.toJSONString(code) + "}"));
	}

	private ResultActions removeCoupon(Shopper s) throws Exception {
		return mvc.perform(delete(CART + "/coupon").with(s.from()).cookie(s.cookie()).header("X-CSRF-Token", s.csrf()));
	}

	private ResultActions view(Shopper s) throws Exception {
		return mvc.perform(get(CART).with(s.from()).cookie(s.cookie()));
	}

	// ---- FR-2.5, FR-2.2, FR-2.9: the breakdown without a coupon ----

	@Test
	void anEmptyCartHasAnEmptyBreakdown() throws Exception {
		view(shopper()).andExpect(status().isOk())
			.andExpect(jsonPath("$.shipments").isEmpty())
			.andExpect(jsonPath("$.coupon").doesNotExist())
			.andExpect(jsonPath("$.totals.grandTotalPaise").value(0))
			.andExpect(jsonPath("$.totals.deliveryPaise").value(0));
	}

	@Test
	void FR_2_5_eachLineShowsMrpAndPercentOffAndTheTotalsShowTheProductDiscount() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 2).andExpect(status().isOk());
		add(s, variant("P2-32"), 1).andExpect(status().isOk()); // MRP = price: no discount
		view(s).andExpect(jsonPath("$.items[0].percentOff").value(50))
			.andExpect(jsonPath("$.items[0].mrpPaise").value(99900))
			.andExpect(jsonPath("$.items[0].lineMrpPaise").value(199800))
			.andExpect(jsonPath("$.items[0].linePricePaise").value(99800))
			.andExpect(jsonPath("$.items[1].percentOff").value(0))
			.andExpect(jsonPath("$.totals.mrpTotalPaise").value(199800 + 199900))
			.andExpect(jsonPath("$.totals.itemsValuePaise").value(99800 + 199900))
			.andExpect(jsonPath("$.totals.productDiscountPaise").value(100000))
			.andExpect(jsonPath("$.totals.couponDiscountPaise").value(0));
	}

	@Test
	void FR_2_9_eachSellerShipmentHasItsOwnDeliveryCharge() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1).andExpect(status().isOk()); // Metro Retail: 499, below 500
		add(s, variant("P2-32"), 1).andExpect(status().isOk()); // BlueOak: 1,999, free
		add(s, variant("P6-PB"), 1).andExpect(status().isOk()); // BlueOak again: same shipment
		view(s).andExpect(jsonPath("$.shipments.length()").value(2))
			.andExpect(jsonPath("$.shipments[0].sellerName").value("Metro Retail"))
			.andExpect(jsonPath("$.shipments[0].itemsValuePaise").value(49900))
			.andExpect(jsonPath("$.shipments[0].deliveryChargePaise").value(4000))
			.andExpect(jsonPath("$.shipments[0].freeDelivery").value(false))
			.andExpect(jsonPath("$.shipments[0].freeDeliveryRemainingPaise").value(100))
			.andExpect(jsonPath("$.shipments[0].totalPaise").value(53900))
			.andExpect(jsonPath("$.shipments[1].sellerName").value("BlueOak"))
			.andExpect(jsonPath("$.shipments[1].variantIds.length()").value(2))
			.andExpect(jsonPath("$.shipments[1].itemsValuePaise").value(199900 + 29900))
			.andExpect(jsonPath("$.shipments[1].deliveryChargePaise").value(0))
			.andExpect(jsonPath("$.shipments[1].freeDelivery").value(true))
			.andExpect(jsonPath("$.totals.deliveryPaise").value(4000))
			.andExpect(jsonPath("$.totals.grandTotalPaise").value(49900 + 199900 + 29900 + 4000));
	}

	@Test
	void FR_2_9_theBoundaryIsExactlyFiveHundredRupees() throws Exception {
		long justBelow = newVariant("P7", "P7-B49999", 49_999);
		long exactly = newVariant("P7", "P7-B50000", 50_000);
		Shopper below = shopper();
		add(below, justBelow, 1).andExpect(status().isOk());
		view(below).andExpect(jsonPath("$.shipments[0].deliveryChargePaise").value(4000))
			.andExpect(jsonPath("$.totals.grandTotalPaise").value(53_999));
		Shopper at = shopper();
		add(at, exactly, 1).andExpect(status().isOk());
		view(at).andExpect(jsonPath("$.shipments[0].deliveryChargePaise").value(0))
			.andExpect(jsonPath("$.shipments[0].freeDelivery").value(true))
			.andExpect(jsonPath("$.totals.grandTotalPaise").value(50_000));
	}

	@Test
	void FR_2_2_theBreakdownIsCalculatedAgainOnEveryChange() throws Exception {
		Shopper s = shopper();
		long m = variant("P1-M");
		add(s, m, 1).andExpect(jsonPath("$.totals.grandTotalPaise").value(49900 + 4000));
		setQty(s, m, 2).andExpect(jsonPath("$.totals.grandTotalPaise").value(99800))
			.andExpect(jsonPath("$.shipments[0].deliveryChargePaise").value(0));
		setQty(s, m, 1).andExpect(jsonPath("$.totals.grandTotalPaise").value(49900 + 4000));
		removeLine(s, m).andExpect(jsonPath("$.totals.grandTotalPaise").value(0)).andExpect(jsonPath("$.shipments").isEmpty());
	}

	@Test
	void aCataloguePriceChangeShowsAtOnceInTheTotals() throws Exception {
		Shopper s = shopper();
		add(s, variant("P2-32"), 1).andExpect(status().isOk());
		jdbc.sql("UPDATE variant SET price_paise = 150000 WHERE sku = 'P2-32'").update();
		view(s).andExpect(jsonPath("$.totals.itemsValuePaise").value(150000))
			.andExpect(jsonPath("$.items[0].percentOff").value(25));
	}

	@Test
	void FR_2_10_paymentMethodNeverAddsAFee_theCartHasNoPaymentInput() throws Exception {
		Shopper s = shopper();
		add(s, variant("P2-32"), 1).andExpect(status().isOk());
		// There is no payment-method parameter: asking for one changes nothing, so COD cannot cost extra (FR-2.10).
		mvc.perform(get(CART).param("paymentMethod", "COD").with(s.from()).cookie(s.cookie()))
			.andExpect(jsonPath("$.totals.grandTotalPaise").value(199900));
	}

	// ---- FR-2.6 applying a coupon ----

	@Test
	void FR_2_6_FR_2_8_aPercentCouponTakesOffItsShareAndIsSharedAcrossLinesAndSellers() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1).andExpect(status().isOk()); // Metro 49,900
		add(s, variant("P6-PB"), 1).andExpect(status().isOk()); // BlueOak 29,900
		// 10% of 79,800 = 7,980, shared 4,990 and 2,990
		apply(s, "SAVE10").andExpect(status().isOk())
			.andExpect(jsonPath("$.coupon.code").value("SAVE10"))
			.andExpect(jsonPath("$.coupon.applied").value(true))
			.andExpect(jsonPath("$.coupon.discountPaise").value(7980))
			.andExpect(jsonPath("$.coupon.problem").doesNotExist())
			.andExpect(jsonPath("$.totals.couponDiscountPaise").value(7980))
			.andExpect(jsonPath("$.totals.itemsValuePaise").value(79800))
			.andExpect(jsonPath("$.items[0].couponSharePaise").value(4990))
			.andExpect(jsonPath("$.items[1].couponSharePaise").value(2990))
			.andExpect(jsonPath("$.shipments[0].couponSharePaise").value(4990))
			.andExpect(jsonPath("$.shipments[1].couponSharePaise").value(2990))
			// each shipment below Rs 500 after discount pays delivery
			.andExpect(jsonPath("$.totals.deliveryPaise").value(8000))
			.andExpect(jsonPath("$.totals.grandTotalPaise").value(79800 - 7980 + 8000));
	}

	@Test
	void FR_2_6_aPercentCouponIsCappedAtItsMaximumDiscount() throws Exception {
		Shopper s = shopper();
		add(s, variant("P5-128"), 1).andExpect(status().isOk()); // 19,999: 10% would be 1,999.90, cap 150
		apply(s, "SAVE10").andExpect(jsonPath("$.totals.couponDiscountPaise").value(15000))
			.andExpect(jsonPath("$.totals.grandTotalPaise").value(1999900 - 15000));
	}

	@Test
	void FR_2_6_codesAreMatchedWithoutRegardToCaseOrSurroundingSpaces() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1).andExpect(status().isOk());
		apply(s, "  sAvE10 ").andExpect(status().isOk()).andExpect(jsonPath("$.coupon.code").value("SAVE10"));
	}

	@Test
	void FR_2_6_aFlatCouponWithAMinimumNeedsTheItemsValueToReachIt() throws Exception {
		Shopper s = shopper();
		long m = variant("P1-M");
		add(s, m, 2).andExpect(status().isOk()); // 99,800: just below 99,900
		apply(s, "FLAT100").andExpect(status().isUnprocessableEntity())
			.andExpect(jsonPath("$.code").value("COUPON_MIN_ORDER_NOT_MET"))
			.andExpect(jsonPath("$.message").value(containsString("minimum order value")))
			.andExpect(jsonPath("$.correlationId").exists());
		view(s).andExpect(jsonPath("$.coupon").doesNotExist()); // a refusal leaves the cart as it was
		add(s, m, 1).andExpect(status().isOk());
		apply(s, "FLAT100").andExpect(status().isOk())
			.andExpect(jsonPath("$.coupon.discountPaise").value(10000))
			.andExpect(jsonPath("$.coupon.minOrderPaise").value(99900))
			.andExpect(jsonPath("$.totals.grandTotalPaise").value(149700 - 10000));
	}

	@Test
	void FR_2_6_aFlatCouponExactlyAtItsMinimumIsAccepted() throws Exception {
		Shopper s = shopper();
		add(s, newVariant("P7", "P7-B99900", 99_900), 1).andExpect(status().isOk());
		apply(s, "FLAT100").andExpect(status().isOk()).andExpect(jsonPath("$.coupon.applied").value(true));
	}

	@Test
	void FR_2_6_eachRejectionReasonIsSpecificAndLeavesTheCartUnchanged() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1).andExpect(status().isOk());
		apply(s, "NOPE123").andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("COUPON_NOT_FOUND"))
			.andExpect(jsonPath("$.message").value(containsString("not found")));
		apply(s, "OLDDEAL").andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("COUPON_EXPIRED"))
			.andExpect(jsonPath("$.message").value(containsString("expired")));
		apply(s, "SOON50").andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("COUPON_NOT_YET_VALID"));
		apply(s, "USEDUP").andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("COUPON_USAGE_LIMIT_REACHED"));
		apply(s, "FLAT100").andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("COUPON_MIN_ORDER_NOT_MET"));
		view(s).andExpect(jsonPath("$.coupon").doesNotExist()).andExpect(jsonPath("$.totals.couponDiscountPaise").value(0));
	}

	@Test
	void aRejectedCouponDoesNotReplaceTheOneAlreadyApplied() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1).andExpect(status().isOk());
		apply(s, "SAVE10").andExpect(status().isOk());
		apply(s, "OLDDEAL").andExpect(status().isUnprocessableEntity());
		view(s).andExpect(jsonPath("$.coupon.code").value("SAVE10")).andExpect(jsonPath("$.coupon.applied").value(true));
	}

	@Test
	void anEmptyCartCannotTakeACoupon() throws Exception {
		apply(shopper(), "SAVE10").andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("CART_EMPTY"));
	}

	@Test
	void aBlankOrOversizedCodeIsAValidationErrorAndGuessingTricksJustAreNotFound() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1).andExpect(status().isOk());
		apply(s, "").andExpect(status().isBadRequest());
		apply(s, "   ").andExpect(status().isBadRequest());
		apply(s, "X".repeat(41)).andExpect(status().isBadRequest());
		mvc.perform(post(CART + "/coupon").with(s.from()).cookie(s.cookie()).header("X-CSRF-Token", s.csrf())
			.contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
		apply(s, "' OR 1=1 --").andExpect(status().isNotFound());
		apply(s, "SAVE%").andExpect(status().isNotFound()); // no wildcard matching
		apply(s, "SAVE_0").andExpect(status().isNotFound());
	}

	@Test
	void onlyOneCouponPerCartANewOneReplacesTheOld() throws Exception {
		Shopper s = shopper();
		add(s, newVariant("P7", "P7-B150000", 150_000), 1).andExpect(status().isOk());
		apply(s, "SAVE10").andExpect(jsonPath("$.totals.couponDiscountPaise").value(15000));
		apply(s, "FLAT100").andExpect(jsonPath("$.coupon.code").value("FLAT100"))
			.andExpect(jsonPath("$.totals.couponDiscountPaise").value(10000));
		assertThat(jdbc.sql("SELECT count(*) FROM cart WHERE coupon_id IS NOT NULL").query(Long.class).single()).isEqualTo(1);
	}

	@Test
	void FR_2_6_theCouponCanBeRemoved_andRemovingWhenThereIsNoneSucceeds() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1).andExpect(status().isOk());
		removeCoupon(s).andExpect(status().isOk()).andExpect(jsonPath("$.coupon").doesNotExist());
		apply(s, "SAVE10").andExpect(status().isOk());
		removeCoupon(s).andExpect(status().isOk()).andExpect(jsonPath("$.coupon").doesNotExist())
			.andExpect(jsonPath("$.totals.couponDiscountPaise").value(0))
			.andExpect(jsonPath("$.totals.grandTotalPaise").value(49900 + 4000));
		removeCoupon(s).andExpect(status().isOk());
	}

	@Test
	void emptyingTheCartAlsoRemovesTheCoupon() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1).andExpect(status().isOk());
		apply(s, "SAVE10").andExpect(status().isOk());
		mvc.perform(delete(CART).with(s.from()).cookie(s.cookie()).header("X-CSRF-Token", s.csrf())).andExpect(status().isNoContent());
		add(s, variant("P1-M"), 1).andExpect(jsonPath("$.coupon").doesNotExist());
	}

	@Test
	void D_32_applyingNeverChangesTheUsageCount() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1).andExpect(status().isOk());
		apply(s, "SAVE10").andExpect(status().isOk());
		removeCoupon(s).andExpect(status().isOk());
		apply(s, "SAVE10").andExpect(status().isOk());
		assertThat(jdbc.sql("SELECT used_count FROM coupon WHERE code = 'SAVE10'").query(Integer.class).single()).isZero();
	}

	@Test
	void applyingIsNotUsing_soTwoShoppersCanHoldTheLastUseAndTheLimitShowsOnceItIsUsed() throws Exception {
		coupon("LAST1", "FLAT", 1_000, null, 0, "2026-01-01", "2099-12-31", 1, 0);
		Shopper a = shopper();
		Shopper b = shopper();
		add(a, variant("P1-M"), 1).andExpect(status().isOk());
		add(b, variant("P1-M"), 1).andExpect(status().isOk());
		apply(a, "LAST1").andExpect(status().isOk());
		apply(b, "LAST1").andExpect(status().isOk()); // only placing an order uses a coupon (T23)
		jdbc.sql("UPDATE coupon SET used_count = 1 WHERE code = 'LAST1'").update(); // what T23 will do for the first order
		view(a).andExpect(jsonPath("$.coupon.applied").value(false))
			.andExpect(jsonPath("$.coupon.problem.code").value("COUPON_USAGE_LIMIT_REACHED"));
		view(b).andExpect(jsonPath("$.coupon.applied").value(false));
	}

	// ---- a coupon that stops being valid is re-checked on every read and change ----

	@Test
	void FR_2_6_aCouponThatStopsQualifyingAfterACartChangeIsShownAsNotApplied_andIsNotCharged() throws Exception {
		Shopper s = shopper();
		long m = variant("P1-M");
		add(s, m, 3).andExpect(status().isOk()); // 149,700
		apply(s, "FLAT100").andExpect(jsonPath("$.coupon.applied").value(true));
		setQty(s, m, 1).andExpect(status().isOk()) // 49,900: below the 99,900 minimum
			.andExpect(jsonPath("$.coupon.code").value("FLAT100"))
			.andExpect(jsonPath("$.coupon.applied").value(false))
			.andExpect(jsonPath("$.coupon.discountPaise").value(0))
			.andExpect(jsonPath("$.coupon.problem.code").value("COUPON_MIN_ORDER_NOT_MET"))
			.andExpect(jsonPath("$.coupon.problem.message").exists())
			.andExpect(jsonPath("$.totals.couponDiscountPaise").value(0))
			.andExpect(jsonPath("$.items[0].couponSharePaise").value(0))
			.andExpect(jsonPath("$.totals.grandTotalPaise").value(49900 + 4000));
		view(s).andExpect(jsonPath("$.coupon.applied").value(false)); // a plain read says the same
		setQty(s, m, 3).andExpect(jsonPath("$.coupon.applied").value(true)) // qualifies again
			.andExpect(jsonPath("$.totals.couponDiscountPaise").value(10000));
	}

	@Test
	void FR_2_6_aCouponThatExpiresWhileInTheCartIsShownAsExpiredAndNotCharged() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1).andExpect(status().isOk());
		apply(s, "SAVE10").andExpect(status().isOk());
		jdbc.sql("UPDATE coupon SET valid_from = now() - interval '2 days', valid_to = now() - interval '1 second' WHERE code = 'SAVE10'").update();
		view(s).andExpect(jsonPath("$.coupon.applied").value(false))
			.andExpect(jsonPath("$.coupon.problem.code").value("COUPON_EXPIRED"))
			.andExpect(jsonPath("$.totals.couponDiscountPaise").value(0))
			.andExpect(jsonPath("$.totals.grandTotalPaise").value(49900 + 4000));
		removeCoupon(s).andExpect(jsonPath("$.coupon").doesNotExist());
	}

	@Test
	void aCouponWhoseUsageLimitIsReachedWhileInTheCartIsShownAsUsedUp() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1).andExpect(status().isOk());
		apply(s, "SAVE10").andExpect(status().isOk());
		jdbc.sql("UPDATE coupon SET usage_limit = 3, used_count = 3 WHERE code = 'SAVE10'").update();
		view(s).andExpect(jsonPath("$.coupon.problem.code").value("COUPON_USAGE_LIMIT_REACHED"))
			.andExpect(jsonPath("$.totals.couponDiscountPaise").value(0));
	}

	// ---- access control ----

	@Test
	void everyCouponCallNeedsASessionAndChangesNeedTheCsrfToken() throws Exception {
		mvc.perform(post(CART + "/coupon").contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"SAVE10\"}"))
			.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));
		mvc.perform(delete(CART + "/coupon")).andExpect(status().isUnauthorized());
		Shopper s = shopper();
		add(s, variant("P1-M"), 1).andExpect(status().isOk());
		for (String wrong : new String[] { null, "wrong" }) {
			for (MockHttpServletRequestBuilder b : List.of(post(CART + "/coupon").content("{\"code\":\"SAVE10\"}"), delete(CART + "/coupon"))) {
				b.with(s.from()).cookie(s.cookie()).contentType(MediaType.APPLICATION_JSON);
				if (wrong != null) {
					b.header("X-CSRF-Token", wrong);
				}
				mvc.perform(b).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_INVALID"));
			}
		}
		view(s).andExpect(jsonPath("$.coupon").doesNotExist());
	}

	@Test
	void NFR_8b_oneShoppersCouponIsInvisibleToAndUntouchableByAnother() throws Exception {
		Shopper a = shopper();
		Shopper b = shopper();
		add(a, variant("P1-M"), 1).andExpect(status().isOk());
		add(b, variant("P1-M"), 1).andExpect(status().isOk());
		apply(a, "SAVE10").andExpect(status().isOk());
		view(b).andExpect(jsonPath("$.coupon").doesNotExist()).andExpect(jsonPath("$.totals.couponDiscountPaise").value(0));
		removeCoupon(b).andExpect(status().isOk()); // b's own (empty) coupon slot; a's is untouched
		view(a).andExpect(jsonPath("$.coupon.code").value("SAVE10")).andExpect(jsonPath("$.coupon.applied").value(true));
		// a session that has no cart at all cannot attach a coupon to anyone's cart
		Shopper c = shopper();
		apply(c, "SAVE10").andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("CART_EMPTY"));
		assertThat(jdbc.sql("SELECT count(*) FROM cart WHERE coupon_id IS NOT NULL").query(Long.class).single()).isEqualTo(1);
	}

	// ---- concurrency ----

	private <T> List<T> inParallel(int count, java.util.function.IntFunction<Callable<T>> task) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(count);
		CountDownLatch ready = new CountDownLatch(count);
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
		ready.await();
		go.countDown();
		List<T> results = new ArrayList<>();
		for (Future<T> f : futures) {
			results.add(f.get(60, TimeUnit.SECONDS));
		}
		pool.shutdownNow();
		return results;
	}

	@Test
	void manyShoppersApplyingTheSameCouponAtOnceAllGetItAndTheUsageCountStaysZero() throws Exception {
		List<Shopper> shoppers = new ArrayList<>();
		for (int i = 0; i < 8; i++) {
			Shopper s = shopper();
			add(s, variant("P1-M"), 1).andExpect(status().isOk());
			shoppers.add(s);
		}
		List<Integer> statuses = inParallel(8, i -> () -> apply(shoppers.get(i), "SAVE10").andReturn().getResponse().getStatus());
		assertThat(statuses).containsOnly(200);
		assertThat(jdbc.sql("SELECT count(*) FROM cart WHERE coupon_id IS NOT NULL").query(Long.class).single()).isEqualTo(8);
		assertThat(jdbc.sql("SELECT used_count FROM coupon WHERE code = 'SAVE10'").query(Integer.class).single()).isZero();
	}

	@Test
	void differentCouponsAppliedToOneCartAtOnceLeaveExactlyOneAndAConsistentTotal() throws Exception {
		Shopper s = shopper();
		add(s, newVariant("P7", "P7-B150000", 150_000), 1).andExpect(status().isOk());
		inParallel(6, i -> () -> apply(s, i % 2 == 0 ? "SAVE10" : "FLAT100").andReturn().getResponse().getStatus());
		assertThat(jdbc.sql("SELECT count(*) FROM cart WHERE coupon_id IS NOT NULL").query(Long.class).single()).isEqualTo(1);
		String json = view(s).andReturn().getResponse().getContentAsString();
		String code = JsonPath.read(json, "$.coupon.code");
		int discount = JsonPath.read(json, "$.totals.couponDiscountPaise");
		assertThat(discount).isEqualTo(code.equals("SAVE10") ? 15_000 : 10_000);
		int grand = JsonPath.read(json, "$.totals.grandTotalPaise");
		assertThat(grand).isEqualTo(150_000 - discount);
	}

	@Test
	void changingQuantitiesAndApplyingACouponAtOnceAlwaysGivesAnInternallyConsistentCart() throws Exception {
		Shopper s = shopper();
		long m = variant("P1-M");
		add(s, m, 1).andExpect(status().isOk());
		List<String> bodies = inParallel(8, i -> () -> (i % 2 == 0 ? setQty(s, m, 1 + i % 4) : apply(s, "SAVE10"))
			.andReturn().getResponse().getContentAsString());
		for (String json : bodies) {
			if (json.contains("\"totals\"")) {
				long items = ((Number) JsonPath.read(json, "$.totals.itemsValuePaise")).longValue();
				long coupon = ((Number) JsonPath.read(json, "$.totals.couponDiscountPaise")).longValue();
				long delivery = ((Number) JsonPath.read(json, "$.totals.deliveryPaise")).longValue();
				long grand = ((Number) JsonPath.read(json, "$.totals.grandTotalPaise")).longValue();
				assertThat(grand).isEqualTo(items - coupon + delivery);
				assertThat(grand).isGreaterThanOrEqualTo(0);
			}
		}
	}

	@Test
	void couponAttemptsDoNotUseUpTheSessionOrCartAllowance() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1).andExpect(status().isOk());
		for (int i = 0; i < 5; i++) {
			apply(s, "NOPE" + i).andExpect(status().isNotFound());
		}
		mvc.perform(post("/api/v1/session").with(s.from()).cookie(s.cookie())).andExpect(status().isOk());
		view(s).andExpect(status().isOk());
	}
}
