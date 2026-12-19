package com.storefront.catalogue;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.storefront.testsupport.StandardCatalogueTest;

/** FR-1.1 to FR-1.3: keyword search, filters, sorting, facets and paging on a known data set. */
class ProductSearchIT extends StandardCatalogueTest {

	private ResultActions search(String query) throws Exception {
		return mvc.perform(get("/api/v1/products" + (query.isEmpty() ? "" : "?" + query)));
	}

	// ---- basics ----

	@Test
	void listsSellableProductsNewestFirstAndHidesProductsWithoutVariants() throws Exception {
		search("").andExpect(status().isOk())
			.andExpect(jsonPath("$.totalItems").value(8))
			.andExpect(jsonPath("$.items[*].title").value(contains("Urbanwave Classic T-Shirt",
					"Urbanwave Premium Jeans", "Voltix Pro Headphones", "Sonara Smart Watch", "Nexora 5G Smartphone",
					"Lighthouse Press Novel", "Spice Route Masala Tea", "Kiraya Eco Kurta")));
	}

	@Test
	void summaryShowsPriceDiscountStockAndReturnability() throws Exception {
		search("q=classic").andExpect(status().isOk())
			.andExpect(jsonPath("$.items", hasSize(1)))
			.andExpect(jsonPath("$.items[0].pricePaise").value(49900))
			.andExpect(jsonPath("$.items[0].maxPricePaise").value(54900))
			.andExpect(jsonPath("$.items[0].mrpPaise").value(99900))
			.andExpect(jsonPath("$.items[0].discountPercent").value(50))
			.andExpect(jsonPath("$.items[0].inStock").value(true))
			.andExpect(jsonPath("$.items[0].returnable").value(true))
			.andExpect(jsonPath("$.items[0].imageUrl").value("https://img.test/P1-1.png"));
		search("q=jeans").andExpect(jsonPath("$.items[0].discountPercent").value(0));
		search("q=masala").andExpect(jsonPath("$.items[0].returnable").value(false));
		search("q=headphones").andExpect(jsonPath("$.items[0].inStock").value(false));
	}

	// ---- keyword search (FR-1.1) ----

	@Test
	void keywordMatchesTitleBrandAndDescription() throws Exception {
		search("q=urbanwave").andExpect(jsonPath("$.totalItems").value(2));
		search("q=denim").andExpect(jsonPath("$.items[0].title").value("Urbanwave Premium Jeans"));
	}

	@Test
	void keywordMatchesPartWordsAndIgnoresCase() throws Exception {
		search("q=SHIRT").andExpect(jsonPath("$.items[*].title").value(contains("Urbanwave Classic T-Shirt")));
	}

	@Test
	void everyWordMustMatch() throws Exception {
		search("q=urbanwave jeans").andExpect(jsonPath("$.items[*].title").value(contains("Urbanwave Premium Jeans")));
		search("q=urbanwave kurta").andExpect(jsonPath("$.totalItems").value(0));
	}

	@Test
	void hindiKeywordFindsProductEvenWhenUiLanguageIsEnglish() throws Exception {
		search("q=कुर्ता").andExpect(jsonPath("$.items[*].title").value(contains("Kiraya Eco Kurta")));
	}

	@Test
	void relevanceRanksTitleMatchesAheadByRating() throws Exception {
		search("q=urbanwave&sort=relevance").andExpect(
				jsonPath("$.items[*].title").value(contains("Urbanwave Classic T-Shirt", "Urbanwave Premium Jeans")));
	}

	/** Sends the keyword as a real parameter, so the test controls the exact characters the server sees. */
	private ResultActions searchFor(String keyword) throws Exception {
		return mvc.perform(get("/api/v1/products").param("q", keyword));
	}

	@Test
	void likeWildcardsInInputAreTreatedAsPlainText() throws Exception {
		searchFor("100%").andExpect(jsonPath("$.items[*].title").value(contains("Spice Route Masala Tea")));
		// "%" alone would match everything if it were a wildcard; only the description containing a literal % matches
		searchFor("%").andExpect(jsonPath("$.totalItems").value(1));
		// "_" alone would match everything if it were a wildcard; no title or description contains an underscore
		searchFor("_").andExpect(jsonPath("$.totalItems").value(0));
	}

