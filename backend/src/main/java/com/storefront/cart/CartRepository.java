package com.storefront.cart;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.storefront.cart.CartResponse.StockIssue;

/** All cart SQL. Every statement is scoped by the session id, so one guest can never reach another's lines (NFR-8b). */
@Repository
class CartRepository {

	/** What a failed write needs to know to give the right error. */
	record Facts(boolean variantExists, int available, int currentQuantity, boolean lineExists) {
	}

	/** One cart line as stored, with its seller, before pricing. */
	record Row(long variantId, long productId, String title, String sku, String size, String colour, String imageUrl,
			String imageAlt, long unitPricePaise, long mrpPaise, int quantity, long sellerId, String sellerName,
			int maxQuantity, StockIssue stockIssue, int availableStock, int returnWindowDays) {
	}

	private final JdbcClient jdbc;

	CartRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	List<Row> lines(UUID sessionId, String lang, int maxPerLine) {
		return jdbc.sql("""
				SELECT ci.variant_id, p.id AS product_id, COALESCE(t.title, p.title) AS title,
				       v.sku, v.size, v.colour, v.price_paise, v.mrp_paise, ci.quantity,
				       COALESCE(i.available, 0) AS available,
				       img.url AS image_url, img.alt AS image_alt, p.seller_id, s.name AS seller_name,
				       cat.return_window_days
				FROM cart_item ci
				JOIN variant v ON v.id = ci.variant_id
				JOIN product p ON p.id = v.product_id
				JOIN seller s ON s.id = p.seller_id
				JOIN category cat ON cat.id = p.category_id
				LEFT JOIN inventory i ON i.variant_id = v.id
				LEFT JOIN product_translation t ON t.product_id = p.id AND t.locale = :lang
				LEFT JOIN LATERAL (
				    SELECT pi.url, pi.alt FROM product_image pi
				    WHERE pi.product_id = p.id AND (pi.variant_id IS NULL OR pi.variant_id = v.id)
				    ORDER BY (pi.variant_id IS DISTINCT FROM v.id), pi.position, pi.id
				    LIMIT 1
				) img ON true
				WHERE ci.session_id = :sid
				ORDER BY ci.added_at, ci.variant_id
				""")
			.param("sid", sessionId)
			.param("lang", lang)
			.query((rs, n) -> {
				int available = rs.getInt("available");
				int quantity = rs.getInt("quantity");
				long price = rs.getLong("price_paise");
				StockIssue issue = available == 0 ? StockIssue.OUT_OF_STOCK : quantity > available ? StockIssue.REDUCED : null;
				return new Row(rs.getLong("variant_id"), rs.getLong("product_id"), rs.getString("title"),
						rs.getString("sku"), rs.getString("size"), rs.getString("colour"), rs.getString("image_url"),
						rs.getString("image_alt"), price, rs.getLong("mrp_paise"), quantity, rs.getLong("seller_id"),
						rs.getString("seller_name"), Math.min(available, maxPerLine), issue, available,
						rs.getInt("return_window_days"));
			})
			.list();
	}

	/** Locks the session's cart row until the transaction ends, so two placements from one cart queue up. Returns false when there is no cart. */
	boolean lockCart(UUID sessionId) {
		return !jdbc.sql("SELECT 1 FROM cart WHERE session_id = :sid FOR UPDATE")
			.param("sid", sessionId)
			.query(Integer.class)
			.list()
			.isEmpty();
	}

	/** Lowers a line to the stock that is left (never raises it), or removes it when nothing is left (FR-3.4). */
	void fitLineToStock(UUID sessionId, long variantId, int available) {
		if (available <= 0) {
			removeLine(sessionId, variantId);
			return;
		}
		jdbc.sql("UPDATE cart_item SET quantity = LEAST(quantity, :avail), updated_at = now() WHERE session_id = :sid AND variant_id = :vid")
			.param("avail", available)
			.param("sid", sessionId)
			.param("vid", variantId)
			.update();
	}

	void ensureCart(UUID sessionId) {
		jdbc.sql("INSERT INTO cart (session_id) VALUES (:sid) ON CONFLICT (session_id) DO NOTHING")
			.param("sid", sessionId)
			.update();
	}

	int lineCount(UUID sessionId) {
		return jdbc.sql("SELECT count(*) FROM cart_item WHERE session_id = :sid")
			.param("sid", sessionId)
			.query(Integer.class)
			.single();
	}

	/**
	 * Adds {@code quantity} to the line, creating it if needed, in one statement. The new total must stay
	 * within stock and the per-line limit; otherwise nothing changes and 0 is returned. Two concurrent adds
	 * to the same line queue on the row lock and the second re-checks against the first's result, so the
	 * limits can never be passed by racing requests.
	 */
	int addOrIncrease(UUID sessionId, long variantId, int quantity, int maxPerLine) {
		return jdbc.sql("""
				INSERT INTO cart_item (session_id, variant_id, quantity)
				SELECT :sid, v.id, :qty
				FROM variant v JOIN inventory i ON i.variant_id = v.id
				WHERE v.id = :vid AND :qty <= i.available AND :qty <= :max
				ON CONFLICT (session_id, variant_id) DO UPDATE
				    SET quantity = cart_item.quantity + EXCLUDED.quantity, updated_at = now()
				    WHERE cart_item.quantity + EXCLUDED.quantity <= :max
				      AND cart_item.quantity + EXCLUDED.quantity <=
				          (SELECT i2.available FROM inventory i2 WHERE i2.variant_id = EXCLUDED.variant_id)
				""")
			.param("sid", sessionId)
			.param("vid", variantId)
			.param("qty", quantity)
			.param("max", maxPerLine)
			.update();
	}

	/** Sets the line to exactly {@code quantity} if the line exists and the quantity is within stock and the limit. */
	int setQuantity(UUID sessionId, long variantId, int quantity, int maxPerLine) {
		return jdbc.sql("""
				UPDATE cart_item ci SET quantity = :qty, updated_at = now()
				WHERE ci.session_id = :sid AND ci.variant_id = :vid
				  AND :qty <= :max
				  AND :qty <= COALESCE((SELECT i.available FROM inventory i WHERE i.variant_id = ci.variant_id), 0)
				""")
			.param("sid", sessionId)
			.param("vid", variantId)
			.param("qty", quantity)
			.param("max", maxPerLine)
			.update();
	}

	void touch(UUID sessionId) {
		jdbc.sql("UPDATE cart SET updated_at = now() WHERE session_id = :sid").param("sid", sessionId).update();
	}

	Optional<Facts> facts(UUID sessionId, long variantId) {
		return jdbc.sql("""
				SELECT COALESCE(i.available, 0) AS available, ci.quantity
				FROM variant v
				LEFT JOIN inventory i ON i.variant_id = v.id
				LEFT JOIN cart_item ci ON ci.variant_id = v.id AND ci.session_id = :sid
				WHERE v.id = :vid
				""")
			.param("sid", sessionId)
			.param("vid", variantId)
			.query((rs, n) -> {
				Integer quantity = rs.getObject("quantity", Integer.class);
				return new Facts(true, rs.getInt("available"), quantity == null ? 0 : quantity, quantity != null);
			})
			.optional();
	}

	void removeLine(UUID sessionId, long variantId) {
		jdbc.sql("DELETE FROM cart_item WHERE session_id = :sid AND variant_id = :vid")
			.param("sid", sessionId)
			.param("vid", variantId)
			.update();
	}

	void clear(UUID sessionId) {
		jdbc.sql("DELETE FROM cart WHERE session_id = :sid").param("sid", sessionId).update();
	}
}
