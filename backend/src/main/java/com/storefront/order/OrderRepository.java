package com.storefront.order;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.storefront.payment.PaymentMethod;

/**
 * All order SQL. Reads are always scoped by the guest session, so one guest can never see another's order
 * (NFR-8b): a number that exists but belongs to someone else finds nothing, exactly like a number that does not exist.
 */
@Repository
class OrderRepository {

	/** What is written for a new order row. */
	record NewOrder(String publicId, UUID sessionId, String idempotencyKey, String requestHash, OrderRequest request,
			PaymentMethod method, Long couponId, String couponCode, long mrpTotal, long itemsValue, long couponDiscount,
			long delivery, long total) {
	}

	/** An existing order's idempotency facts. */
	record Existing(long id, String publicId, String requestHash) {
	}

	private final JdbcClient jdbc;

	OrderRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	Optional<Existing> findByKey(UUID sessionId, String key) {
		return jdbc.sql("SELECT id, public_id, request_hash FROM orders WHERE guest_session_id = :sid AND idempotency_key = :key")
			.param("sid", sessionId)
			.param("key", key)
			.query((rs, n) -> new Existing(rs.getLong("id"), rs.getString("public_id"), rs.getString("request_hash")))
			.optional();
	}

	/** Inserts the order row and returns its internal id. A clash on the public id (astronomically rare) returns empty so the caller can draw another. */
	Optional<Long> insertOrder(NewOrder o) {
		OrderRequest.Contact c = o.request().contact();
		OrderRequest.Address a = o.request().address();
		return jdbc.sql("""
				INSERT INTO orders (public_id, guest_session_id, idempotency_key, request_hash,
				    contact_name, contact_phone, contact_email,
				    address_line1, address_line2, address_landmark, address_city, address_state, address_pin,
				    payment_method, coupon_id, coupon_code,
				    mrp_total_paise, items_value_paise, coupon_discount_paise, delivery_paise, total_paise)
				VALUES (:pid, :sid, :key, :hash, :name, :phone, :email, :l1, :l2, :lm, :city, :state, :pin,
				    :method, :cid, :ccode, :mrp, :items, :cdisc, :delivery, :total)
				ON CONFLICT (public_id) DO NOTHING
				RETURNING id
				""")
			.param("pid", o.publicId())
			.param("sid", o.sessionId())
			.param("key", o.idempotencyKey())
			.param("hash", o.requestHash())
			.param("name", c.name().trim())
			.param("phone", c.phone())
			.param("email", c.email())
			.param("l1", a.line1().trim())
			.param("l2", blankToNull(a.line2()))
			.param("lm", blankToNull(a.landmark()))
			.param("city", a.city().trim())
			.param("state", a.state().trim())
			.param("pin", a.pin())
			.param("method", o.method().name())
			.param("cid", o.couponId())
			.param("ccode", o.couponCode())
			.param("mrp", o.mrpTotal())
			.param("items", o.itemsValue())
			.param("cdisc", o.couponDiscount())
			.param("delivery", o.delivery())
			.param("total", o.total())
			.query(Long.class)
			.optional();
	}

	long insertSubOrder(long orderId, long sellerId, String sellerName, long itemsValue, long couponShare, long delivery, long total) {
		return jdbc.sql("""
				INSERT INTO sub_order (order_id, seller_id, seller_name, items_value_paise, coupon_share_paise, delivery_charge_paise, total_paise)
				VALUES (:oid, :seller, :sname, :items, :share, :delivery, :total) RETURNING id
				""")
			.param("oid", orderId)
			.param("seller", sellerId)
			.param("sname", sellerName)
			.param("items", itemsValue)
			.param("share", couponShare)
			.param("delivery", delivery)
			.param("total", total)
			.query(Long.class)
			.single();
	}

	void insertLine(long subOrderId, com.storefront.cart.CartForCheckout.Line l) {
		jdbc.sql("""
				INSERT INTO order_line (sub_order_id, variant_id, product_id, title, sku, size, colour, image_url, quantity,
				    unit_price_paise, mrp_paise, line_price_paise, coupon_share_paise, return_window_days)
				VALUES (:sub, :vid, :pid, :title, :sku, :size, :colour, :img, :qty, :unit, :mrp, :line, :share, :window)
				""")
			.param("sub", subOrderId)
			.param("vid", l.variantId())
			.param("pid", l.productId())
			.param("title", l.title())
			.param("sku", l.sku())
			.param("size", blankToNull(l.size()))
			.param("colour", blankToNull(l.colour()))
			.param("img", l.imageUrl())
			.param("qty", l.quantity())
			.param("unit", l.unitPricePaise())
			.param("mrp", l.mrpPaise())
			.param("line", l.linePricePaise())
			.param("share", l.couponSharePaise())
			.param("window", l.returnWindowDays())
			.update();
	}

	void insertStatusEvent(long subOrderId, String status) {
		jdbc.sql("INSERT INTO sub_order_status_event (sub_order_id, status) VALUES (:sub, :status)")
			.param("sub", subOrderId)
			.param("status", status)
			.update();
	}

	/** Records a payment attempt: attached to its order when it succeeded, with no order when it failed (FR-3.5). */
	void insertPaymentAttempt(Long orderId, UUID sessionId, PaymentMethod method, String state, long amount, String reference,
			String failureCode) {
		jdbc.sql("""
				INSERT INTO payment_attempt (order_id, guest_session_id, method, state, amount_paise, reference, failure_code)
				VALUES (:oid, :sid, :method, :state, :amount, :ref, :fail)
				""")
			.param("oid", orderId)
			.param("sid", sessionId)
			.param("method", method.name())
			.param("state", state)
			.param("amount", amount)
			.param("ref", reference)
			.param("fail", failureCode)
			.update();
	}

