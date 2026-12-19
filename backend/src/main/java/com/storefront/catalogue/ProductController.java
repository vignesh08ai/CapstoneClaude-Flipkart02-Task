package com.storefront.catalogue;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.storefront.common.api.ApiException;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/api/v1/products")
@Tag(name = "Catalogue")
class ProductController {

	private final ProductSearchRepository search;
	private final ProductDetailRepository detail;

	ProductController(ProductSearchRepository search, ProductDetailRepository detail) {
		this.search = search;
		this.detail = detail;
	}

	@GetMapping
	@Operation(summary = "Search and filter products",
			description = "Keyword search plus filters. Prices are in paise. Facet counts ignore their own filter.")
	ProductSearchResponse search(@Valid @ModelAttribute ProductSearchRequest request) {
		if (request.minPricePaise() != null && request.maxPricePaise() != null
				&& request.minPricePaise() > request.maxPricePaise()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PRICE_RANGE",
					"minPricePaise must not be greater than maxPricePaise");
		}
		return search.search(request);
	}

	@GetMapping("/{id}")
	@Operation(summary = "Product details with variants, images, specifications and seller")
	ProductDetailResponse get(@PathVariable long id,
			@RequestParam(defaultValue = Languages.DEFAULT) @Pattern(regexp = Languages.PATTERN) String lang) {
		return detail.find(id, lang)
			.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND", "Product not found"));
	}
}
