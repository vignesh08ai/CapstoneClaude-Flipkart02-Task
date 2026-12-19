package com.storefront.catalogue;

import java.util.List;

/** Product page data (FR-1.4 to FR-1.6). */
public record ProductDetailResponse(
		long id,
		String title,
		String description,
		String brand,
		Category category,
		Seller seller,
		List<Spec> specs,
		double avgRating,
		int ratingCount,
		/** 0 means the product cannot be returned. */
		int returnWindowDays,
		boolean returnable,
		List<Image> images,
		List<Variant> variants) {

	public record Category(String slug, String name) {
	}

	public record Seller(long id, String name) {
	}

	public record Spec(String name, String value) {
	}

	/** {@code variantId} is null for an image shared by every variant; otherwise it is shown only for that variant. */
	public record Image(String url, String alt, Long variantId) {
	}

	/**
	 * Exact stock is not exposed. {@code lowStock} is true when 1 to 5 units remain, so the
	 * UI can show "Only a few left"; out-of-stock variants cannot be added to the cart (FR-1.6).
	 */
	public record Variant(
			long id,
			String sku,
			String size,
			String colour,
			long pricePaise,
			long mrpPaise,
			int discountPercent,
			boolean inStock,
			boolean lowStock) {
	}
}
