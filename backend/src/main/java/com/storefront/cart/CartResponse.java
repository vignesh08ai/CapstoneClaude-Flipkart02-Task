package com.storefront.cart;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The guest's cart. Each line carries the catalogue unit price and quantity x price in integer paise.
 * There is deliberately no total, discount, delivery charge or coupon: those rules are on hold (T15, T15a).
 */
public record CartResponse(List<Line> items, int itemCount, int maxQuantityPerLine) {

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
			long unitPricePaise,
			long mrpPaise,
			int quantity,
			long linePricePaise,
			/** The most the guest can set for this line now: the smaller of stock and the per-line limit (so stock above the limit is not revealed). */
			int maxQuantity,
			StockIssue stockIssue) {
	}

	public static CartResponse of(List<Line> lines) {
		int count = lines.stream().mapToInt(Line::quantity).sum();
		return new CartResponse(lines, count, CartService.MAX_QUANTITY_PER_LINE);
	}
}
