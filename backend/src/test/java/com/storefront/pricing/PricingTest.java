package com.storefront.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

import com.storefront.pricing.Pricing.CouponTerms;
import com.storefront.pricing.Pricing.Line;
import com.storefront.pricing.Pricing.Result;
import com.storefront.pricing.Pricing.Shipment;

/** The pricing rules of FR-2.2 and FR-2.5 to FR-2.10 as pure arithmetic, with no database. */
class PricingTest {

	private static Line line(long variant, long seller, long price, long mrp, int quantity) {
		return new Line(variant, seller, "Seller " + seller, price, mrp, quantity);
	}

	private static CouponTerms percent(long percent, Long cap) {
		return new CouponTerms(CouponType.PERCENT, percent, cap);
	}

	private static CouponTerms flat(long paise) {
		return new CouponTerms(CouponType.FLAT, paise, null);
	}

	// ---- FR-2.5 product discount ----

	@Test
	void theProductDiscountIsTheMrpMinusTheSellingPriceAndShownAsPercentOff() {
		Result r = Pricing.price(List.of(line(1, 1, 49900, 99900, 2)), null);
		assertThat(r.lines().get(0).percentOff()).isEqualTo(50);
		assertThat(r.lines().get(0).linePricePaise()).isEqualTo(99800);
		assertThat(r.lines().get(0).lineMrpPaise()).isEqualTo(199800);
		assertThat(r.totals().mrpTotalPaise()).isEqualTo(199800);
		assertThat(r.totals().itemsValuePaise()).isEqualTo(99800);
		assertThat(r.totals().productDiscountPaise()).isEqualTo(100000);
	}

	@Test
	void aLineWithNoDiscountShowsZeroPercentAndNoProductDiscount() {
		Result r = Pricing.price(List.of(line(1, 1, 19900, 19900, 1)), null);
		assertThat(r.lines().get(0).percentOff()).isZero();
		assertThat(r.totals().productDiscountPaise()).isZero();
	}

	// ---- FR-2.9 delivery ----

	@Test
	void deliveryIsFortyRupeesBelowFiveHundredAndFreeFromExactlyFiveHundred() {
		assertThat(Pricing.price(List.of(line(1, 1, 49_999, 49_999, 1)), null).shipments().get(0).deliveryChargePaise())
			.as("Rs 499.99 pays delivery").isEqualTo(4_000);
		Shipment atBoundary = Pricing.price(List.of(line(1, 1, 50_000, 50_000, 1)), null).shipments().get(0);
		assertThat(atBoundary.deliveryChargePaise()).as("exactly Rs 500 is free").isZero();
		assertThat(atBoundary.freeDelivery()).isTrue();
		assertThat(atBoundary.freeDeliveryRemainingPaise()).isZero();
		Shipment below = Pricing.price(List.of(line(1, 1, 49_999, 49_999, 1)), null).shipments().get(0);
		assertThat(below.freeDelivery()).isFalse();
		assertThat(below.freeDeliveryRemainingPaise()).isEqualTo(1);
		assertThat(below.totalPaise()).isEqualTo(49_999 + 4_000);
	}

	@Test
	void theFreeDeliveryCheckUsesTheValueAfterTheCouponShare() {
		// Rs 520 of items; a Rs 30 coupon brings the shipment to Rs 490, so delivery is charged
		Shipment s = Pricing.price(List.of(line(1, 1, 52_000, 52_000, 1)), flat(3_000)).shipments().get(0);
		assertThat(s.valueAfterDiscountsPaise()).isEqualTo(49_000);
		assertThat(s.deliveryChargePaise()).isEqualTo(4_000);
		// a Rs 20 coupon leaves exactly Rs 500: free
		Shipment exact = Pricing.price(List.of(line(1, 1, 52_000, 52_000, 1)), flat(2_000)).shipments().get(0);
		assertThat(exact.valueAfterDiscountsPaise()).isEqualTo(50_000);
		assertThat(exact.deliveryChargePaise()).isZero();
	}

