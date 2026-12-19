package com.storefront.pricing;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.storefront.common.money.Discounts;

/**
 * Prices a cart (T15, T15a; FR-2.2, FR-2.5 to FR-2.10). Pure integer-paise arithmetic with no database,
 * clock or framework, so every rule can be tested exhaustively.
 *
 * <ol>
 * <li>Each line costs its selling price x quantity. The difference from the MRP is the product discount,
 * always applied (FR-2.5).</li>
 * <li>At most one coupon comes off the items value; it can never exceed it, so no total goes below zero
 * (FR-2.7).</li>
 * <li>The coupon discount is shared across lines in proportion to line value with the largest-remainder
 * method, so the shares add up exactly (FR-2.8, decision D-30).</li>
 * <li>Lines are grouped by seller, one shipment per seller (D-1). A shipment pays {@value #DELIVERY_CHARGE_PAISE}
 * paise delivery unless its value after discounts is at least {@value #FREE_DELIVERY_FROM_PAISE} paise
 * (FR-2.9). Coupons never reduce the delivery charge. Cash on delivery adds no fee (FR-2.10), so the payment
 * method is not an input.</li>
 * </ol>
 */
public final class Pricing {

	/** Rs 40 per seller shipment (FR-2.9). */
	public static final long DELIVERY_CHARGE_PAISE = 4_000;
	/** A shipment worth this much or more after discounts is delivered free: Rs 500 (FR-2.9). */
	public static final long FREE_DELIVERY_FROM_PAISE = 50_000;

	private Pricing() {
	}

	/** One cart line. {@code mrpPaise} is the list price, {@code unitPricePaise} the selling price, both per unit. */
	public record Line(long variantId, long sellerId, String sellerName, long unitPricePaise, long mrpPaise, int quantity) {
	}

	/** The rule of a coupon, without its eligibility rules (those are in {@link CouponRules}). */
	public record CouponTerms(CouponType type, long value, Long maxDiscountPaise) {
	}

	public record PricedLine(long variantId, long linePricePaise, long lineMrpPaise, int percentOff, long couponSharePaise) {
	}

	/** One seller's shipment. {@code totalPaise} is what it costs including delivery. */
	public record Shipment(
			long sellerId,
			String sellerName,
			List<Long> variantIds,
			long itemsValuePaise,
			long couponSharePaise,
			long valueAfterDiscountsPaise,
			long deliveryChargePaise,
			boolean freeDelivery,
			long freeDeliveryRemainingPaise,
			long totalPaise) {
	}

	public record Totals(
			long mrpTotalPaise,
			long itemsValuePaise,
			long productDiscountPaise,
			long couponDiscountPaise,
			long deliveryPaise,
			long grandTotalPaise) {
	}

	public record Result(List<PricedLine> lines, List<Shipment> shipments, Totals totals) {
	}

	/** What the coupon takes off an items value: never more than the value, and never more than the cap. */
	public static long couponDiscount(CouponTerms coupon, long itemsValuePaise) {
		if (coupon == null || itemsValuePaise <= 0) {
			return 0;
		}
		long discount = switch (coupon.type()) {
			case PERCENT -> {
				long percent = Discounts.percentOf(itemsValuePaise, (int) coupon.value());
				yield coupon.maxDiscountPaise() == null ? percent : Math.min(percent, coupon.maxDiscountPaise());
			}
			case FLAT -> coupon.value();
		};
		return Math.min(discount, itemsValuePaise);
	}

	/**
	 * Prices the lines. {@code coupon} is null for none; the caller has already checked that it may be
	 * used ({@link CouponRules}). Lines come back in the order given, shipments in order of first appearance.
	 */
	public static Result price(List<Line> lines, CouponTerms coupon) {
		int n = lines.size();
		long[] linePrice = new long[n];
		long[] lineMrp = new long[n];
		long itemsValue = 0;
		long mrpTotal = 0;
		for (int i = 0; i < n; i++) {
			Line line = lines.get(i);
			if (line.quantity() < 1 || line.unitPricePaise() < 0 || line.mrpPaise() < 0) {
				throw new IllegalArgumentException("quantity must be at least 1 and prices must not be negative");
			}
			linePrice[i] = Math.multiplyExact(line.unitPricePaise(), (long) line.quantity());
			lineMrp[i] = Math.multiplyExact(line.mrpPaise(), (long) line.quantity());
			itemsValue = Math.addExact(itemsValue, linePrice[i]);
			mrpTotal = Math.addExact(mrpTotal, lineMrp[i]);
		}

		long couponDiscount = couponDiscount(coupon, itemsValue);
		long[] share = Discounts.allocate(couponDiscount, linePrice);

		List<PricedLine> priced = new ArrayList<>(n);
		Map<Long, List<Integer>> bySeller = new LinkedHashMap<>();
		for (int i = 0; i < n; i++) {
			Line line = lines.get(i);
			priced.add(new PricedLine(line.variantId(), linePrice[i], lineMrp[i],
					Discounts.percentOff(line.mrpPaise(), line.unitPricePaise()), share[i]));
			bySeller.computeIfAbsent(line.sellerId(), k -> new ArrayList<>()).add(i);
		}

		List<Shipment> shipments = new ArrayList<>();
		long delivery = 0;
		for (Map.Entry<Long, List<Integer>> entry : bySeller.entrySet()) {
			long value = 0;
			long couponShare = 0;
			List<Long> variantIds = new ArrayList<>();
			for (int i : entry.getValue()) {
				value += linePrice[i];
				couponShare += share[i];
				variantIds.add(lines.get(i).variantId());
			}
			long after = value - couponShare;
			boolean free = after >= FREE_DELIVERY_FROM_PAISE;
			long charge = free ? 0 : DELIVERY_CHARGE_PAISE;
			long remaining = free ? 0 : FREE_DELIVERY_FROM_PAISE - after;
			delivery += charge;
			shipments.add(new Shipment(entry.getKey(), lines.get(entry.getValue().get(0)).sellerName(), variantIds, value,
					couponShare, after, charge, free, remaining, after + charge));
		}

		Totals totals = new Totals(mrpTotal, itemsValue, mrpTotal - itemsValue, couponDiscount, delivery,
				itemsValue - couponDiscount + delivery);
		return new Result(priced, shipments, totals);
	}
}
