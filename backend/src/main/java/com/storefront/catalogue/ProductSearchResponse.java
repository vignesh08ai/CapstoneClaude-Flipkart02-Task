package com.storefront.catalogue;

import java.util.List;

/** Result page plus facet counts for the filter panel (FR-1.1 to FR-1.3). */
public record ProductSearchResponse(
		List<ProductSummary> items,
		int page,
		int size,
		long totalItems,
		int totalPages,
		Facets facets) {

	public record ProductSummary(
			long id,
			String title,
			String brand,
			String categorySlug,
			String imageUrl,
			long pricePaise,
			long maxPricePaise,
			long mrpPaise,
			int discountPercent,
			double avgRating,
			int ratingCount,
			boolean inStock,
			boolean returnable) {
	}

	public record Facets(List<CategoryFacet> categories, List<BrandFacet> brands, PriceRange priceRange) {
	}

	public record CategoryFacet(String slug, String name, long count) {
	}

	public record BrandFacet(long id, String name, long count) {
	}

	/** Null bounds when nothing matches. */
	public record PriceRange(Long minPaise, Long maxPaise) {
	}
}
