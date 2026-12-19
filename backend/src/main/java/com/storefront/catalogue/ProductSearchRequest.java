package com.storefront.catalogue;

import java.util.List;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Query parameters of {@code GET /api/v1/products} (FR-1.1, FR-1.2). Prices are in paise;
 * the UI converts to rupees for display.
 */
public record ProductSearchRequest(
		@Size(max = 100) String q,
		@Size(max = 10) List<@Pattern(regexp = "[a-z0-9-]{1,40}") String> category,
		@Size(max = 20) List<Long> brand,
		@Min(0) Long minPricePaise,
		@Min(0) Long maxPricePaise,
		@DecimalMin("0") @DecimalMax("5") Double minRating,
		Boolean inStock,
		@Pattern(regexp = "relevance|price_asc|price_desc|rating|newest") String sort,
		@Pattern(regexp = "en|hi") String lang,
		@Min(0) Integer page,
		@Min(1) @Max(50) Integer size) {

	public static final int DEFAULT_PAGE_SIZE = 20;

	public ProductSearchRequest {
		q = q == null ? null : q.trim();
		if (q != null && q.isEmpty()) {
			q = null;
		}
		category = category == null ? List.of() : category;
		brand = brand == null ? List.of() : brand;
		lang = lang == null ? "en" : lang;
		page = page == null ? 0 : page;
		size = size == null ? DEFAULT_PAGE_SIZE : size;
		// Relevance only makes sense with a keyword.
		sort = (sort == null || (sort.equals("relevance") && q == null)) ? (q == null ? "newest" : "relevance") : sort;
	}
}
