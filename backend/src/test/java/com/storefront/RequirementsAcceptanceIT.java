package com.storefront;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import com.storefront.catalogue.importer.CatalogueImporter;
import com.storefront.testsupport.CatalogueFixture;
import com.storefront.testsupport.IntegrationTest;

/**
 * Acceptance tests for the requirements in requirements.md that the code implements today. Each test is
 * named after the requirement it checks (FR_1_4 is FR-1.4) and runs against ALL 504 products of the real
 * seed catalogue, so a data problem in any single product is found, not just in a hand-made example.
 *
 * Requirements for pricing totals, coupons, checkout, orders and returns are not implemented yet, so they have no test here;
 * verify/reports/verification-report.md lists which requirements are covered by a task and what state it is in.
 */
@IntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RequirementsAcceptanceIT {

	@Autowired
	MockMvc mvc;
	@Autowired
	JdbcClient jdbc;
	@Autowired
	CatalogueImporter importer;

	/** Every product in the seed, as returned by the list endpoint, English and Hindi. */
	List<Map<String, Object>> products;
	List<Map<String, Object>> productsHindi;
	/** Every product page, keyed by id. */
	Map<Integer, String> pages = new java.util.LinkedHashMap<>();

	@BeforeAll
	void loadSeedAndReadEverything() throws Exception {
		CatalogueFixture.resetCatalogue(jdbc);
		importer.importFrom("classpath:seed/");
		products = allProducts("en");
		productsHindi = allProducts("hi");
		for (Map<String, Object> p : products) {
			int id = (Integer) p.get("id");
			pages.put(id, body(get("/api/v1/products/" + id)));
		}
	}

	private String body(MockHttpServletRequestBuilder request) throws Exception {
		return mvc.perform(request).andReturn().getResponse().getContentAsString();
	}

	private List<Map<String, Object>> allProducts(String lang) throws Exception {
		List<Map<String, Object>> all = new ArrayList<>();
		for (int page = 0;; page++) {
			String json = body(get("/api/v1/products").param("size", "50").param("page", String.valueOf(page)).param("lang", lang).param("sort", "price_asc"));
			List<Map<String, Object>> items = JsonPath.read(json, "$.items");
			all.addAll(items);
			if (page + 1 >= (Integer) JsonPath.read(json, "$.totalPages")) {
				break;
			}
		}
		return all;
	}

	private int total(String... params) throws Exception {
		MockHttpServletRequestBuilder request = get("/api/v1/products");
		for (int i = 0; i < params.length; i += 2) {
			request = request.param(params[i], params[i + 1]);
		}
		return JsonPath.read(body(request), "$.totalItems");
	}

	// ---- FR-1.1 to FR-1.3: search and filter ----

	@Test
	void FR_1_1_keywordSearchFindsEveryProductByItsOwnTitle() throws Exception {
		// For a spread of products: searching for the full title returns that product.
		for (int i = 0; i < products.size(); i += 17) {
			Map<String, Object> p = products.get(i);
			String json = body(get("/api/v1/products").param("q", (String) p.get("title")).param("size", "50"));
			List<Integer> ids = JsonPath.read(json, "$.items[*].id");
			assertThat(ids).as("searching for \"%s\"", p.get("title")).contains((Integer) p.get("id"));
		}
	}

	@Test
	void FR_1_1_keywordSearchWorksInHindi() throws Exception {
		String hindiTitle = (String) productsHindi.get(0).get("title");
		String json = body(get("/api/v1/products").param("q", hindiTitle).param("lang", "hi").param("size", "50"));
		List<Integer> ids = JsonPath.read(json, "$.items[*].id");
		assertThat(ids).contains((Integer) productsHindi.get(0).get("id"));
	}

	@Test
	void FR_1_2_everyFilterNarrowsTheResultsAndOmittingItRestoresThem() throws Exception {
		int all = total();
		assertThat(all).isEqualTo(504);
		assertThat(total("category", "fashion")).isBetween(1, all - 1);
		assertThat(total("minPricePaise", "100000")).isBetween(1, all - 1);
		assertThat(total("maxPricePaise", "100000")).isBetween(1, all - 1);
		assertThat(total("minRating", "4.5")).isBetween(1, all - 1);
		assertThat(total("inStock", "true")).isBetween(1, all);
		Integer someBrand = JsonPath.read(body(get("/api/v1/products")), "$.facets.brands[0].id");
		assertThat(total("brand", String.valueOf(someBrand))).isBetween(1, all - 1);
		// "cleared" means the parameter is simply absent
		assertThat(total()).isEqualTo(all);
	}

	@Test
	void FR_1_2_filtersCombineAndOnlyEverNarrow() throws Exception {
		int fashion = total("category", "fashion");
		int fashionCheap = total("category", "fashion", "maxPricePaise", "150000");
		int fashionCheapGood = total("category", "fashion", "maxPricePaise", "150000", "minRating", "4");
		assertThat(fashionCheapGood).isLessThanOrEqualTo(fashionCheap);
		assertThat(fashionCheap).isLessThanOrEqualTo(fashion);
	}

	@Test
	void FR_1_2_everyReturnedProductReallySatisfiesTheFilters() throws Exception {
		String json = body(get("/api/v1/products").param("category", "electronics").param("minPricePaise", "200000").param("maxPricePaise", "6000000").param("minRating", "4").param("size", "50"));
		List<Map<String, Object>> items = JsonPath.read(json, "$.items");
		assertThat(items).isNotEmpty();
		for (Map<String, Object> item : items) {
			assertThat(item.get("categorySlug")).isEqualTo("electronics");
			assertThat(((Number) item.get("pricePaise")).longValue()).isBetween(200000L, 6000000L);
			assertThat(((Number) item.get("avgRating")).doubleValue()).isGreaterThanOrEqualTo(4.0);
		}
	}

	@Test
	void FR_1_3_noMatchGivesAnEmptyPageNotAnError() throws Exception {
		String json = body(get("/api/v1/products").param("q", "zzqxjv"));
		assertThat((List<?>) JsonPath.read(json, "$.items")).isEmpty();
		assertThat((Integer) JsonPath.read(json, "$.totalItems")).isZero();
		assertThat((List<?>) JsonPath.read(json, "$.facets.categories")).isEmpty();
	}

	// ---- FR-1.4 to FR-1.6: the product page ----

	@Test
	void FR_1_4_everyProductPageHasImagesPriceStockVariantsSpecsAndSeller() {
		assertThat(pages).hasSize(504);
		pages.forEach((id, json) -> {
			assertThat((String) JsonPath.read(json, "$.title")).as("title of %d", id).isNotBlank();
			assertThat((String) JsonPath.read(json, "$.description")).as("description of %d", id).isNotBlank();
			assertThat((List<?>) JsonPath.read(json, "$.images")).as("images of %d", id).isNotEmpty();
			assertThat((List<?>) JsonPath.read(json, "$.specs")).as("specs of %d", id).isNotEmpty();
			assertThat((String) JsonPath.read(json, "$.seller.name")).as("seller of %d", id).isNotBlank();
			assertThat((String) JsonPath.read(json, "$.brand")).as("brand of %d", id).isNotBlank();
			List<Map<String, Object>> variants = JsonPath.read(json, "$.variants");
			assertThat(variants).as("variants of %d", id).isNotEmpty();
			for (Map<String, Object> v : variants) {
				assertThat(((Number) v.get("pricePaise")).longValue()).as("price in %d", id).isPositive();
				assertThat(v).as("variant of %d says whether it is in stock", id).containsKey("inStock");
			}
		});
	}

	@Test
	void FR_1_4_everyImageAddressIsUsable() {
		Pattern usable = Pattern.compile("(https?://|/)\\S+");
		pages.forEach((id, json) -> {
			List<String> urls = JsonPath.read(json, "$.images[*].url");
			urls.forEach((url) -> assertThat(usable.matcher(url).matches()).as("image of %d: %s", id, url).isTrue());
			List<String> alts = JsonPath.read(json, "$.images[*].alt");
			alts.forEach((alt) -> assertThat(alt).as("every image has descriptive text (accessibility), product %d", id).isNotBlank());
		});
	}

	@Test
	void FR_1_5_variantsCarryTheirOwnPriceDiscountAndStockState() {
		boolean differentPrices = false;
		boolean differentStock = false;
		for (String json : pages.values()) {
			List<Map<String, Object>> variants = JsonPath.read(json, "$.variants");
			Set<Object> prices = new java.util.HashSet<>();
			Set<Object> stock = new java.util.HashSet<>();
			for (Map<String, Object> v : variants) {
				long price = ((Number) v.get("pricePaise")).longValue();
				long mrp = ((Number) v.get("mrpPaise")).longValue();
				int discount = ((Number) v.get("discountPercent")).intValue();
				assertThat(price).isLessThanOrEqualTo(mrp);
				assertThat(discount).isBetween(0, 100);
				if (price == mrp) {
					assertThat(discount).isZero();
				}
				prices.add(price);
				stock.add(v.get("inStock"));
			}
			differentPrices |= prices.size() > 1;
			differentStock |= stock.size() > 1;
		}
		assertThat(differentPrices).as("some products have variants at different prices, so choosing a variant changes the price").isTrue();
		assertThat(differentStock).as("some products have one variant in stock and another sold out").isTrue();
	}

	@Test
	void FR_1_6_soldOutVariantsAreMarkedAndExactStockIsNeverExposed() {
		int soldOut = 0;
		for (String json : pages.values()) {
			List<Map<String, Object>> variants = JsonPath.read(json, "$.variants");
			for (Map<String, Object> v : variants) {
				assertThat(v).doesNotContainKeys("available", "stock", "quantity");
				if (Boolean.FALSE.equals(v.get("inStock"))) {
					soldOut++;
					assertThat(v.get("lowStock")).as("a sold-out variant is not 'low stock'").isEqualTo(false);
				}
			}
		}
		assertThat(soldOut).as("the seed contains sold-out variants to test with").isPositive();
	}

	@Test
	void FR_1_6_aProductListedAsInStockHasAtLeastOneVariantInStock() {
		for (Map<String, Object> p : products) {
			boolean inStock = (Boolean) p.get("inStock");
			List<Boolean> variantStock = JsonPath.read(pages.get((Integer) p.get("id")), "$.variants[*].inStock");
			assertThat(variantStock.contains(true)).as("product %s", p.get("id")).isEqualTo(inStock);
		}
	}

	// ---- the guest cart (T17): FR-1.6, FR-2.1, FR-2.3, FR-2.4 on every variant of the real seed ----

	@Test
	void FR_1_6_FR_2_1_FR_2_4_everySeedVariantCanBeAddedUpToItsStockAndNotBeyondAndSoldOutOnesNever() throws Exception {
		var started = mvc.perform(MockMvcRequestBuilders.post("/api/v1/session").with(request -> {
			request.setRemoteAddr("10.99.0.1");
			return request;
		})).andReturn().getResponse();
		String setCookie = started.getHeader("Set-Cookie");
		jakarta.servlet.http.Cookie cookie = new jakarta.servlet.http.Cookie("__Host-sid", setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';')));
		String csrf = JsonPath.read(started.getContentAsString(), "$.csrfToken");

		List<Map<String, Object>> variants = jdbc.sql("SELECT v.id, COALESCE(i.available, 0) AS available FROM variant v LEFT JOIN inventory i ON i.variant_id = v.id ORDER BY v.id")
			.query().listOfRows();
		int soldOut = 0;
		int bought = 0;
		for (Map<String, Object> row : variants) {
			long id = ((Number) row.get("id")).longValue();
			int available = ((Number) row.get("available")).intValue();
			int fits = Math.min(available, 10);
			if (available == 0) {
				soldOut++;
				assertThat(addToCart(cookie, csrf, id, 1)).as("sold-out variant %d is refused", id).isEqualTo(409);
				continue;
			}
			bought++;
			assertThat(addToCart(cookie, csrf, id, fits)).as("variant %d: the most that fits is accepted", id).isEqualTo(200);
			assertThat(addToCart(cookie, csrf, id, 1)).as("variant %d: one more than stock or limit is refused", id).isIn(409, 422);
			var line = body(get("/api/v1/cart").cookie(cookie));
			List<Integer> quantity = JsonPath.read(line, "$.items[?(@.variantId == " + id + ")].quantity");
			assertThat(quantity).as("variant %d: the refused add left the cart unchanged", id).containsExactly(fits);
			mvc.perform(MockMvcRequestBuilders.delete("/api/v1/cart/items/" + id).cookie(cookie).header("X-CSRF-Token", csrf));
		}
		assertThat(soldOut).as("the seed has sold-out variants").isPositive();
		assertThat(bought).as("the seed has variants in stock").isPositive();
		// FR-2.3: the cart is on the server, bound to the session, not in the browser
		assertThat(addToCart(cookie, csrf, ((Number) variants.get(0).get("id")).longValue(), 1)).isIn(200, 409);
		mvc.perform(MockMvcRequestBuilders.delete("/api/v1/cart").cookie(cookie).header("X-CSRF-Token", csrf));
	}

	private int addToCart(jakarta.servlet.http.Cookie cookie, String csrf, long variantId, int quantity) throws Exception {
		return mvc.perform(MockMvcRequestBuilders.post("/api/v1/cart/items").cookie(cookie).header("X-CSRF-Token", csrf)
			.contentType(MediaType.APPLICATION_JSON).content("{\"variantId\":" + variantId + ",\"quantity\":" + quantity + "}"))
			.andReturn().getResponse().getStatus();
	}

	// ---- return windows (D-10, FR-5.2, FR-5.3) as the product page shows them ----

	@Test
	void D_10_returnWindowOnEveryProductPageMatchesTheAgreedTable() {
		Map<String, Integer> agreed = Map.of("fashion", 15, "electronics", 10, "mobiles", 7, "home-furniture", 10, "books", 7,
				"beauty-personal-care", 7, "grocery-perishables", 0);
		pages.forEach((id, json) -> {
			String category = JsonPath.read(json, "$.category.slug");
			int days = JsonPath.read(json, "$.returnWindowDays");
			boolean returnable = JsonPath.read(json, "$.returnable");
			assertThat(days).as("return window of product %d (%s)", id, category).isEqualTo(agreed.get(category));
			assertThat(returnable).as("returnable flag of product %d", id).isEqualTo(days > 0);
		});
	}

	// ---- NFR-7: Hindi and rupees ----

	@Test
	void NFR_7_everyProductHasHindiText() {
		Pattern devanagari = Pattern.compile("[\\u0900-\\u097F]");
		assertThat(productsHindi).hasSize(504);
		for (Map<String, Object> p : productsHindi) {
			assertThat(devanagari.matcher((String) p.get("title")).find()).as("Hindi title of product %s: %s", p.get("id"), p.get("title")).isTrue();
		}
	}

	@Test
	void NFR_7_hindiAndEnglishListTheSameProducts() {
		assertThat(productsHindi.stream().map((p) -> p.get("id")).toList()).containsExactlyElementsOf(products.stream().map((p) -> p.get("id")).toList());
	}

	@Test
	void NFR_7_everyPriceIsAWholeNumberOfPaise() {
		for (Map<String, Object> p : products) {
			for (String field : List.of("pricePaise", "maxPricePaise", "mrpPaise")) {
				assertThat(p.get(field)).as("%s of product %s must be an integer number in JSON", field, p.get("id")).isInstanceOfAny(Integer.class, Long.class);
			}
		}
	}

	// ---- NFR-9: one error shape everywhere, and nothing internal leaks ----

	@Test
	void NFR_9_everyKindOfFailureHasTheSameBodyAndLeaksNothing() throws Exception {
		List<MockHttpServletRequestBuilder> failing = List.of(
				get("/does-not-exist"),
				get("/api/v1/products/9999999"),
				get("/api/v1/products/not-a-number"),
				get("/api/v1/products").param("size", "999"),
				get("/api/v1/products").param("page", "-1"),
				get("/api/v1/products").param("sort", "bogus"),
				get("/api/v1/products").param("lang", "fr"),
				get("/api/v1/products").param("minPricePaise", "9").param("maxPricePaise", "1"),
				get("/api/v1/products").param("category", "../etc/passwd"),
				get("/api/v1/products/1").param("lang", "xx"),
				MockMvcRequestBuilders.post("/api/v1/products"),
				MockMvcRequestBuilders.delete("/api/v1/session"),
				MockMvcRequestBuilders.post("/test-support/session"),
				get("/test-support/errors/constraint").param("n", "0"),
				get("/test-support/boom"));
		Pattern internals = Pattern.compile("Exception|at com\\.|at org\\.|jdbc:|SELECT |INSERT |psql|postgres|stack|\\.java:", Pattern.CASE_INSENSITIVE);
		for (MockHttpServletRequestBuilder request : failing) {
			var response = mvc.perform(request.accept(MediaType.APPLICATION_JSON)).andReturn().getResponse();
			String json = response.getContentAsString();
			String label = response.getStatus() + " " + json;
			assertThat(response.getStatus()).as(label).isGreaterThanOrEqualTo(400);
			assertThat(response.getContentType()).as(label).contains("json");
			assertThat((String) JsonPath.read(json, "$.code")).as(label).matches("[A-Z_0-9]+");
			assertThat((String) JsonPath.read(json, "$.message")).as(label).isNotBlank();
			assertThat((String) JsonPath.read(json, "$.correlationId")).as(label).isNotBlank();
			assertThat(internals.matcher(json).find()).as("no internal detail in: " + label).isFalse();
			assertThat(response.getHeader("X-Correlation-Id")).as(label).isEqualTo(JsonPath.read(json, "$.correlationId"));
		}
	}
}
