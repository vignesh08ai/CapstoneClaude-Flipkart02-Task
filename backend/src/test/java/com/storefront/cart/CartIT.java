package com.storefront.cart;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.servlet.http.Cookie;

import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.storefront.session.GuestSessionService;
import com.storefront.testsupport.CatalogueFixture;
import com.storefront.testsupport.StandardCatalogueTest;

/**
 * T17: the guest cart (FR-2.1, FR-2.3, FR-2.4, FR-1.6, NFR-8b). Standard catalogue stock: P1-M 10, P1-L 3,
 * P3-BLK 0 (sold out), P6-PB 15, P7-250 30.
 */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
class CartIT extends StandardCatalogueTest {

	static final String CART = "/api/v1/cart";
	static final String COOKIE = "__Host-sid";

	@Autowired
	GuestSessionService sessions;

	/** A browser with a session. */
	record Shopper(Cookie cookie, String csrf) {
	}

	private static final AtomicInteger NEXT_CLIENT = new AtomicInteger();

	@BeforeEach
	void cleanSessions() {
		jdbc.sql("TRUNCATE guest_session CASCADE").update();
	}

	/** Every shopper has its own client address, so the session-creation rate limit never interferes. */
	private Shopper shopper() throws Exception {
		int n = 2000 + NEXT_CLIENT.incrementAndGet();
		RequestPostProcessor client = request -> {
			request.setRemoteAddr("10.88." + (n / 250) + "." + (n % 250 + 1));
			return request;
		};
		MvcResult result = mvc.perform(post("/api/v1/session").with(client)).andExpect(status().isCreated()).andReturn();
		String setCookie = result.getResponse().getHeader("Set-Cookie");
		String token = setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'));
		return new Shopper(new Cookie(COOKIE, token), JsonPath.read(result.getResponse().getContentAsString(), "$.csrfToken"));
	}

	private long variant(String sku) {
		return jdbc.sql("SELECT id FROM variant WHERE sku = :sku").param("sku", sku).query(Long.class).single();
	}