	/** The order if it exists and belongs to this session. */
	Optional<OrderResponse> find(UUID sessionId, String publicId) {
		return jdbc.sql("""
				SELECT o.*, (SELECT pa.state FROM payment_attempt pa WHERE pa.order_id = o.id ORDER BY pa.id DESC LIMIT 1) AS payment_state
				FROM orders o WHERE o.public_id = :pid AND o.guest_session_id = :sid
				""")
			.param("pid", publicId)
			.param("sid", sessionId)
			.query((rs, n) -> new Header(rs.getLong("id"), rs))
			.optional()
			.map(this::assemble);
	}

	/** The order by its internal id, used right after placing it. */
	Optional<OrderResponse> findById(long orderId) {
		return jdbc.sql("""
				SELECT o.*, (SELECT pa.state FROM payment_attempt pa WHERE pa.order_id = o.id ORDER BY pa.id DESC LIMIT 1) AS payment_state
				FROM orders o WHERE o.id = :id
				""")
			.param("id", orderId)
			.query((rs, n) -> new Header(rs.getLong("id"), rs))
			.optional()
			.map(this::assemble);
	}

	/** The order header, already mapped, with the internal id needed to load the rest. */
	private record Header(long id, OrderResponse base, long mrpTotal, long itemsValue, long couponDiscount, long delivery, long total) {
		Header(long id, java.sql.ResultSet rs) throws java.sql.SQLException {
			this(id, new OrderResponse(rs.getString("public_id"), rs.getTimestamp("placed_at").toInstant(), "PLACED",
					new OrderResponse.Contact(rs.getString("contact_name"), rs.getString("contact_phone"), rs.getString("contact_email")),
					new OrderResponse.Address(rs.getString("address_line1"), rs.getString("address_line2"), rs.getString("address_landmark"),
							rs.getString("address_city"), rs.getString("address_state"), rs.getString("address_pin")),
					new OrderResponse.Payment(rs.getString("payment_method"), rs.getString("payment_state")),
					rs.getString("coupon_code") == null ? null : new OrderResponse.Coupon(rs.getString("coupon_code"), rs.getLong("coupon_discount_paise")),
					List.of(), null),
					rs.getLong("mrp_total_paise"), rs.getLong("items_value_paise"), rs.getLong("coupon_discount_paise"),
					rs.getLong("delivery_paise"), rs.getLong("total_paise"));
		}
	}

	private OrderResponse assemble(Header h) {
		Map<Long, List<OrderResponse.Line>> lines = new LinkedHashMap<>();
		jdbc.sql("""
				SELECT l.*, s.order_id FROM order_line l JOIN sub_order s ON s.id = l.sub_order_id
				WHERE s.order_id = :oid ORDER BY l.sub_order_id, l.id
				""")
			.param("oid", h.id())
			.query((rs, n) -> {
				lines.computeIfAbsent(rs.getLong("sub_order_id"), k -> new ArrayList<>()).add(new OrderResponse.Line(rs.getLong("variant_id"),
						rs.getLong("product_id"), rs.getString("title"), rs.getString("sku"), rs.getString("size"), rs.getString("colour"),
						rs.getString("image_url"), rs.getInt("quantity"), rs.getLong("unit_price_paise"), rs.getLong("mrp_paise"),
						rs.getLong("line_price_paise"), rs.getLong("coupon_share_paise"), rs.getInt("return_window_days")));
				return 0;
			})
			.list();
		Map<Long, List<OrderResponse.Event>> events = new LinkedHashMap<>();
		jdbc.sql("""
				SELECT e.sub_order_id, e.status, e.occurred_at FROM sub_order_status_event e JOIN sub_order s ON s.id = e.sub_order_id
				WHERE s.order_id = :oid ORDER BY e.occurred_at, e.id
				""")
			.param("oid", h.id())
			.query((rs, n) -> {
				Timestamp at = rs.getTimestamp("occurred_at");
				events.computeIfAbsent(rs.getLong("sub_order_id"), k -> new ArrayList<>())
					.add(new OrderResponse.Event(rs.getString("status"), at.toInstant()));
				return 0;
			})
			.list();
		List<OrderResponse.Shipment> shipments = jdbc.sql("SELECT * FROM sub_order WHERE order_id = :oid ORDER BY id")
			.param("oid", h.id())
			.query((rs, n) -> new OrderResponse.Shipment(rs.getLong("seller_id"), rs.getString("seller_name"), rs.getString("status"),
					rs.getLong("items_value_paise"), rs.getLong("coupon_share_paise"), rs.getLong("delivery_charge_paise"),
					rs.getLong("total_paise"), lines.getOrDefault(rs.getLong("id"), List.of()),
					events.getOrDefault(rs.getLong("id"), List.of())))
			.list();
		OrderResponse b = h.base();
		// One status when every shipment agrees; otherwise the order is part-way (T29 refines this).
		String status = shipments.stream().map(OrderResponse.Shipment::status).distinct().count() == 1
				? shipments.get(0).status() : "IN_PROGRESS";
		return new OrderResponse(b.orderId(), b.placedAt(), status, b.contact(), b.address(), b.payment(), b.coupon(), shipments,
				new OrderResponse.Totals(h.mrpTotal(), h.itemsValue(), h.mrpTotal() - h.itemsValue(), h.couponDiscount(), h.delivery(), h.total()));
	}

	private static String blankToNull(String s) {
		return s == null || s.isBlank() ? null : s.trim();
	}
}
