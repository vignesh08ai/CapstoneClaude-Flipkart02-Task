package com.storefront.pricing;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * All coupon SQL. Codes are matched without regard to case. Every statement that touches a cart is scoped
 * by the session id, so one guest can never reach another's coupon (NFR-8b). Nothing here changes the
 * usage count except {@link #consumeUse}, which is called only when an order is placed (T23, decision D-32).
 */
@Repository
public class CouponRepository {

	private static final String COLUMNS = """
			c.id, c.code, c.type, c.value, c.max_discount_paise, c.min_order_paise,
			c.valid_from, c.valid_to, c.usage_limit, c.used_count
			""";

	private final JdbcClient jdbc;

	CouponRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Optional<Coupon> findByCode(String code) {
		return jdbc.sql("SELECT " + COLUMNS + " FROM coupon c WHERE lower(c.code) = lower(:code)")
			.param("code", code)
			.query(CouponRepository::map)
			.optional();
	}

	/** The coupon applied to this session's cart, if any. */
	public Optional<Coupon> appliedTo(UUID sessionId) {
		return jdbc.sql("SELECT " + COLUMNS + " FROM cart ca JOIN coupon c ON c.id = ca.coupon_id WHERE ca.session_id = :sid")
			.param("sid", sessionId)
			.query(CouponRepository::map)
			.optional();
	}

	/** Puts the coupon on the cart, replacing any other (one per cart). Returns false when the session has no cart. */
	public boolean apply(UUID sessionId, long couponId) {
		return jdbc.sql("UPDATE cart SET coupon_id = :cid, updated_at = now() WHERE session_id = :sid")
			.param("cid", couponId)
			.param("sid", sessionId)
			.update() > 0;
	}

	/** Takes the coupon off the cart. Succeeds when there is none. */
	public void remove(UUID sessionId) {
		jdbc.sql("UPDATE cart SET coupon_id = NULL, updated_at = now() WHERE session_id = :sid AND coupon_id IS NOT NULL")
			.param("sid", sessionId)
			.update();
	}

	/**
	 * Uses up one use of the coupon, in one conditional statement (decision D-32): the row is changed only while
	 * the limit has not been reached, so orders placed at the same moment can never pass the usage limit. Returns
	 * false when no use was left. Runs in the caller's transaction (the order), so a failed order gives the use back.
	 */
	public boolean consumeUse(long couponId) {
		return jdbc.sql("""
				UPDATE coupon SET used_count = used_count + 1
				WHERE id = :id AND (usage_limit IS NULL OR used_count < usage_limit)
				""")
			.param("id", couponId)
			.update() > 0;
	}

	private static Coupon map(ResultSet rs, int row) throws SQLException {
		return new Coupon(rs.getLong("id"), rs.getString("code"), CouponType.valueOf(rs.getString("type")),
				rs.getLong("value"), rs.getObject("max_discount_paise", Long.class), rs.getLong("min_order_paise"),
				rs.getTimestamp("valid_from").toInstant(), rs.getTimestamp("valid_to").toInstant(),
				rs.getObject("usage_limit", Integer.class), rs.getInt("used_count"));
	}
}
