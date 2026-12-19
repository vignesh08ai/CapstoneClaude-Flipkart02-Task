package com.storefront.pricing;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Adds a few SAMPLE coupons on startup when {@code storefront.seed.enabled=true}, the same switch as the
 * sample catalogue. They are fixed, so every environment gets the same ones, and each description says it is
 * sample data. A code that already exists is left alone (so re-starting never resets a used count). Never
 * enable this in production.
 */
@Component
@ConditionalOnProperty(name = "storefront.seed.enabled", havingValue = "true")
class CouponSeedRunner implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(CouponSeedRunner.class);

	/** code, description, type, value, cap, minimum order, valid from, valid to, usage limit, used count. */
	private static final String SQL = """
			INSERT INTO coupon (code, description, type, value, max_discount_paise, min_order_paise, valid_from, valid_to, usage_limit, used_count)
			VALUES
			 ('SAVE10',   'SAMPLE DATA: 10% off, at most Rs 150 off, no minimum',        'PERCENT', 10, 15000, 0,     '2026-01-01T00:00:00Z', '2099-12-31T00:00:00Z', NULL, 0),
			 ('FLAT100',  'SAMPLE DATA: Rs 100 off orders of Rs 999 or more',            'FLAT',    10000, NULL, 99900, '2026-01-01T00:00:00Z', '2099-12-31T00:00:00Z', NULL, 0),
			 ('OLDDEAL',  'SAMPLE DATA: expired coupon, for testing the expired message', 'PERCENT', 20, NULL, 0,     '2025-01-01T00:00:00Z', '2025-12-31T00:00:00Z', NULL, 0),
			 ('SOON50',   'SAMPLE DATA: not valid yet, for testing the not-yet-valid message', 'PERCENT', 50, NULL, 0, '2099-01-01T00:00:00Z', '2099-12-31T00:00:00Z', NULL, 0),
			 ('USEDUP',   'SAMPLE DATA: usage limit reached, for testing that message',  'FLAT',    5000, NULL, 0,     '2026-01-01T00:00:00Z', '2099-12-31T00:00:00Z', 100, 100)
			ON CONFLICT DO NOTHING
			""";

	private final JdbcClient jdbc;

	CouponSeedRunner(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public void run(ApplicationArguments args) {
		int added = jdbc.sql(SQL).update();
		log.info("Sample coupons: {} added (SAVE10, FLAT100, OLDDEAL, SOON50, USEDUP)", added);
	}
}