	@Test
	void everySellerShipmentIsChargedAndCheckedOnItsOwn() {
		// seller 1: Rs 600 (free). seller 2: two lines of Rs 100 and Rs 150 (Rs 250: charged once). Seller 1's lines come first and are grouped.
		Result r = Pricing.price(List.of(line(1, 1, 30_000, 40_000, 1), line(2, 2, 10_000, 10_000, 1),
				line(3, 1, 30_000, 30_000, 1), line(4, 2, 15_000, 20_000, 1)), null);
		assertThat(r.shipments()).hasSize(2);
		assertThat(r.shipments().get(0).sellerId()).isEqualTo(1);
		assertThat(r.shipments().get(0).variantIds()).containsExactly(1L, 3L);
		assertThat(r.shipments().get(0).itemsValuePaise()).isEqualTo(60_000);
		assertThat(r.shipments().get(0).deliveryChargePaise()).isZero();
		assertThat(r.shipments().get(1).variantIds()).containsExactly(2L, 4L);
		assertThat(r.shipments().get(1).itemsValuePaise()).isEqualTo(25_000);
		assertThat(r.shipments().get(1).deliveryChargePaise()).isEqualTo(4_000);
		assertThat(r.totals().deliveryPaise()).isEqualTo(4_000);
		assertThat(r.totals().grandTotalPaise()).isEqualTo(85_000 + 4_000);
	}

	@Test
	void twoSmallShipmentsPayDeliveryTwiceEvenWhenTheCartIsAboveFiveHundred() {
		Result r = Pricing.price(List.of(line(1, 1, 30_000, 30_000, 1), line(2, 2, 30_000, 30_000, 1)), null);
		assertThat(r.totals().itemsValuePaise()).isEqualTo(60_000);
		assertThat(r.totals().deliveryPaise()).isEqualTo(8_000);
	}

	@Test
	void anEmptyCartCostsNothingAndHasNoShipments() {
		Result r = Pricing.price(List.of(), percent(10, null));
		assertThat(r.shipments()).isEmpty();
		assertThat(r.lines()).isEmpty();
		assertThat(r.totals().grandTotalPaise()).isZero();
		assertThat(r.totals().deliveryPaise()).isZero();
		assertThat(r.totals().couponDiscountPaise()).isZero();
	}

	// ---- FR-2.6 to FR-2.8 coupon discount and sharing ----

	@Test
	void aPercentCouponIsRoundedToTheNearestPaisaAndCapped() {
		assertThat(Pricing.couponDiscount(percent(10, null), 10_005)).isEqualTo(1_001);
		assertThat(Pricing.couponDiscount(percent(10, 1_000L), 10_005)).isEqualTo(1_000);
		assertThat(Pricing.couponDiscount(percent(10, 5_000L), 10_005)).isEqualTo(1_001);
	}

	@Test
	void aFlatCouponIsNeverMoreThanTheItemsValueSoTheTotalNeverGoesBelowZero() {
		assertThat(Pricing.couponDiscount(flat(10_000), 4_000)).isEqualTo(4_000);
		Result r = Pricing.price(List.of(line(1, 1, 4_000, 4_000, 1)), flat(10_000));
		assertThat(r.totals().couponDiscountPaise()).isEqualTo(4_000);
		assertThat(r.totals().grandTotalPaise()).isEqualTo(4_000); // only the delivery charge is left
		assertThat(r.shipments().get(0).valueAfterDiscountsPaise()).isZero();
	}

	@Test
	void aHundredPercentCouponLeavesOnlyDelivery() {
		Result r = Pricing.price(List.of(line(1, 1, 7_777, 9_999, 3)), percent(100, null));
		assertThat(r.totals().couponDiscountPaise()).isEqualTo(23_331);
		assertThat(r.totals().grandTotalPaise()).isEqualTo(4_000);
	}

	@Test
	void noCouponOrNothingToDiscountGivesZero() {
		assertThat(Pricing.couponDiscount(null, 10_000)).isZero();
		assertThat(Pricing.couponDiscount(percent(10, null), 0)).isZero();
		assertThat(Pricing.couponDiscount(flat(500), 0)).isZero();
	}

	@Test
	void theCouponIsSharedAcrossLinesAndSellersInProportionToValueAndTheSharesAddUp() {
		// 3 lines worth 100, 100, 100 (rupees) and a Rs 1.00 coupon: 34 + 33 + 33 paise
		Result r = Pricing.price(List.of(line(1, 1, 10_000, 10_000, 1), line(2, 2, 10_000, 10_000, 1), line(3, 3, 10_000, 10_000, 1)),
				flat(100));
		assertThat(r.lines().stream().map(Pricing.PricedLine::couponSharePaise)).containsExactly(34L, 33L, 33L);
		assertThat(r.shipments().stream().map(Shipment::couponSharePaise)).containsExactly(34L, 33L, 33L);
		assertThat(r.shipments().stream().mapToLong(Shipment::couponSharePaise).sum()).isEqualTo(100);
	}

	@Test
	void theCouponIsSharedByValueSoTheBiggerLineGetsTheBiggerShare() {
		Result r = Pricing.price(List.of(line(1, 1, 30_000, 30_000, 1), line(2, 1, 10_000, 10_000, 3)), flat(4_000));
		assertThat(r.lines().get(0).couponSharePaise()).isEqualTo(2_000);
		assertThat(r.lines().get(1).couponSharePaise()).isEqualTo(2_000);
	}

