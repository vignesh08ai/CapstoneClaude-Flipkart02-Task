package com.storefront.catalogue;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.storefront.testsupport.StandardCatalogueTest;

/** FR-1.4 to FR-1.6: product page data. */
class ProductDetailIT extends StandardCatalogueTest {

	private long idOf(String ref) {
		return jdbc.sql("SELECT id FROM product WHERE external_ref = :ref").param("ref", ref).query(Long.class).single();
	}

	private ResultActions detail(String ref, String query) throws Exception {
		return mvc.perform(get("/api/v1/products/" + idOf(ref) + query));
	}

	@Test
	void showsAllProductPageData() throws Exception {
		detail("P1", "").andExpect(status().isOk())
			.andExpect(jsonPath("$.title").value("Urbanwave Classic T-Shirt"))
			.andExpect(jsonPath("$.description").value("Soft everyday tee."))
			.andExpect(jsonPath("$.brand").value("Urbanwave"))
			.andExpect(jsonPath("$.category.slug").value("fashion"))
			.andExpect(jsonPath("$.category.name").value("Fashion"))
			.andExpect(jsonPath("$.seller.name").value("Metro Retail"))
			.andExpect(jsonPath("$.avgRating").value(4.5))
			.andExpect(jsonPath("$.ratingCount").value(100))
			.andExpect(jsonPath("$.returnWindowDays").value(15))
			.andExpect(jsonPath("$.returnable").value(true))
			.andExpect(jsonPath("$.images", hasSize(4)))
			.andExpect(jsonPath("$.images[0].url").value("https://img.test/P1-1.png"))
			.andExpect(jsonPath("$.images[0].alt").isNotEmpty());
	}

	@Test
	void everyImageSaysWhichVariantItBelongsTo() throws Exception {
		long m = jdbc.sql("SELECT id FROM variant WHERE sku = 'P1-M'").query(Long.class).single();
		// shared pictures first (variantId null = every variant), then the pictures of P1-M only
		detail("P1", "").andExpect(jsonPath("$.images[?(@.variantId == null)].url")
				.value(contains("https://img.test/P1-1.png", "https://img.test/P1-2.png")))
			.andExpect(jsonPath("$.images[?(@.variantId == " + m + ")].url")
				.value(contains("https://img.test/P1-M-1.png", "https://img.test/P1-M-2.png")))
			.andExpect(jsonPath("$.images[?(@.variantId == " + m + ")].alt").value(contains(
					"Urbanwave Classic T-Shirt - Black M - image 1", "Urbanwave Classic T-Shirt - Black M - image 2")));
		// P1-L has none of its own: nothing in the list names it, so the page falls back to the shared pictures
		long l = jdbc.sql("SELECT id FROM variant WHERE sku = 'P1-L'").query(Long.class).single();
		detail("P1", "").andExpect(jsonPath("$.images[?(@.variantId == " + l + ")]").isEmpty());
		// a product with no variant pictures still lists only shared ones
		detail("P2", "").andExpect(jsonPath("$.images[?(@.variantId != null)]").isEmpty());
	}

	@Test
	void searchThumbnailIsStillASharedPicture() throws Exception {
		mvc.perform(get("/api/v1/products").param("q", "Classic T-Shirt"))
			.andExpect(jsonPath("$.items[0].imageUrl").value("https://img.test/P1-1.png"));
	}

	@Test
	void specificationsKeepTheirOrder() throws Exception {
		detail("P1", "").andExpect(jsonPath("$.specs[*].name").value(contains("Fabric", "Fit")))
			.andExpect(jsonPath("$.specs[*].value").value(contains("Cotton", "Regular")));
		detail("P2", "").andExpect(jsonPath("$.specs", hasSize(0)));
	}

	@Test
	void variantsCarryOwnPriceDiscountAndStockState() throws Exception {
		detail("P1", "").andExpect(jsonPath("$.variants", hasSize(2)))
			// cheapest first
			.andExpect(jsonPath("$.variants[0].sku").value("P1-M"))
			.andExpect(jsonPath("$.variants[0].size").value("M"))
			.andExpect(jsonPath("$.variants[0].colour").value("Black"))
			.andExpect(jsonPath("$.variants[0].pricePaise").value(49900))
			.andExpect(jsonPath("$.variants[0].mrpPaise").value(99900))
			.andExpect(jsonPath("$.variants[0].discountPercent").value(50))
			.andExpect(jsonPath("$.variants[0].inStock").value(true))
			.andExpect(jsonPath("$.variants[0].lowStock").value(false))
			// 3 left: in stock but flagged low
			.andExpect(jsonPath("$.variants[1].sku").value("P1-L"))
			.andExpect(jsonPath("$.variants[1].inStock").value(true))
			.andExpect(jsonPath("$.variants[1].lowStock").value(true));
	}

	@Test
	void outOfStockVariantIsMarkedAndExactStockIsNotExposed() throws Exception {
		detail("P3", "").andExpect(jsonPath("$.variants[0].inStock").value(false))
			.andExpect(jsonPath("$.variants[0].lowStock").value(false));
		detail("P1", "").andExpect(jsonPath("$.variants[0].available").doesNotExist())
			.andExpect(jsonPath("$.variants[0].stock").doesNotExist());
	}

	@Test
	void notReturnableCategoryIsFlagged() throws Exception {
		detail("P7", "").andExpect(jsonPath("$.returnWindowDays").value(0))
			.andExpect(jsonPath("$.returnable").value(false));
	}

	@Test
	void hindiTextWithEnglishFallback() throws Exception {
		detail("P1", "?lang=hi").andExpect(jsonPath("$.title").value("अर्बनवेव क्लासिक टी-शर्ट"))
			.andExpect(jsonPath("$.description").value("रोज़ाना पहनने के लिए नरम टी-शर्ट।"));
		detail("P2", "?lang=hi").andExpect(jsonPath("$.title").value("Urbanwave Premium Jeans"));
	}

	@Test
	void unsupportedLanguageIsRejectedTheSameWayAsInSearch() throws Exception {
		detail("P1", "?lang=fr").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.fieldErrors[0].field").value("lang"));
		mvc.perform(get("/api/v1/products").param("lang", "fr"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
	}

	@Test
	void unknownProductIs404() throws Exception {
		mvc.perform(get("/api/v1/products/999999"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
	}

	@Test
	void productWithoutVariantsIs404() throws Exception {
		detail("P9", "").andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
	}

	@Test
	void nonNumericIdIs400() throws Exception {
		mvc.perform(get("/api/v1/products/abc")).andExpect(status().isBadRequest());
	}
}
