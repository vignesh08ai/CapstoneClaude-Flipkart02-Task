package com.storefront.cart;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.storefront.pricing.Pricing;

/**
 * The guest's cart with its priced breakdown, all amounts in integer paise (T15, T15a, FR-2.2, FR-2.5 to FR-2.10):
 * lines (unit price, MRP, % off, line total, share of the coupon), one shipment per seller (items value,
 * coupon share, delivery charge, total) and the cart totals. The breakdown is calculated again on every read
 * and change, so it can never be stale. {@code coupon} is absent when none is applied.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CartResponse(
		List<Line> items,
		int itemCount,
		int maxQuantityPerLine,
		CouponStatus coupon,
		List<Pricing.Shipment> shipments,
		Pricing.Totals totals) {

	/** Why a line cannot be bought as it stands. */
	public enum StockIssue {
		/** The variant has no stock left. */
		OUT_OF_STOCK,
		/** Some stock is left but less than the quantity in the cart. */
		REDUCED
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Line(
			long variantId,
			long productId,
			String title,
			String sku,
			String size,
			String colour,
			String imageUrl,
			String imageAlt,
			/** Selling price of one unit. */
			long unitPricePaise,
			/** List price (MRP) of one unit. */
			long mrpPaise,
			/** How far the selling price is below the MRP, in whole percent (0 when there is no discount). */
			int percentOff,
			int quantity,
			/** quantity x unit price, before any coupon. */
			long linePricePaise,
			/** quantity x MRP. */
			long lineMrpPaise,
			/** This line's share of the coupon discount (0 when no coupon applies). */
			long couponSharePaise,
			long sellerId,
			/** The most the guest can set for this line now: the smaller of stock and the per-line limit (so stock above the limit is not revealed). */
			int maxQuantity,
			StockIssue stockIssue) {
	}

	/** Why an applied coupon is not being used. */
	public record Problem(String code, String message) {
	}

	/**
	 * The coupon on the cart. {@code applied} is true when it is being used; when it is false it stays on the
	 * cart (so the shopper sees why) but takes nothing off, and {@code problem} says why.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record CouponStatus(String code, boolean applied, long discountPaise, long minOrderPaise, Problem problem) {
	}
}
