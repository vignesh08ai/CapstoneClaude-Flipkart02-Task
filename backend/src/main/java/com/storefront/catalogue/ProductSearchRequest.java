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
		@Pattern(regexp = Languages.PATTERN) String lang,
		@Min(0) Integer page,
		@Min(1) @Max(50) Integer size) {

	public static final int DEFAULT_PAGE_SIZE = 20;

	/** Fills in defaults so the rest of the code never has to handle missing values. */
	public ProductSearchRequest {
		q = blankToNull(q);
		category = category == null ? List.of() : category;
		brand = brand == null ? List.of() : brand;
		lang = lang == null ? Languages.DEFAULT : lang;
		page = page == null ? 0 : page;
		size = size == null ? DEFAULT_PAGE_SIZE : size;
		sort = effectiveSort(sort, q);
	}

	private static String blankToNull(String text) {
		if (text == null) {
			return null;
		}
		String trimmed = text.trim();
		return trimmed.isEmpty() ? null : trimmed;
	}

	/**
	 * Relevance ranking needs a keyword. With a keyword the default is relevance; without one it is
	 * newest first, and an explicit "relevance" is treated the same way.
	 */
	private static String effectiveSort(String requested, String keyword) {
		boolean hasKeyword = keyword != null;
		if (requested == null || requested.equals("relevance")) {
			return hasKeyword ? "relevance" : "newest";
		}
		return requested;
	}
}
