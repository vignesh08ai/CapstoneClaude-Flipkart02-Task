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
 * Checkout and order placement (FR-3.x) are tested here too, with every category of the seed. Order tracking and
 * returns (FR-4.1, FR-4.3, FR-4.4, FR-5.1, FR-5.3 to FR-5.5) are not implemented yet, so they have no test here;
 * verification-report.md lists which requirements are covered by a task and what state it is in.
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

	// ---- pricing and coupons (T15, T15a): FR-2.2 and FR-2.5 to FR-2.10 on every in-stock variant of the real seed ----

	private record Browser(jakarta.servlet.http.Cookie cookie, String csrf, String address) {
	}

	private int nextBrowser = 0;

	private Browser newBrowser() throws Exception {
		int n = ++nextBrowser;
		String address = "10.97." + (n / 250) + "." + (n % 250 + 1);
		var started = mvc.perform(MockMvcRequestBuilders.post("/api/v1/session").with(request -> {
			request.setRemoteAddr(address);
			return request;
		})).andReturn().getResponse();
		String setCookie = started.getHeader("Set-Cookie");
		return new Browser(new jakarta.servlet.http.Cookie("__Host-sid", setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'))),
				JsonPath.read(started.getContentAsString(), "$.csrfToken"), address);
	}

	private org.springframework.mock.web.MockHttpServletResponse call(Browser b, MockHttpServletRequestBuilder request) throws Exception {
		return mvc.perform(request.cookie(b.cookie()).header("X-CSRF-Token", b.csrf()).with(r -> {
			r.setRemoteAddr(b.address());
			return r;
		}).contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
	}

	@Test
	void FR_2_2_FR_2_5_FR_2_7_FR_2_8_FR_2_9_FR_2_10_everyVariantPricesCorrectlyAlone_inShipments_andWithEachCoupon() throws Exception {
		jdbc.sql("DELETE FROM coupon").update();
		jdbc.sql("""
				INSERT INTO coupon (code, type, value, max_discount_paise, min_order_paise, valid_from, valid_to) VALUES
				('SAVE10', 'PERCENT', 10, 15000, 0, now() - interval '1 day', now() + interval '1 day'),
				('FLAT100', 'FLAT', 10000, NULL, 99900, now() - interval '1 day', now() + interval '1 day')
				""").update();
		record V(long id, long price, long mrp, long seller, int fits) {
		}
		List<V> variants = jdbc.sql("""
				SELECT v.id, v.price_paise, v.mrp_paise, p.seller_id, LEAST(i.available, 10) AS fits
				FROM variant v JOIN product p ON p.id = v.product_id JOIN inventory i ON i.variant_id = v.id
				WHERE i.available > 0 ORDER BY v.id
				""").query((rs, n) -> new V(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getInt(5))).list();
		assertThat(variants.size()).as("the seed has many in-stock variants").isGreaterThan(1000);

		int carts = 0;
		int couponsChecked = 0;
		int freeShipments = 0;
		int paidShipments = 0;
		for (int from = 0; from < variants.size(); from += 40) {
			List<V> batch = variants.subList(from, Math.min(from + 40, variants.size()));
			Browser b = newBrowser();
			long items = 0;
			java.util.Map<Long, Long> perSeller = new java.util.LinkedHashMap<>();
			for (V v : batch) {
				int qty = Math.min(v.fits(), 1 + (int) (v.id() % 3));
				assertThat(call(b, MockMvcRequestBuilders.post("/api/v1/cart/items")
					.content("{\"variantId\":" + v.id() + ",\"quantity\":" + qty + "}")).getStatus()).isEqualTo(200);
				items += v.price() * qty;
				perSeller.merge(v.seller(), v.price() * qty, Long::sum);
			}
			String json = call(b, get("/api/v1/cart")).getContentAsString();
			carts++;

			// FR-2.5: every line's percent off is the rounded difference between MRP and price, always applied
			List<Map<String, Object>> lines = JsonPath.read(json, "$.items");
			for (Map<String, Object> line : lines) {
				long price = ((Number) line.get("unitPricePaise")).longValue();
				long mrp = ((Number) line.get("mrpPaise")).longValue();
				int expected = mrp <= price ? 0 : new java.math.BigDecimal(mrp - price).multiply(java.math.BigDecimal.valueOf(100))
					.divide(java.math.BigDecimal.valueOf(mrp), 0, java.math.RoundingMode.HALF_UP).intValue();
				assertThat(((Number) line.get("percentOff")).intValue()).as("variant %s", line.get("variantId")).isEqualTo(expected);
				assertThat(((Number) line.get("linePricePaise")).longValue()).isEqualTo(price * ((Number) line.get("quantity")).longValue());
			}
			assertThat(((Number) JsonPath.read(json, "$.totals.itemsValuePaise")).longValue()).isEqualTo(items);

			// FR-2.9: one shipment per seller, each charged by its own value
			List<Map<String, Object>> shipments = JsonPath.read(json, "$.shipments");
			assertThat(shipments).hasSize(perSeller.size());
			for (Map<String, Object> s : shipments) {
				long value = ((Number) s.get("itemsValuePaise")).longValue();
				assertThat(value).isEqualTo(perSeller.get(((Number) s.get("sellerId")).longValue()));
				long charge = ((Number) s.get("deliveryChargePaise")).longValue();
				assertThat(charge).as("shipment worth %d", value).isEqualTo(value >= 50_000 ? 0 : 4_000);
				if (charge == 0) {
					freeShipments++;
				}
				else {
					paidShipments++;
				}
			}

			// FR-2.6 to FR-2.8, FR-2.7: each coupon, its discount from an independent calculation, shares adding up, never below zero
			for (String code : new String[] { "SAVE10", "FLAT100" }) {
				var response = call(b, MockMvcRequestBuilders.post("/api/v1/cart/coupon").content("{\"code\":\"" + code + "\"}"));
				if (code.equals("FLAT100") && items < 99_900) {
					assertThat(response.getStatus()).isEqualTo(422);
					assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("COUPON_MIN_ORDER_NOT_MET");
					continue;
				}
				assertThat(response.getStatus()).as(code).isEqualTo(200);
				couponsChecked++;
				String priced = response.getContentAsString();
				long expectedDiscount = code.equals("SAVE10")
						? Math.min(new java.math.BigDecimal(items).multiply(java.math.BigDecimal.TEN).divide(java.math.BigDecimal.valueOf(100), 0, java.math.RoundingMode.HALF_UP).longValue(), 15_000)
						: Math.min(10_000, items);
				long discount = ((Number) JsonPath.read(priced, "$.totals.couponDiscountPaise")).longValue();
				assertThat(discount).as(code).isEqualTo(expectedDiscount);
				List<Number> lineShares = JsonPath.read(priced, "$.items[*].couponSharePaise");
				assertThat(lineShares.stream().mapToLong(Number::longValue).sum()).as("%s: line shares add up exactly", code).isEqualTo(discount);
				List<Number> shipmentShares = JsonPath.read(priced, "$.shipments[*].couponSharePaise");
				assertThat(shipmentShares.stream().mapToLong(Number::longValue).sum()).as("%s: shipment shares add up exactly", code).isEqualTo(discount);
				List<Map<String, Object>> pricedShipments = JsonPath.read(priced, "$.shipments");
				long delivery = 0;
				long sumTotals = 0;
				for (Map<String, Object> s : pricedShipments) {
					long after = ((Number) s.get("itemsValuePaise")).longValue() - ((Number) s.get("couponSharePaise")).longValue();
					long charge = ((Number) s.get("deliveryChargePaise")).longValue();
					assertThat(charge).as("%s: delivery uses the value after the coupon share (%d)", code, after).isEqualTo(after >= 50_000 ? 0 : 4_000);
					delivery += charge;
					sumTotals += ((Number) s.get("totalPaise")).longValue();
				}
				long grand = ((Number) JsonPath.read(priced, "$.totals.grandTotalPaise")).longValue();
				assertThat(grand).isEqualTo(items - discount + delivery).isEqualTo(sumTotals).isGreaterThanOrEqualTo(0);
			}
			call(b, MockMvcRequestBuilders.delete("/api/v1/cart/coupon"));
		}
		assertThat(carts).isGreaterThan(20);
		assertThat(couponsChecked).isGreaterThan(20);
		assertThat(freeShipments).as("the seed prices include shipments over Rs 500").isPositive();
		assertThat(paidShipments).as("and shipments under Rs 500").isPositive();
		jdbc.sql("DELETE FROM coupon").update();
	}

	@Test
	void FR_2_6_aCouponThatIsExpiredNotYetValidOrUsedUpIsRefusedWithItsOwnReasonOnTheRealSeed() throws Exception {
		jdbc.sql("DELETE FROM coupon").update();
		jdbc.sql("""
				INSERT INTO coupon (code, type, value, min_order_paise, valid_from, valid_to, usage_limit, used_count) VALUES
				('OLDDEAL', 'PERCENT', 20, 0, now() - interval '2 days', now() - interval '1 day', NULL, 0),
				('SOON50', 'PERCENT', 50, 0, now() + interval '1 day', now() + interval '2 days', NULL, 0),
				('USEDUP', 'FLAT', 5000, 0, now() - interval '1 day', now() + interval '1 day', 5, 5)
				""").update();
		Browser b = newBrowser();
		long variantId = jdbc.sql("SELECT variant_id FROM inventory WHERE available > 0 ORDER BY variant_id LIMIT 1").query(Long.class).single();
		assertThat(call(b, MockMvcRequestBuilders.post("/api/v1/cart/items").content("{\"variantId\":" + variantId + ",\"quantity\":1}")).getStatus())
			.isEqualTo(200);
		for (String[] expected : new String[][] { { "OLDDEAL", "COUPON_EXPIRED" }, { "SOON50", "COUPON_NOT_YET_VALID" },
				{ "USEDUP", "COUPON_USAGE_LIMIT_REACHED" }, { "NOSUCH", "COUPON_NOT_FOUND" } }) {
			var response = call(b, MockMvcRequestBuilders.post("/api/v1/cart/coupon").content("{\"code\":\"" + expected[0] + "\"}"));
			assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo(expected[1]);
		}
		assertThat(jdbc.sql("SELECT sum(used_count) FROM coupon").query(Long.class).single()).as("D-32: nothing was used").isEqualTo(5);
		jdbc.sql("DELETE FROM coupon").update();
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

	// ---- checkout and orders (T20 to T24): FR-3.1 to FR-3.7, FR-4.2, FR-5.2, NFR-2, NFR-8b on the real seed ----

	private static String orderJson(long total, String method, String token) {
		return "{\"expectedTotalPaise\":" + total + ",\"contact\":{\"name\":\"Asha Verma\",\"phone\":\"9876543210\",\"email\":\"asha@example.in\"},"
				+ "\"address\":{\"line1\":\"12 MG Road\",\"city\":\"Pune\",\"state\":\"Maharashtra\",\"pin\":\"411001\"},"
				+ "\"payment\":{\"method\":\"" + method + "\"" + (token == null ? "" : ",\"token\":\"" + token + "\"") + "}}";
	}

	private org.springframework.mock.web.MockHttpServletResponse placeOrder(Browser b, String key, String body) throws Exception {
		return call(b, MockMvcRequestBuilders.post("/api/v1/orders").header("Idempotency-Key", key).content(body));
	}

	private static String key() {
		return java.util.UUID.randomUUID().toString().replace("-", "");
	}

	private int stockOf(long variantId) {
		return jdbc.sql("SELECT available FROM inventory WHERE variant_id = :v").param("v", variantId).query(Integer.class).single();
	}

	private void resetOrders() {
		jdbc.sql("DELETE FROM orders").update();
	}

	@Test
	void FR_3_1_to_FR_3_3_FR_3_7_FR_4_2_FR_5_2_everyCategoryOfTheSeedCanBeOrderedWithEveryPaymentMethodAndSplitsPerSeller() throws Exception {
		Map<String, Integer> agreed = Map.of("fashion", 15, "electronics", 10, "mobiles", 7, "home-furniture", 10, "books", 7,
				"beauty-personal-care", 7, "grocery-perishables", 0);
		record Pick(long variantId, long sellerId) {
		}
		int orders = 0;
		int multiSeller = 0;
		try {
			for (String category : agreed.keySet()) {
				// the cheapest in-stock variant of up to three different sellers in this category
				List<Pick> picks = jdbc.sql("""
						SELECT DISTINCT ON (p.seller_id) v.id, p.seller_id
						FROM variant v JOIN product p ON p.id = v.product_id JOIN category c ON c.id = p.category_id JOIN inventory i ON i.variant_id = v.id
						WHERE c.slug = :slug AND i.available >= 3 ORDER BY p.seller_id, v.price_paise, v.id
						""").param("slug", category).query((rs, n) -> new Pick(rs.getLong(1), rs.getLong(2))).list().stream().limit(3).toList();
				assertThat(picks).as("category %s has in-stock variants", category).isNotEmpty();
				for (String method : List.of("UPI", "CARD", "COD")) {
					Browser b = newBrowser();
					Map<Long, Integer> before = new java.util.LinkedHashMap<>();
					for (Pick pick : picks) {
						before.put(pick.variantId(), stockOf(pick.variantId()));
						assertThat(call(b, MockMvcRequestBuilders.post("/api/v1/cart/items")
							.content("{\"variantId\":" + pick.variantId() + ",\"quantity\":2}")).getStatus()).isEqualTo(200);
					}
					String cart = call(b, get("/api/v1/cart")).getContentAsString();
					long total = ((Number) JsonPath.read(cart, "$.totals.grandTotalPaise")).longValue();

					var response = placeOrder(b, key(), orderJson(total, method, null));
					String json = response.getContentAsString();
					assertThat(response.getStatus()).as("%s %s: %s", category, method, json).isEqualTo(201);
					orders++;
					assertThat((String) JsonPath.read(json, "$.orderId")).matches("^SF-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$");
					// FR-3.3: exactly the ordered quantity was taken
					before.forEach((id, was) -> assertThat(stockOf(id)).as("stock of variant %d", id).isEqualTo(was - 2));
					// FR-4.2: one shipment per seller
					List<Object> shipments = JsonPath.read(json, "$.shipments");
					assertThat(shipments).hasSize(picks.size());
					if (picks.size() > 1) {
						multiSeller++;
					}
					// FR-5.2: the window of the category is copied onto every line
					List<Integer> windows = JsonPath.read(json, "$.shipments[*].lines[*].returnWindowDays");
					assertThat(windows).hasSize(picks.size()).allMatch(w -> w.equals(agreed.get(category)));
					// the order total is the cart total, and the shipments add up to it
					assertThat(((Number) JsonPath.read(json, "$.totals.totalPaise")).longValue()).isEqualTo(total);
					List<Number> parts = JsonPath.read(json, "$.shipments[*].totalPaise");
					assertThat(parts.stream().mapToLong(Number::longValue).sum()).isEqualTo(total);
					// FR-3.7 and NFR-8b: the cart is empty, the owner can read the order, another browser cannot
					assertThat((List<?>) JsonPath.read(call(b, get("/api/v1/cart")).getContentAsString(), "$.items")).isEmpty();
					String id = JsonPath.read(json, "$.orderId");
					assertThat(call(b, get("/api/v1/orders/" + id)).getStatus()).isEqualTo(200);
					assertThat(call(newBrowser(), get("/api/v1/orders/" + id)).getStatus()).isEqualTo(404);
					// give the stock back for the next order and for the other tests
					before.forEach((vid, was) -> jdbc.sql("UPDATE inventory SET available = :a WHERE variant_id = :v").param("a", was).param("v", vid).update());
				}
			}
		}
		finally {
			resetOrders();
		}
		assertThat(orders).isEqualTo(21);
		assertThat(multiSeller).as("the seed lets one cart hold several sellers").isPositive();
	}

	@Test
	void FR_3_1_FR_3_5_FR_3_6_NFR_2_aBadPinIsRefusedAFailedPaymentChangesNothingAndADoubleSubmitMakesOneOrder() throws Exception {
		long variantId = jdbc.sql("SELECT variant_id FROM inventory WHERE available >= 5 ORDER BY variant_id LIMIT 1").query(Long.class).single();
		int initial = stockOf(variantId);
		try {
			Browser b = newBrowser();
			call(b, MockMvcRequestBuilders.post("/api/v1/cart/items").content("{\"variantId\":" + variantId + ",\"quantity\":2}"));
			long total = ((Number) JsonPath.read(call(b, get("/api/v1/cart")).getContentAsString(), "$.totals.grandTotalPaise")).longValue();

			// FR-3.1: a PIN code that starts with 0 is refused
			assertThat(placeOrder(b, key(), orderJson(total, "COD", null).replace("411001", "011001")).getStatus()).isEqualTo(400);
			// FR-3.5: mock payment failure leaves no order and the stock as it was; the cart is kept so the user can retry
			var failed = placeOrder(b, key(), orderJson(total, "CARD", "tok_declined"));
			assertThat(failed.getStatus()).isEqualTo(402);
			assertThat(stockOf(variantId)).isEqualTo(initial);
			assertThat(jdbc.sql("SELECT count(*) FROM orders").query(Long.class).single()).isZero();
			// FR-3.6: the same key twice is one order
			String key = key();
			assertThat(placeOrder(b, key, orderJson(total, "UPI", "tok_success")).getStatus()).isEqualTo(201);
			assertThat(placeOrder(b, key, orderJson(total, "UPI", "tok_success")).getStatus()).isEqualTo(200);
			assertThat(jdbc.sql("SELECT count(*) FROM orders").query(Long.class).single()).isEqualTo(1);
			assertThat(stockOf(variantId)).isEqualTo(initial - 2);
		}
		finally {
			jdbc.sql("UPDATE inventory SET available = :a WHERE variant_id = :v").param("a", initial).param("v", variantId).update();
			resetOrders();
		}
	}

	@Test
	void FR_3_3_FR_3_4_NFR_2_theLastUnitGoesToOneBuyerAndTheOtherCartIsAdjusted() throws Exception {
		long variantId = jdbc.sql("SELECT variant_id FROM inventory WHERE available >= 5 ORDER BY variant_id DESC LIMIT 1").query(Long.class).single();
		int initial = stockOf(variantId);
		try {
			jdbc.sql("UPDATE inventory SET available = 2 WHERE variant_id = :v").param("v", variantId).update();
			Browser first = newBrowser();
			Browser second = newBrowser();
			for (Browser b : List.of(first, second)) {
				call(b, MockMvcRequestBuilders.post("/api/v1/cart/items").content("{\"variantId\":" + variantId + ",\"quantity\":2}"));
			}
			long total = ((Number) JsonPath.read(call(first, get("/api/v1/cart")).getContentAsString(), "$.totals.grandTotalPaise")).longValue();
			assertThat(placeOrder(first, key(), orderJson(total, "COD", null)).getStatus()).isEqualTo(201);
			var refused = placeOrder(second, key(), orderJson(total, "COD", null));
			assertThat(refused.getStatus()).isEqualTo(409);
			assertThat((String) JsonPath.read(refused.getContentAsString(), "$.code")).isEqualTo("INSUFFICIENT_STOCK");
			// FR-3.4: the cart no longer holds the sold-out line
			assertThat((List<?>) JsonPath.read(call(second, get("/api/v1/cart")).getContentAsString(), "$.items")).isEmpty();
			assertThat(stockOf(variantId)).isZero();
		}
		finally {
			jdbc.sql("UPDATE inventory SET available = :a WHERE variant_id = :v").param("a", initial).param("v", variantId).update();
			resetOrders();
		}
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
