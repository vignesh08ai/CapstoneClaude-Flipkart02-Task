package com.storefront.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.storefront.catalogue.importer.CatalogueImporter;
import com.storefront.testsupport.CatalogueFixture;
import com.storefront.testsupport.IntegrationTest;

/**
 * Fires hundreds of random, hostile and absurd requests at the catalogue API (NFR-9: clean errors; NFR-8: nothing internal leaks). Whatever is sent, the answer must be
 * either a correct result (200) or a clear client error (400/404), never a server error (5xx), and every answer must
 * obey the API's own rules (page sizes, sort order, error shape).
 *
 * The random generator uses a fixed seed, so a failure can be reproduced exactly by running the test again.
 */
@IntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SearchRobustnessIT {

	/** Change to explore different inputs; the test prints the seed so a failure can be replayed. */
	static final long SEED = 20261219L;
	static final int REQUESTS = 700;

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

	/** Awkward text: injection attempts, wildcards, controls, Unicode oddities, and very long strings. */
	static final List<String> NASTY_TEXT = List.of(
			"", " ", "   ", "'", "\"", "\\", "%", "_", "%%%%", "____", "\\%\\_", "' OR '1'='1", "'; DROP TABLE product; --", "\" OR \"\"=\"",
			"<script>alert(1)</script>", "<img src=x onerror=alert(1)>", "../../etc/passwd", "${jndi:ldap://x}", "{{7*7}}", "%00", "%0d%0aSet-Cookie: a=b",
			"\u0000", "a\u0000b", "\u0001\u0002\u0003", "\t\n\r", "\u200b\u200b", "\u202eevil\u202c", "\uFEFFshirt", "\uFFFD", "\uD83D\uDE00 shirt", "\uD83D",
			"e\u0301\u0301\u0301\u0301", "कुर्ता", "क्‍ष", "\u0915\u094D\u0915\u094D\u0915\u094D", "ｓｈｉｒｔ", "İstanbul", "ß", "Ǆ", "shirt shirt shirt shirt shirt shirt shirt shirt shirt shirt shirt",
			"a".repeat(99), "a".repeat(100), "a".repeat(101), "a".repeat(5000), "é".repeat(100), "कुर्ता ".repeat(14), "kurta", "Kurta", "KURTA", "smartphone", "100%", "men's", "t-shirt", "50%_off");

	static final List<String> NASTY_NUMBERS = List.of(
			"", "0", "-1", "1", "49900", "100000", "9223372036854775807", "9223372036854775808", "-9223372036854775808", "1e3", "1e999", "NaN", "Infinity",
			"-Infinity", "0x10", "1.5", ".5", "5.", "١٢٣", "²", "1,000", " 1", "1 ", "+1", "٠", "99999999999999999999999999");

	static final List<String> SORTS = List.of("relevance", "price_asc", "price_desc", "rating", "newest", "", "bogus", "PRICE_ASC", "price_asc;drop", "name");
	static final List<String> LANGS = List.of("en", "hi", "", "fr", "EN", "en-US", "hi ", "xx");
	static final List<String> CATEGORIES = List.of("fashion", "electronics", "mobiles", "home-furniture", "books", "beauty-personal-care", "grocery-perishables", "nope", "", "Fashion", "a".repeat(41), "../x", "fashion,books");

	static final List<String> VALID_TEXT = List.of("shirt", "kurta", "smartphone", "कुर्ता", "t-shirt", "pro", "men's", "premium sneakers", "eco", "Voltix", "ghee", "novel");
	static final List<String> VALID_CATEGORIES = List.of("fashion", "electronics", "mobiles", "home-furniture", "books", "beauty-personal-care", "grocery-perishables");

	private static <T> T pick(Random r, List<T> list) {
		return list.get(r.nextInt(list.size()));
	}

	/** A sensible value four times in five, a nasty one otherwise. */
	private static String mostly(Random r, List<String> sensible, List<String> nasty) {
		return r.nextInt(5) == 0 ? pick(r, nasty) : pick(r, sensible);
	}

	private record Sent(String description, MockHttpServletRequestBuilder request, Map<String, String> params) {
	}

	private Sent randomSearch(Random r) {
		MockHttpServletRequestBuilder request = get("/api/v1/products");
		StringBuilder description = new StringBuilder("GET /api/v1/products");
		Map<String, String> sent = new java.util.LinkedHashMap<>();
		BiConsumerThrowing add = (name, value) -> {
			request.param(name, value);
			sent.put(name, sent.containsKey(name) ? sent.get(name) + "|" + value : value);
			description.append(sent.size() == 1 && description.indexOf("?") < 0 ? "?" : "&").append(name).append('=').append(value.length() > 60 ? value.substring(0, 60) + "...(" + value.length() + ")" : value.replace("\u0000", "<NUL>"));
		};
		// Each value is sensible about four times in five, and nasty one time in five, so the test exercises
		// both the working paths and the rejection paths.
		if (r.nextInt(100) < 70) add.accept("q", mostly(r, VALID_TEXT, NASTY_TEXT));
		if (r.nextInt(100) < 35) for (int i = r.nextInt(3); i >= 0; i--) add.accept("category", mostly(r, VALID_CATEGORIES, CATEGORIES));
		if (r.nextInt(100) < 25) for (int i = r.nextInt(3); i >= 0; i--) add.accept("brand", mostly(r, List.of("1", "2", "3", "10", "40"), NASTY_NUMBERS));
		if (r.nextInt(100) < 30) add.accept("minPricePaise", mostly(r, List.of("0", "20000", "49900", "100000", "500000"), NASTY_NUMBERS));
		if (r.nextInt(100) < 30) add.accept("maxPricePaise", mostly(r, List.of("100000", "500000", "5000000", "99999999"), NASTY_NUMBERS));
		if (r.nextInt(100) < 25) add.accept("minRating", mostly(r, List.of("0", "3", "3.5", "4", "4.5", "5"), NASTY_NUMBERS));
		if (r.nextInt(100) < 15) add.accept("inStock", mostly(r, List.of("true", "false"), List.of("maybe", "", "1", "TRUE")));
		if (r.nextInt(100) < 50) add.accept("sort", mostly(r, List.of("relevance", "price_asc", "price_desc", "rating", "newest"), SORTS));
		if (r.nextInt(100) < 40) add.accept("lang", mostly(r, List.of("en", "hi"), LANGS));
		if (r.nextInt(100) < 50) add.accept("page", mostly(r, List.of("0", "1", "2", "10", "9999"), NASTY_NUMBERS));
		if (r.nextInt(100) < 50) add.accept("size", mostly(r, List.of("1", "5", "20", "50"), NASTY_NUMBERS));
		if (r.nextInt(100) < 10) add.accept("unknownParameter", pick(r, NASTY_TEXT));
		return new Sent(description.toString(), request, sent);
	}

	@FunctionalInterface
	private interface BiConsumerThrowing {
		void accept(String name, String value);
	}

	/** Rules every answer must obey, whatever was asked. Returns the status for counting. */
	private int assertWellBehaved(Sent sent, MockHttpServletResponse response) {
		int status = response.getStatus();
		String body;
		try {
			body = response.getContentAsString();
		}
		catch (Exception e) {
			throw new AssertionError("unreadable body for " + sent.description(), e);
		}
		String label = status + " for " + sent.description() + " -> " + (body.length() > 300 ? body.substring(0, 300) + "..." : body);
		assertThat(status).as("a server error (5xx) must never happen: " + label).isLessThan(500);
		assertThat(status).as("unexpected status: " + label).isIn(200, 400, 404, 405);
		assertThat(response.getContentType()).as(label).contains("json");

		if (status == 200) {
			int size = JsonPath.read(body, "$.size");
			int page = JsonPath.read(body, "$.page");
			int totalItems = JsonPath.read(body, "$.totalItems");
			int totalPages = JsonPath.read(body, "$.totalPages");
			List<Map<String, Object>> items = JsonPath.read(body, "$.items");
			assertThat(size).as(label).isBetween(1, 50);
			assertThat(page).as(label).isGreaterThanOrEqualTo(0);
			assertThat(items.size()).as("page never holds more than its size: " + label).isLessThanOrEqualTo(size);
			assertThat(totalPages).as("totalPages = ceil(totalItems / size): " + label).isEqualTo((int) Math.ceil(totalItems / (double) size));
			assertThat(totalItems).as(label).isBetween(0, 504);
			if ((long) page * size >= totalItems) {
				assertThat(items).as("a page beyond the end is empty: " + label).isEmpty();
			}
			else {
				assertThat(items.size()).as("a page inside the results is not empty: " + label).isEqualTo(Math.min(size, totalItems - page * size));
			}
			// the same product never appears twice on one page
			List<Integer> ids = JsonPath.read(body, "$.items[*].id");
			assertThat(ids).as("no duplicates on a page: " + label).doesNotHaveDuplicates();
			for (Map<String, Object> item : items) {
				long price = ((Number) item.get("pricePaise")).longValue();
				long mrp = ((Number) item.get("mrpPaise")).longValue();
				assertThat(price).as(label).isPositive().isLessThanOrEqualTo(mrp);
			}
			assertSortedIfAsked(sent, items, label);
			assertThat((Integer) JsonPath.read(body, "$.facets.categories.length()")).as(label).isLessThanOrEqualTo(7);
		}
		else {
			assertThat((String) JsonPath.read(body, "$.code")).as(label).matches("[A-Z_0-9]+");
			assertThat((String) JsonPath.read(body, "$.message")).as(label).isNotBlank();
			assertThat((String) JsonPath.read(body, "$.correlationId")).as(label).isNotBlank();
			// Nothing from inside the application may reach a client: no Java class or package names, no
			// framework wording such as "Failed to convert", no SQL or driver words, no stack traces.
			assertThat(body).as("no internals in the error: " + label)
				.doesNotContainIgnoringCase("exception")
				.doesNotContain("java.")
				.doesNotContain("org.")
				.doesNotContain("com.storefront")
				.doesNotContain("Failed to convert")
				.doesNotContainIgnoringCase("jdbc")
				.doesNotContainIgnoringCase("postgres")
				.doesNotContainIgnoringCase("sql")
				.doesNotContain("\tat ");
		}
		return status;
	}

	private void assertSortedIfAsked(Sent sent, List<Map<String, Object>> items, String label) {
		String sort = sent.params().get("sort");
		if (items.size() < 2 || sort == null) {
			return;
		}
		for (int i = 1; i < items.size(); i++) {
			long a = ((Number) items.get(i - 1).get("pricePaise")).longValue();
			long b = ((Number) items.get(i).get("pricePaise")).longValue();
			double ra = ((Number) items.get(i - 1).get("avgRating")).doubleValue();
			double rb = ((Number) items.get(i).get("avgRating")).doubleValue();
			switch (sort) {
				case "price_asc" -> assertThat(a).as("price ascending: " + label).isLessThanOrEqualTo(b);
				case "price_desc" -> assertThat(a).as("price descending: " + label).isGreaterThanOrEqualTo(b);
				case "rating" -> assertThat(ra).as("rating descending: " + label).isGreaterThanOrEqualTo(rb);
				default -> {
				}
			}
		}
	}

	@Test
	void searchNeverFailsWhateverItIsAskedAndAlwaysObeysItsOwnRules() throws Exception {
		Random random = new Random(SEED);
		System.out.println("SearchRobustnessIT: seed " + SEED + ", " + REQUESTS + " requests");
		int ok = 0;
		int rejected = 0;
		for (int i = 0; i < REQUESTS; i++) {
			Sent sent = randomSearch(random);
			int status = assertWellBehaved(sent, mvc.perform(sent.request()).andReturn().getResponse());
			if (status == 200) {
				ok++;
			}
			else {
				rejected++;
			}
		}
		System.out.println("SearchRobustnessIT: " + ok + " answered, " + rejected + " rejected as bad requests");
		assertThat(ok).as("a fair share of random requests must be valid, otherwise the test explores nothing").isGreaterThan(REQUESTS / 5);
		assertThat(rejected).as("and a fair share must be invalid, otherwise validation is not being exercised").isGreaterThan(REQUESTS / 10);
	}

	@Test
	void productPageNeverFailsForAnyIdOrLanguage() throws Exception {
		List<String> ids = new ArrayList<>(List.of("1", "2", "504", "505", "0", "-1", "9223372036854775807", "9223372036854775808", "abc", "1.5", "%00", "1;DROP", "٣", " 1", "1 ", "٠", "1e3"));
		Random random = new Random(SEED);
		for (int i = 0; i < 100; i++) {
			ids.add(String.valueOf(random.nextLong()));
		}
		for (String id : ids) {
			for (String lang : List.of("en", "hi", "fr", "", "'", "\u0000")) {
				MockHttpServletRequestBuilder request = get("/api/v1/products/{id}", id).param("lang", lang);
				Sent sent = new Sent("GET /api/v1/products/" + id + "?lang=" + lang.replace("\u0000", "<NUL>"), request, Map.of());
				MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
				assertThat(response.getStatus()).as("no server error for " + sent.description()).isLessThan(500);
				assertThat(response.getStatus()).as(sent.description()).isIn(200, 400, 404);
			}
		}
	}

	@Test
	void theSameQuestionAlwaysGetsTheSameAnswer() throws Exception {
		Random random = new Random(SEED + 1);
		for (int i = 0; i < 60; i++) {
			Sent sent = randomSearch(random);
			MockHttpServletResponse first = mvc.perform(sent.request()).andReturn().getResponse();
			if (first.getStatus() != 200) {
				continue;
			}
			String a = first.getContentAsString();
			String b = mvc.perform(sent.request()).andReturn().getResponse().getContentAsString();
			assertThat(b).as("search must be repeatable (stable ordering): " + sent.description()).isEqualTo(a);
		}
	}
}
