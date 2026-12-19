package com.storefront.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;
import com.storefront.catalogue.importer.CatalogueImporter;
import com.storefront.testsupport.CatalogueFixture;
import com.storefront.testsupport.IntegrationTest;

/** Search against the real 504-product seed: sensible results, and NFR-1 (search p95 under 1 second). */
@IntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SeedSearchIT {

	@Autowired
	MockMvc mvc;
	@Autowired
	JdbcClient jdbc;
	@Autowired
	CatalogueImporter importer;

	@BeforeAll
	void loadSeed() {
		CatalogueFixture.resetCatalogue(jdbc);
		importer.importFrom("classpath:seed/");
	}

	private String body(String... params) throws Exception {
		var request = get("/api/v1/products");
		for (int i = 0; i < params.length; i += 2) {
			request = request.param(params[i], params[i + 1]);
		}
		return mvc.perform(request).andReturn().getResponse().getContentAsString();
	}

	private int total(String... params) throws Exception {
		return JsonPath.read(body(params), "$.totalItems");
	}

	@Test
	void everyProductIsListedAndCategoryCountsAddUp() throws Exception {
		String all = body("size", "1");
		assertThat((int) JsonPath.read(all, "$.totalItems")).isEqualTo(504);
		List<Integer> counts = JsonPath.read(all, "$.facets.categories[*].count");
		assertThat(counts).hasSize(7);
		assertThat(counts.stream().mapToInt(Integer::intValue).sum()).isEqualTo(504);
	}

	@Test
	void typicalShopperSearchesFindThings() throws Exception {
		assertThat(total("q", "shirt")).isPositive();
		assertThat(total("q", "smartphone")).isPositive();
		// two-word search built from a product that really exists in the generated seed
		String title = jdbc.sql("SELECT title FROM product WHERE external_ref = 'P0001'").query(String.class).single();
		String[] words = title.split(" ");
		assertThat(total("q", words[words.length - 2] + " " + words[words.length - 1])).isPositive();
		assertThat(total("q", title)).isPositive();
		assertThat(total("q", "basmati")).isPositive();
		assertThat(total("q", "kurta", "minRating", "3")).isPositive();
		// Hindi keywords and English keywords both work
		assertThat(total("q", "कुर्ता")).isPositive();
		assertThat(total("q", "स्मार्टफोन")).isPositive();
		assertThat(total("q", "घी")).isPositive();
	}

	@Test
	void hindiInterfaceShowsHindiTitles() throws Exception {
		String hi = body("q", "कुर्ता", "lang", "hi");
		List<String> titles = JsonPath.read(hi, "$.items[*].title");
		assertThat(titles).isNotEmpty().allMatch(t -> t.contains("कुर्ता"));
	}

	@Test
	void filtersNarrowTheSeedCatalogue() throws Exception {
		int all = total();
		int fashion = total("category", "fashion");
		int fashionCheap = total("category", "fashion", "maxPricePaise", "100000");
		int fashionCheapWellRated = total("category", "fashion", "maxPricePaise", "100000", "minRating", "4");

		assertThat(fashion).isEqualTo(72).isLessThan(all);
		assertThat(fashionCheap).isPositive().isLessThanOrEqualTo(fashion);
		assertThat(fashionCheapWellRated).isPositive().isLessThanOrEqualTo(fashionCheap);
	}

	@Test
	void searchStaysUnderOneSecondAtP95() throws Exception {
		String[][] queries = { {}, { "q", "shirt" }, { "q", "premium" }, { "q", "kurta", "category", "fashion" },
				{ "q", "कुर्ता", "lang", "hi" }, { "category", "electronics", "minRating", "4" },
				{ "sort", "price_asc" }, { "sort", "rating", "size", "50" }, { "q", "pro smart" },
				{ "minPricePaise", "50000", "maxPricePaise", "500000", "inStock", "true" } };

		for (String[] warm : queries) {
			body(warm); // warm up the connection pool and query plans
		}
		List<Long> millis = new ArrayList<>();
		for (int round = 0; round < 10; round++) {
			for (String[] q : queries) {
				long start = System.nanoTime();
				body(q);
				millis.add((System.nanoTime() - start) / 1_000_000);
			}
		}
		Collections.sort(millis);
		long p95 = millis.get((int) Math.ceil(millis.size() * 0.95) - 1);
		System.out.println("Seed search latency over " + millis.size() + " requests: median="
				+ millis.get(millis.size() / 2) + " ms, p95=" + p95 + " ms, max=" + millis.get(millis.size() - 1) + " ms");

		assertThat(p95).as("search p95 in ms (NFR-1 target: under 1000)").isLessThan(1000);
	}
}