	private ResultActions add(Shopper s, long variantId, Object quantity) throws Exception {
		return mvc.perform(post(CART + "/items").cookie(s.cookie()).header("X-CSRF-Token", s.csrf())
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"variantId\":" + variantId + ",\"quantity\":" + quantity + "}"));
	}

	private ResultActions setQty(Shopper s, long variantId, Object quantity) throws Exception {
		return mvc.perform(patch(CART + "/items/" + variantId).cookie(s.cookie()).header("X-CSRF-Token", s.csrf())
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"quantity\":" + quantity + "}"));
	}

	private ResultActions remove(Shopper s, long variantId) throws Exception {
		return mvc.perform(delete(CART + "/items/" + variantId).cookie(s.cookie()).header("X-CSRF-Token", s.csrf()));
	}

	private ResultActions view(Shopper s) throws Exception {
		return mvc.perform(get(CART).cookie(s.cookie()));
	}

	private int quantityOf(Shopper s, long variantId) throws Exception {
		String json = view(s).andReturn().getResponse().getContentAsString();
		List<Integer> found = JsonPath.read(json, "$.items[?(@.variantId == " + variantId + ")].quantity");
		return found.isEmpty() ? 0 : found.get(0);
	}

	private long lineCount() {
		return jdbc.sql("SELECT count(*) FROM cart_item").query(Long.class).single();
	}

	// ---- reading the cart ----

	@Test
	void aNewSessionHasAnEmptyCart() throws Exception {
		view(shopper()).andExpect(status().isOk())
			.andExpect(jsonPath("$.items").isEmpty())
			.andExpect(jsonPath("$.itemCount").value(0))
			.andExpect(jsonPath("$.maxQuantityPerLine").value(10));
	}

	@Test
	void aLineShowsItsOwnVariantImageOrTheSharedOneNeverAnotherVariantsImage() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-L"), 1).andExpect(status().isOk())
			// P1-L has no pictures of its own; P1-M has two. It must get the shared first picture.
			.andExpect(jsonPath("$.items[0].imageUrl").value("https://img.test/P1-1.png"))
			.andExpect(jsonPath("$.items[0].imageAlt").value("Urbanwave Classic T-Shirt - image 1"));
		add(s, variant("P1-M"), 1).andExpect(status().isOk())
			.andExpect(jsonPath("$.items[?(@.sku == 'P1-M')].imageUrl").value("https://img.test/P1-M-1.png"));
	}

	@Test
	void theCartShowsUnitPriceMrpPercentOffAndQuantityTimesPrice() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 3).andExpect(status().isOk())
			.andExpect(jsonPath("$.items.length()").value(1))
			.andExpect(jsonPath("$.items[0].title").value("Urbanwave Classic T-Shirt"))
			.andExpect(jsonPath("$.items[0].sku").value("P1-M"))
			.andExpect(jsonPath("$.items[0].unitPricePaise").value(49900))
			.andExpect(jsonPath("$.items[0].mrpPaise").value(99900))
			.andExpect(jsonPath("$.items[0].quantity").value(3))
			.andExpect(jsonPath("$.items[0].linePricePaise").value(149700))
			.andExpect(jsonPath("$.items[0].available").doesNotExist()) // exact stock is never revealed
			.andExpect(jsonPath("$.items[0].maxQuantity").value(10))
			.andExpect(jsonPath("$.items[0].imageUrl").value("https://img.test/P1-M-1.png"))
			.andExpect(jsonPath("$.items[0].stockIssue").doesNotExist())
			.andExpect(jsonPath("$.itemCount").value(3))
			// FR-2.5: MRP 999 against price 499 is 50% off; the whole breakdown is in PricingIT and CouponIT
			.andExpect(jsonPath("$.items[0].percentOff").value(50))
			.andExpect(jsonPath("$.items[0].lineMrpPaise").value(299700))
			.andExpect(jsonPath("$.coupon").doesNotExist())
			.andExpect(jsonPath("$.totals.itemsValuePaise").value(149700))
			.andExpect(jsonPath("$.totals.grandTotalPaise").value(149700));
	}

	@Test
	void titlesFollowTheRequestedLanguage() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1).andExpect(status().isOk());
		mvc.perform(get(CART).param("lang", "hi").cookie(s.cookie()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0].title").value("अर्बनवेव क्लासिक टी-शर्ट"));
		mvc.perform(get(CART).param("lang", "fr").cookie(s.cookie()))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
	}

	@Test
	void cartResponsesAreNeverCached() throws Exception {
		Shopper s = shopper();
		view(s).andExpect(header().string("Cache-Control", containsString("no-store")));
		add(s, variant("P1-M"), 1).andExpect(header().string("Cache-Control", containsString("no-store")));
	}

	@Test
	void linesKeepTheOrderTheyWereAddedIn() throws Exception {
		Shopper s = shopper();
		add(s, variant("P7-250"), 1);
		add(s, variant("P1-M"), 1);
		add(s, variant("P6-PB"), 1);
		view(s).andExpect(jsonPath("$.items[*].sku").value(org.hamcrest.Matchers.contains("P7-250", "P1-M", "P6-PB")));
	}

	// ---- session and CSRF ----

	@Test
	void everyCartCallNeedsASession() throws Exception {
		long v = variant("P1-M");
		mvc.perform(get(CART)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));
		mvc.perform(post(CART + "/items").contentType(MediaType.APPLICATION_JSON).content("{\"variantId\":" + v + ",\"quantity\":1}"))
			.andExpect(status().isUnauthorized());
		mvc.perform(patch(CART + "/items/" + v).contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":1}"))
			.andExpect(status().isUnauthorized());
		mvc.perform(delete(CART + "/items/" + v)).andExpect(status().isUnauthorized());
		mvc.perform(delete(CART)).andExpect(status().isUnauthorized());
		mvc.perform(get(CART).cookie(new Cookie(COOKIE, "forged"))).andExpect(status().isUnauthorized());
	}

	@Test
	void everyChangeNeedsTheCsrfToken() throws Exception {
		Shopper s = shopper();
		long v = variant("P1-M");
		add(s, v, 1).andExpect(status().isOk());
		for (String wrong : new String[] { null, "wrong" }) {
			for (MockHttpServletRequestBuilder b : List.of(
					post(CART + "/items").content("{\"variantId\":" + v + ",\"quantity\":1}"),
					patch(CART + "/items/" + v).content("{\"quantity\":2}"), delete(CART + "/items/" + v), delete(CART))) {
				b.cookie(s.cookie()).contentType(MediaType.APPLICATION_JSON);
				if (wrong != null) {
					b.header("X-CSRF-Token", wrong);
				}
				mvc.perform(b).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_INVALID"));
			}
		}
		assertThat(quantityOf(s, v)).isEqualTo(1);
	}

	// ---- adding (FR-2.1) ----

	@Test
	void addingTheSameVariantAgainIncreasesTheQuantityOnOneLine() throws Exception {
		Shopper s = shopper();
		long v = variant("P1-M");
		add(s, v, 2).andExpect(status().isOk());
		add(s, v, 3).andExpect(status().isOk())
			.andExpect(jsonPath("$.items.length()").value(1))
			.andExpect(jsonPath("$.items[0].quantity").value(5))
			.andExpect(jsonPath("$.itemCount").value(5));
		assertThat(lineCount()).isEqualTo(1);
	}

	@Test
	void theCartSurvivesBetweenRequestsAndIsStoredOnTheServer() throws Exception {
		Shopper s = shopper();
		add(s, variant("P4-STD"), 2).andExpect(status().isOk());
		// a "new visit": same cookie, no client state
		view(s).andExpect(jsonPath("$.items[0].sku").value("P4-STD")).andExpect(jsonPath("$.items[0].quantity").value(2));
	}

	@Test
	void anUnknownVariantIsNotFound() throws Exception {
		Shopper s = shopper();
		add(s, 999999, 1).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("VARIANT_NOT_FOUND"));
		assertThat(lineCount()).isZero();
	}

	@Test
	void aSoldOutVariantCannotBeAdded() throws Exception {
		Shopper s = shopper();
		add(s, variant("P3-BLK"), 1).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("OUT_OF_STOCK"));
		assertThat(lineCount()).isZero();
	}

	@Test
	void aVariantWithoutAnInventoryRowCountsAsSoldOut() throws Exception {
		Shopper s = shopper();
		long v = variant("P1-M");
		jdbc.sql("DELETE FROM inventory WHERE variant_id = :v").param("v", v).update();
		add(s, v, 1).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("OUT_OF_STOCK"));
	}

	// ---- stock limit (FR-2.4, D-25) ----

	@Test
	void askingForMoreThanStockIsRejectedAndTheCartIsUnchanged() throws Exception {
		Shopper s = shopper();
		long v = variant("P1-L"); // 3 in stock
		add(s, v, 4).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("INSUFFICIENT_STOCK"))
			.andExpect(jsonPath("$.message").value(containsString("Only 3 in stock")));
		assertThat(lineCount()).isZero();

		add(s, v, 2).andExpect(status().isOk());
		add(s, v, 2).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INSUFFICIENT_STOCK"));
		assertThat(quantityOf(s, v)).isEqualTo(2); // unchanged, not clamped to 3
		add(s, v, 1).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value(3))
			.andExpect(jsonPath("$.items[0].maxQuantity").value(3));
	}

	@Test
	void aLineIsLimitedToTenEvenWhenStockIsHigher() throws Exception {
		Shopper s = shopper();
		long v = variant("P6-PB"); // 15 in stock
		add(s, v, 11).andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("QUANTITY_LIMIT_EXCEEDED"));
		add(s, v, 10).andExpect(status().isOk());
		add(s, v, 1).andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("QUANTITY_LIMIT_EXCEEDED"));
		assertThat(quantityOf(s, v)).isEqualTo(10);
	}

	@Test
	void theCartCanHoldAtMostFiftyDifferentItems() throws Exception {
		CatalogueFixture many = new CatalogueFixture().product("M1", "books", "Bulk", "Bulk Seller", "Bulk Item", "x", "[]", "4.0", 1, 1);
		for (int i = 0; i < 51; i++) {
			many.variant("M1", "M1-" + i, "S" + i, "", 1000, 900, 5);
		}
		CatalogueFixture.resetCatalogue(jdbc);
		importer.importFrom(CatalogueFixture.location(many.writeTo(dir)));
		List<Long> ids = jdbc.sql("SELECT id FROM variant ORDER BY id").query(Long.class).list();

		Shopper s = shopper();
		for (int i = 0; i < 50; i++) {
			add(s, ids.get(i), 1).andExpect(status().isOk());
		}
		add(s, ids.get(50), 1).andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("CART_FULL"));
		// an item already in the cart can still be increased
		add(s, ids.get(0), 1).andExpect(status().isOk());
		assertThat(lineCount()).isEqualTo(50);
	}

	@Test
	void stockThatDropsAfterAddingIsReportedNotHidden() throws Exception {
		Shopper s = shopper();
		long v = variant("P1-M");
		add(s, v, 5).andExpect(status().isOk());
		jdbc.sql("UPDATE inventory SET available = 2 WHERE variant_id = :v").param("v", v).update();
		view(s).andExpect(jsonPath("$.items[0].quantity").value(5))
			.andExpect(jsonPath("$.items[0].maxQuantity").value(2))
			.andExpect(jsonPath("$.items[0].stockIssue").value("REDUCED"));
		jdbc.sql("UPDATE inventory SET available = 0 WHERE variant_id = :v").param("v", v).update();
		view(s).andExpect(jsonPath("$.items[0].stockIssue").value("OUT_OF_STOCK")).andExpect(jsonPath("$.items[0].maxQuantity").value(0));
		// the guest can still bring the line down to what is left, or remove it
		jdbc.sql("UPDATE inventory SET available = 2 WHERE variant_id = :v").param("v", v).update();
		setQty(s, v, 3).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INSUFFICIENT_STOCK"));
		setQty(s, v, 2).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].stockIssue").doesNotExist());
	}

	// ---- changing quantity ----

	@Test
	void settingTheQuantityIsAbsoluteAndRepeatable() throws Exception {
		Shopper s = shopper();
		long v = variant("P1-M");
		add(s, v, 1).andExpect(status().isOk());
		setQty(s, v, 4).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value(4));
		setQty(s, v, 4).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value(4));
		setQty(s, v, 1).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value(1));
	}

	@Test
	void settingAQuantityAboveStockOrTheLimitIsRejectedAndKeepsTheOldQuantity() throws Exception {
		Shopper s = shopper();
		long small = variant("P1-L");
		long large = variant("P6-PB");
		add(s, small, 2);
		add(s, large, 2);
		setQty(s, small, 4).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INSUFFICIENT_STOCK"));
		setQty(s, large, 11).andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("QUANTITY_LIMIT_EXCEEDED"));
		assertThat(quantityOf(s, small)).isEqualTo(2);
		assertThat(quantityOf(s, large)).isEqualTo(2);
	}

	@Test
	void settingTheQuantityOfALineThatIsNotInTheCartIsNotFound() throws Exception {
		Shopper s = shopper();
		setQty(s, variant("P1-M"), 1).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("CART_ITEM_NOT_FOUND"));
		setQty(s, 987654, 1).andExpect(status().isNotFound());
		assertThat(lineCount()).isZero();
	}

	// ---- removing ----

	@Test
	void removingALineLeavesTheOthers() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1);
		add(s, variant("P7-250"), 2);
		remove(s, variant("P1-M")).andExpect(status().isOk())
			.andExpect(jsonPath("$.items.length()").value(1))
			.andExpect(jsonPath("$.items[0].sku").value("P7-250"))
			.andExpect(jsonPath("$.itemCount").value(2));
	}

	@Test
	void removingALineThatIsNotThereSucceedsAndChangesNothing() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1);
		remove(s, variant("P7-250")).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1));
		remove(s, 424242).andExpect(status().isOk());
	}

	@Test
	void emptyingTheCartRemovesEveryLine() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1);
		add(s, variant("P7-250"), 2);
		mvc.perform(delete(CART).cookie(s.cookie()).header("X-CSRF-Token", s.csrf())).andExpect(status().isNoContent());
		view(s).andExpect(jsonPath("$.items").isEmpty());
		// and the guest can start filling it again
		add(s, variant("P1-M"), 1).andExpect(status().isOk());
		// emptying an empty cart is fine
		mvc.perform(delete(CART).cookie(s.cookie()).header("X-CSRF-Token", s.csrf())).andExpect(status().isNoContent());
		mvc.perform(delete(CART).cookie(s.cookie()).header("X-CSRF-Token", s.csrf())).andExpect(status().isNoContent());
	}

	// ---- access control (NFR-8b) ----

	@Test
	void oneGuestNeverSeesOrChangesAnothersCart() throws Exception {
		Shopper a = shopper();
		Shopper b = shopper();
		long v = variant("P1-M");
		add(a, v, 3).andExpect(status().isOk());

		view(b).andExpect(jsonPath("$.items").isEmpty());
		setQty(b, v, 9).andExpect(status().isNotFound());
		remove(b, v).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
		mvc.perform(delete(CART).cookie(b.cookie()).header("X-CSRF-Token", b.csrf())).andExpect(status().isNoContent());
		// B using A's CSRF token with B's cookie, and the other way round, is refused
		mvc.perform(delete(CART).cookie(b.cookie()).header("X-CSRF-Token", a.csrf())).andExpect(status().isForbidden());
		mvc.perform(delete(CART).cookie(a.cookie()).header("X-CSRF-Token", b.csrf())).andExpect(status().isForbidden());

		assertThat(quantityOf(a, v)).isEqualTo(3);
		// B adding the same variant has its own line
		add(b, v, 1).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value(1));
		assertThat(quantityOf(a, v)).isEqualTo(3);
		assertThat(lineCount()).isEqualTo(2);
	}

	// ---- validation ----

	@Test
	void badRequestBodiesAreRejectedCleanlyAndNeverChangeTheCart() throws Exception {
		Shopper s = shopper();
		long v = variant("P1-M");
		String[] bodies = { "", "{}", "[]", "null", "\"x\"", "{", "{\"variantId\":" + v + "}", "{\"quantity\":1}",
				"{\"variantId\":" + v + ",\"quantity\":0}", "{\"variantId\":" + v + ",\"quantity\":-1}",
				"{\"variantId\":" + v + ",\"quantity\":\"abc\"}", "{\"variantId\":" + v + ",\"quantity\":null}",
				"{\"variantId\":" + v + ",\"quantity\":1.5}", "{\"variantId\":" + v + ",\"quantity\":[1]}",
				"{\"variantId\":" + v + ",\"quantity\":{}}", "{\"variantId\":" + v + ",\"quantity\":true}",
				"{\"variantId\":" + v + ",\"quantity\":99999999999999999999}",
				"{\"variantId\":0,\"quantity\":1}", "{\"variantId\":-5,\"quantity\":1}",
				"{\"variantId\":\"abc\",\"quantity\":1}", "{\"variantId\":null,\"quantity\":1}",
				"{\"variantId\":1.5,\"quantity\":1}", "{\"variantId\":99999999999999999999,\"quantity\":1}",
				"{\"variantId\":\"1; DROP TABLE cart_item\",\"quantity\":1}" };
		for (String body : bodies) {
			MvcResult r = mvc.perform(post(CART + "/items").cookie(s.cookie()).header("X-CSRF-Token", s.csrf())
				.contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
			assertThat(r.getResponse().getStatus()).as("body %s", body).isBetween(400, 422);
			assertThat(r.getResponse().getContentAsString()).as("body %s", body).contains("\"code\"").doesNotContain("Exception");
		}
		for (String body : new String[] { "", "{}", "{\"quantity\":0}", "{\"quantity\":-3}", "{\"quantity\":\"2\u0000\"}", "{\"quantity\":null}", "[1]" }) {
			add(s, v, 1);
			MvcResult r = mvc.perform(patch(CART + "/items/" + v).cookie(s.cookie()).header("X-CSRF-Token", s.csrf())
				.contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
			assertThat(r.getResponse().getStatus()).as("body %s", body).isBetween(400, 422);
		}
		assertThat(quantityOf(s, v)).isEqualTo(7); // only the seven valid adds above counted
	}

	@Test
	void aWrongContentTypeOrAnUnusableVariantIdInTheAddressIsRejected() throws Exception {
		Shopper s = shopper();
		mvc.perform(post(CART + "/items").cookie(s.cookie()).header("X-CSRF-Token", s.csrf())
			.contentType(MediaType.TEXT_PLAIN).content("variantId=1&quantity=1")).andExpect(status().isUnsupportedMediaType());
		for (String id : new String[] { "abc", "0", "-1", "1.5", "99999999999999999999" }) {
			mvc.perform(patch(CART + "/items/" + id).cookie(s.cookie()).header("X-CSRF-Token", s.csrf())
				.contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":1}")).andExpect(status().isBadRequest());
			mvc.perform(delete(CART + "/items/" + id).cookie(s.cookie()).header("X-CSRF-Token", s.csrf())).andExpect(status().isBadRequest());
		}
		mvc.perform(post(CART).cookie(s.cookie()).header("X-CSRF-Token", s.csrf())).andExpect(status().isMethodNotAllowed());
	}

	// ---- concurrency ----

	/** Runs the tasks at the same moment on separate threads. */
	private <T> List<T> inParallel(int count, java.util.function.IntFunction<Callable<T>> task) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(count);
		CountDownLatch ready = new CountDownLatch(count);
		CountDownLatch go = new CountDownLatch(1);
		List<Future<T>> futures = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			Callable<T> work = task.apply(i);
			futures.add(pool.submit(() -> {
				ready.countDown();
				go.await();
				return work.call();
			}));
		}
		ready.await();
		go.countDown();
		List<T> results = new ArrayList<>();
		for (Future<T> f : futures) {
			results.add(f.get(60, TimeUnit.SECONDS));
		}
		pool.shutdownNow();
		return results;
	}

	@Test
	void simultaneousAddsToOneLineNeverPassTheStockOrCreateDuplicateLines() throws Exception {
		Shopper s = shopper();
		long v = variant("P1-L"); // 3 in stock
		List<Integer> statuses = inParallel(12, i -> () -> add(s, v, 1).andReturn().getResponse().getStatus());

		assertThat(statuses.stream().filter(c -> c == 200).count()).isEqualTo(3);
		assertThat(statuses.stream().filter(c -> c == 409).count()).isEqualTo(9);
		assertThat(quantityOf(s, v)).isEqualTo(3);
		assertThat(lineCount()).isEqualTo(1);
	}

	@Test
	void simultaneousAddsThatAllFitAreAllCounted() throws Exception {
		Shopper s = shopper();
		long v = variant("P7-250"); // 30 in stock, limit 10 per line
		List<Integer> statuses = inParallel(10, i -> () -> add(s, v, 1).andReturn().getResponse().getStatus());
		assertThat(statuses).allMatch(c -> c == 200);
		assertThat(quantityOf(s, v)).isEqualTo(10);
		// and one more is over the line limit
		add(s, v, 1).andExpect(status().isUnprocessableEntity());
	}

	@Test
	void shoppersCompetingForTheLastStockEachKeepTheirOwnCart() throws Exception {
		long v = variant("P1-L");
		List<Shopper> shoppers = new ArrayList<>();
		for (int i = 0; i < 4; i++) {
			shoppers.add(shopper());
		}
		// The cart does not reserve stock (D-25), so every shopper may hold the available quantity.
		List<Integer> statuses = inParallel(4, i -> () -> add(shoppers.get(i), v, 3).andReturn().getResponse().getStatus());
		assertThat(statuses).allMatch(c -> c == 200);
		for (Shopper s : shoppers) {
			assertThat(quantityOf(s, v)).isEqualTo(3);
		}
		assertThat(lineCount()).isEqualTo(4);
	}

	@Test
	void simultaneousFirstAddsFromOneSessionCreateOneCart() throws Exception {
		Shopper s = shopper();
		long a = variant("P1-M");
		long b = variant("P7-250");
		List<Integer> statuses = inParallel(8, i -> () -> add(s, i % 2 == 0 ? a : b, 1).andReturn().getResponse().getStatus());
		assertThat(statuses).allMatch(c -> c == 200);
		assertThat(jdbc.sql("SELECT count(*) FROM cart").query(Long.class).single()).isEqualTo(1);
		assertThat(quantityOf(s, a)).isEqualTo(4);
		assertThat(quantityOf(s, b)).isEqualTo(4);
	}

	// ---- expiry with the session (FR-2.3) ----

	@Test
	void anExpiredSessionCannotReachItsCart() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1).andExpect(status().isOk());
		jdbc.sql("UPDATE guest_session SET expires_at = now() - interval '1 second'").update();
		view(s).andExpect(status().isUnauthorized());
		add(s, variant("P1-M"), 1).andExpect(status().isUnauthorized());
	}

	@Test
	void cleaningUpExpiredSessionsRemovesTheirCartsAndKeepsLiveOnes() throws Exception {
		Shopper old = shopper();
		Shopper live = shopper();
		add(old, variant("P1-M"), 1);
		add(live, variant("P7-250"), 1);
		jdbc.sql("UPDATE guest_session SET expires_at = now() - interval '1 hour' WHERE csrf_token = :c")
			.param("c", old.csrf())
			.update();

		assertThat(sessions.deleteExpired()).isEqualTo(1);

		assertThat(jdbc.sql("SELECT count(*) FROM cart").query(Long.class).single()).isEqualTo(1);
		assertThat(lineCount()).isEqualTo(1);
		assertThat(quantityOf(live, variant("P7-250"))).isEqualTo(1);
	}

	@Test
	void endingTheSessionDeletesTheCart() throws Exception {
		Shopper s = shopper();
		add(s, variant("P1-M"), 1);
		mvc.perform(delete("/api/v1/session").cookie(s.cookie()).header("X-CSRF-Token", s.csrf())).andExpect(status().isNoContent());
		assertThat(jdbc.sql("SELECT count(*) FROM cart").query(Long.class).single()).isZero();
		assertThat(lineCount()).isZero();
	}

	@Test
	void aVariantRemovedFromTheCatalogueLeavesTheCart() throws Exception {
		Shopper s = shopper();
		long v = variant("P1-M");
		add(s, v, 1);
		add(s, variant("P7-250"), 1);
		jdbc.sql("DELETE FROM variant WHERE id = :v").param("v", v).update();
		view(s).andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].sku").value("P7-250"));
	}

	@Test
	void theSchemaHoldsOneCartPerSessionAndPositiveQuantitiesOnly() {
		var sid = java.util.UUID.randomUUID();
		jdbc.sql("INSERT INTO guest_session (id, token_hash, csrf_token, expires_at) VALUES (:id, :h, 'c', now() + interval '1 day')")
			.param("id", sid).param("h", sid.toString().getBytes()).update();
		jdbc.sql("INSERT INTO cart (session_id) VALUES (:id)").param("id", sid).update();
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.sql("INSERT INTO cart (session_id) VALUES (:id)").param("id", sid).update())
			.isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
		long v = variant("P1-M");
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.sql("INSERT INTO cart_item (session_id, variant_id, quantity) VALUES (:id, :v, 0)")
			.param("id", sid).param("v", v).update())
			.isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
	}
}