	@Test
	void theCouponDoesNotReduceTheDeliveryCharge() {
		Result r = Pricing.price(List.of(line(1, 1, 10_000, 10_000, 1)), flat(500));
		assertThat(r.totals().deliveryPaise()).isEqualTo(4_000);
		assertThat(r.totals().grandTotalPaise()).isEqualTo(10_000 - 500 + 4_000);
	}

	// ---- bad input ----

	@Test
	void badInputIsRefusedNotPricedWrongly() {
		assertThatThrownBy(() -> Pricing.price(List.of(line(1, 1, 100, 100, 0)), null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> Pricing.price(List.of(line(1, 1, -1, 100, 1)), null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> Pricing.price(List.of(line(1, 1, 100, -1, 1)), null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> Pricing.price(List.of(line(1, 1, Long.MAX_VALUE, Long.MAX_VALUE, 2)), null))
			.isInstanceOf(ArithmeticException.class);
	}

	// ---- properties over many random carts ----

	@Test
	void property_everyRandomCartAddsUpExactlyNeverGoesNegativeAndFollowsTheDeliveryRule() {
		Random random = new Random(1_219_2026L); // fixed seed: the same carts on every run
		for (int round = 0; round < 20_000; round++) {
			int n = random.nextInt(9);
			List<Line> lines = new ArrayList<>();
			for (int i = 0; i < n; i++) {
				long mrp = 100 + random.nextInt(random.nextBoolean() ? 100_000 : 5_000_000);
				long price = Math.max(1, mrp - random.nextInt((int) Math.min(mrp, 2_000_000)));
				lines.add(line(i + 1, 1 + random.nextInt(4), price, mrp, 1 + random.nextInt(10)));
			}
			CouponTerms coupon = switch (random.nextInt(4)) {
				case 0 -> null;
				case 1 -> percent(1 + random.nextInt(100), random.nextBoolean() ? null : (long) (1 + random.nextInt(500_000)));
				case 2 -> flat(1 + random.nextInt(2_000_000));
				default -> percent(random.nextInt(100) + 1, 1L);
			};
			Result r = Pricing.price(lines, coupon);

			long items = r.lines().stream().mapToLong(Pricing.PricedLine::linePricePaise).sum();
			long shares = r.lines().stream().mapToLong(Pricing.PricedLine::couponSharePaise).sum();
			assertThat(r.totals().itemsValuePaise()).as("round %d", round).isEqualTo(items);
			assertThat(shares).as("round %d: line shares add up to the coupon discount", round).isEqualTo(r.totals().couponDiscountPaise());
			assertThat(r.shipments().stream().mapToLong(Shipment::couponSharePaise).sum()).as("round %d: shipment shares", round)
				.isEqualTo(r.totals().couponDiscountPaise());
			assertThat(r.totals().couponDiscountPaise()).as("round %d", round).isBetween(0L, items);
			for (Pricing.PricedLine l : r.lines()) {
				assertThat(l.couponSharePaise()).as("round %d: no line goes below zero", round).isBetween(0L, l.linePricePaise());
				assertThat(l.percentOff()).isBetween(0, 100);
			}
			long delivery = 0;
			long shipmentTotals = 0;
			long shipmentItems = 0;
			for (Shipment s : r.shipments()) {
				assertThat(s.valueAfterDiscountsPaise()).isGreaterThanOrEqualTo(0);
				long expected = s.valueAfterDiscountsPaise() >= 50_000 ? 0 : 4_000;
				assertThat(s.deliveryChargePaise()).as("round %d: delivery rule", round).isEqualTo(expected);
				assertThat(s.totalPaise()).isEqualTo(s.valueAfterDiscountsPaise() + s.deliveryChargePaise());
				delivery += s.deliveryChargePaise();
				shipmentTotals += s.totalPaise();
				shipmentItems += s.itemsValuePaise();
			}
			assertThat(shipmentItems).isEqualTo(items);
			assertThat(r.totals().deliveryPaise()).isEqualTo(delivery);
			assertThat(r.totals().grandTotalPaise()).as("round %d: grand total is the sum of the shipments", round).isEqualTo(shipmentTotals);
			assertThat(r.totals().grandTotalPaise()).isGreaterThanOrEqualTo(0);
			assertThat(r.totals().productDiscountPaise()).isGreaterThanOrEqualTo(0);
			assertThat(r.totals().grandTotalPaise()).isEqualTo(items - r.totals().couponDiscountPaise() + delivery);
		}
	}
}
