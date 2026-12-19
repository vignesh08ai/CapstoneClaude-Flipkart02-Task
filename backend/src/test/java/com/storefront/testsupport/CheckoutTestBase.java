package com.storefront.testsupport;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.atomic.AtomicInteger;

import jakarta.servlet.http.Cookie;

import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Shared helpers for checkout tests (T20 to T25): shoppers with their own session and client address (so the
 * per-address rate limits never interfere), cart calls, and a valid order request body.
 * Standard catalogue stock: P1-M 10, P1-L 3, P2-32 5, P3-BLK 0, P4-STD 20, P5-128 7, P6-PB 15, P7-250 30, P8-M 9.
 */
public abstract class CheckoutTestBase extends StandardCatalogueTest {

	/** A browser: its cookie, CSRF token and its own client address. */
	public record Shopper(Cookie cookie, String csrf, String address) {
	}

	private static final AtomicInteger NEXT_CLIENT = new AtomicInteger(100_000);

	@BeforeEach
	void cleanCheckoutData() {
		jdbc.sql("TRUNCATE guest_session CASCADE").update();
		jdbc.sql("DELETE FROM coupon").update();
	}

	protected Shopper shopper() throws Exception {
		int n = NEXT_CLIENT.incrementAndGet();
		String address = "10." + ((n >> 16) & 255) + "." + ((n >> 8) & 255) + "." + (n & 255);
		MvcResult result = mvc.perform(post("/api/v1/session").with(r -> {
			r.setRemoteAddr(address);
			return r;
		})).andExpect(status().isCreated()).andReturn();
		String setCookie = result.getResponse().getHeader("Set-Cookie");
		String token = setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'));
		return new Shopper(new Cookie("__Host-sid", token), JsonPath.read(result.getResponse().getContentAsString(), "$.csrfToken"), address);
	}

	protected long variant(String sku) {
		return jdbc.sql("SELECT id FROM variant WHERE sku = :sku").param("sku", sku).query(Long.class).single();
	}

	protected int stock(String sku) {
		return jdbc.sql("SELECT i.available FROM inventory i JOIN variant v ON v.id = i.variant_id WHERE v.sku = :sku")
			.param("sku", sku).query(Integer.class).single();
	}

	protected long orderCount() {
		return jdbc.sql("SELECT count(*) FROM orders").query(Long.class).single();
	}

	protected ResultActions addToCart(Shopper s, String sku, int quantity) throws Exception {
		return mvc.perform(post("/api/v1/cart/items").cookie(s.cookie()).header("X-CSRF-Token", s.csrf())
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"variantId\":" + variant(sku) + ",\"quantity\":" + quantity + "}")
			.with(r -> {
				r.setRemoteAddr(s.address());
				return r;
			}));
	}

	protected ResultActions applyCoupon(Shopper s, String code) throws Exception {
		return mvc.perform(post("/api/v1/cart/coupon").cookie(s.cookie()).header("X-CSRF-Token", s.csrf())
			.contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + code + "\"}")
			.with(r -> {
				r.setRemoteAddr(s.address());
				return r;
			}));
	}

	protected String cart(Shopper s) throws Exception {
		return mvc.perform(get("/api/v1/cart").cookie(s.cookie())).andReturn().getResponse().getContentAsString();
	}

	protected long cartTotal(Shopper s) throws Exception {
		return ((Number) JsonPath.read(cart(s), "$.totals.grandTotalPaise")).longValue();
	}

	protected int cartQuantity(Shopper s, String sku) throws Exception {
		java.util.List<Integer> found = JsonPath.read(cart(s), "$.items[?(@.sku == '" + sku + "')].quantity");
		return found.isEmpty() ? 0 : found.get(0);
	}

	/** A valid order body for the given total, method and (optional) payment token. */
	protected static String orderBody(long expectedTotal, String method, String token) {
		return "{\"expectedTotalPaise\":" + expectedTotal + ","
				+ "\"contact\":{\"name\":\"Asha Verma\",\"phone\":\"9876543210\",\"email\":\"asha@example.in\"},"
				+ "\"address\":{\"line1\":\"12 MG Road\",\"line2\":\"Flat 4B\",\"landmark\":\"Near the post office\",\"city\":\"Pune\",\"state\":\"Maharashtra\",\"pin\":\"411001\"},"
				+ "\"payment\":{\"method\":\"" + method + "\"" + (token == null ? "" : ",\"token\":\"" + token + "\"") + "}}";
	}

	protected ResultActions place(Shopper s, String key, String body) throws Exception {
		return mvc.perform(post("/api/v1/orders").cookie(s.cookie()).header("X-CSRF-Token", s.csrf())
			.header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(body)
			.with(r -> {
				r.setRemoteAddr(s.address());
				return r;
			}));
	}

	/** Places a COD order for exactly what the cart shows now. */
	protected ResultActions placeCod(Shopper s, String key) throws Exception {
		return place(s, key, orderBody(cartTotal(s), "COD", null));
	}

	protected static String newKey() {
		return java.util.UUID.randomUUID().toString().replace("-", "");
	}

	protected void insertCoupon(String code, String type, long value, Long cap, long min, Integer limit, int used) {
		jdbc.sql("""
				INSERT INTO coupon (code, description, type, value, max_discount_paise, min_order_paise, valid_from, valid_to, usage_limit, used_count)
				VALUES (:code, 'test', :type, :value, :cap, :min, now() - interval '1 day', now() + interval '30 days', :limit, :used)
				""")
			.param("code", code).param("type", type).param("value", value).param("cap", cap).param("min", min)
			.param("limit", limit).param("used", used).update();
	}
}