	@Test
	void sqlInjectionAttemptIsHarmless() throws Exception {
		searchFor("'; DROP TABLE product; --").andExpect(status().isOk())
			.andExpect(jsonPath("$.totalItems").value(0));
		searchFor("x' OR '1'='1").andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(0));
		search("").andExpect(jsonPath("$.totalItems").value(8));
	}

	@Test
	void noMatchGivesEmptyResultAndEmptyFacets() throws Exception {
		search("q=zzzzzz").andExpect(status().isOk())
			.andExpect(jsonPath("$.items", empty()))
			.andExpect(jsonPath("$.totalItems").value(0))
			.andExpect(jsonPath("$.totalPages").value(0))
			.andExpect(jsonPath("$.facets.categories", empty()))
			.andExpect(jsonPath("$.facets.priceRange.minPaise").doesNotExist());
	}

	// ---- filters (FR-1.2) ----

	@Test
	void filtersByCategory() throws Exception {
		search("category=fashion").andExpect(jsonPath("$.totalItems").value(3));
		search("category=fashion&category=books").andExpect(jsonPath("$.totalItems").value(4));
	}

	@Test
	void filtersByBrand() throws Exception {
		Long id = jdbc.sql("SELECT id FROM brand WHERE name = 'Voltix'").query(Long.class).single();
		search("brand=" + id).andExpect(jsonPath("$.items[*].title").value(contains("Voltix Pro Headphones")));
	}

	@Test
	void filtersByPriceRangeUsingCheapestVariant() throws Exception {
		// P2 = 199900, P3 = 149900. P1 (49900 to 54900) is below the range.
		search("minPricePaise=100000&maxPricePaise=200000").andExpect(
				jsonPath("$.items[*].title").value(containsInAnyOrder("Urbanwave Premium Jeans", "Voltix Pro Headphones")));
	}

	@Test
	void priceRangeBoundsAreInclusive() throws Exception {
		search("minPricePaise=19900&maxPricePaise=19900").andExpect(jsonPath("$.totalItems").value(1));
	}

	@Test
	void rejectsInvertedPriceRange() throws Exception {
		search("minPricePaise=500&maxPricePaise=100").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_PRICE_RANGE"));
	}

	@Test
	void filtersByMinimumRating() throws Exception {
		search("minRating=4.5").andExpect(jsonPath("$.items[*].title").value(containsInAnyOrder(
				"Urbanwave Classic T-Shirt", "Sonara Smart Watch", "Lighthouse Press Novel")));
	}

	@Test
	void filtersInStockOnly() throws Exception {
		search("inStock=true").andExpect(jsonPath("$.totalItems").value(7));
	}

	@Test
	void filtersCombineAndOnlyNarrow() throws Exception {
		search("category=fashion&minRating=4.2&q=urbanwave").andExpect(
				jsonPath("$.items[*].title").value(contains("Urbanwave Classic T-Shirt")));
	}

	// ---- facets ----

	@Test
	void facetsIgnoreTheirOwnFilterSoUsersCanSwitch() throws Exception {
		search("category=fashion").andExpect(status().isOk())
			.andExpect(jsonPath("$.totalItems").value(3))
			// every category is still listed, with counts for the other active filters
			.andExpect(jsonPath("$.facets.categories", hasSize(5)))
			.andExpect(jsonPath("$.facets.categories[?(@.slug=='fashion')].count").value(contains(3)))
			.andExpect(jsonPath("$.facets.categories[?(@.slug=='electronics')].count").value(contains(2)))
			// brands are limited to the selected category
			.andExpect(jsonPath("$.facets.brands[*].name").value(containsInAnyOrder("Urbanwave", "Kiraya")))
			.andExpect(jsonPath("$.facets.brands[?(@.name=='Urbanwave')].count").value(contains(2)));
	}

	@Test
	void priceRangeFacetCoversMatchingProducts() throws Exception {
		search("category=fashion").andExpect(jsonPath("$.facets.priceRange.minPaise").value(49900))
			.andExpect(jsonPath("$.facets.priceRange.maxPaise").value(199900));
	}

	// ---- sorting and paging ----

	@Test
	void sortsByPrice() throws Exception {
		search("sort=price_asc").andExpect(jsonPath("$.items[0].title").value("Spice Route Masala Tea"));
		search("sort=price_desc").andExpect(jsonPath("$.items[0].title").value("Nexora 5G Smartphone"));
	}

	@Test
	void sortsByRating() throws Exception {
		search("sort=rating").andExpect(jsonPath("$.items[0].title").value("Lighthouse Press Novel"));
	}

	@Test
	void pagesResults() throws Exception {
		search("size=3&page=0").andExpect(jsonPath("$.items", hasSize(3)))
			.andExpect(jsonPath("$.totalItems").value(8))
			.andExpect(jsonPath("$.totalPages").value(3));
		search("size=3&page=2").andExpect(jsonPath("$.items", hasSize(2)));
		search("size=3&page=9").andExpect(jsonPath("$.items", empty())).andExpect(jsonPath("$.totalItems").value(8));
	}

	@Test
	void pagesDoNotOverlapOrSkip() throws Exception {
		java.util.List<Integer> all = ids(search("size=50&sort=price_asc"));
		java.util.List<Integer> paged = new java.util.ArrayList<>();
		paged.addAll(ids(search("size=3&page=0&sort=price_asc")));
		paged.addAll(ids(search("size=3&page=1&sort=price_asc")));
		paged.addAll(ids(search("size=3&page=2&sort=price_asc")));

		org.assertj.core.api.Assertions.assertThat(all).hasSize(8).doesNotHaveDuplicates();
		org.assertj.core.api.Assertions.assertThat(paged).containsExactlyElementsOf(all);
	}

	private static java.util.List<Integer> ids(ResultActions result) throws Exception {
		return com.jayway.jsonpath.JsonPath.read(result.andReturn().getResponse().getContentAsString(),
				"$.items[*].id");
	}

	// ---- language ----

	@Test
	void hindiListingFallsBackToEnglishWhenNoTranslation() throws Exception {
		search("lang=hi&category=fashion&sort=price_asc").andExpect(jsonPath("$.items[*].title")
			.value(contains("अर्बनवेव क्लासिक टी-शर्ट", "कीराया इको कुर्ता", "Urbanwave Premium Jeans")));
	}

	// ---- validation ----

	@Test
	void rejectsBadParameters() throws Exception {
		for (String bad : new String[] { "size=0", "size=51", "page=-1", "sort=bogus", "lang=fr", "minRating=6",
				"minPricePaise=-1", "category=Bad%20Slug", "page=abc" }) {
			search(bad).andExpect(status().isBadRequest());
		}
	}

	@Test
	void validationErrorsNameTheField() throws Exception {
		search("size=99").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.fieldErrors[0].field").value("size"));
	}

	@Test
	void valuesOfTheWrongTypeGetPlainMessagesAndNeverMentionJava() throws Exception {
		String[][] cases = { { "page", "abc", "must be a whole number" }, { "size", "5.5", "must be a whole number" },
				{ "minPricePaise", "cheap", "must be a whole number" }, { "minRating", "abc", "must be a number" },
				{ "inStock", "maybe", "must be true or false" }, { "brand", "x", "has an invalid value" } };
		for (String[] c : cases) {
			String body = search(c[0] + "=" + c[1]).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.fieldErrors[0].field").value(c[0]))
				.andExpect(jsonPath("$.fieldErrors[0].message").value(c[2]))
				.andReturn()
				.getResponse()
				.getContentAsString();
			org.assertj.core.api.Assertions.assertThat(body).as(c[0]).doesNotContain("java.").doesNotContain("Failed to convert").doesNotContain(c[1]);
		}
	}

	@Test
	void overlongKeywordIsRejected() throws Exception {
		search("q=" + "a".repeat(101)).andExpect(status().isBadRequest());
	}
}
