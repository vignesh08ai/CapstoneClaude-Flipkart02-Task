package com.storefront.pricing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.storefront.testsupport.IntegrationTest;

/** The sample coupons (README): fixed, labelled as sample data, safe to load twice, each behaves as documented. */
@IntegrationTest
class CouponSeedRunnerIT {

	@Autowired
	JdbcClient jdbc;
	@Autowired
	CouponRepository coupons;

	@BeforeEach
	void clean() {
		jdbc.sql("DELETE FROM coupon").update();
	}

	@Test
	void loadsFiveSampleCouponsLabelledAsSampleDataAndASecondLoadChangesNothing() throws Exception {
		new CouponSeedRunner(jdbc).run(null);
		jdbc.sql("UPDATE coupon SET used_count = 7 WHERE code = 'SAVE10'").update();
		new CouponSeedRunner(jdbc).run(null);
		assertThat(jdbc.sql("SELECT count(*) FROM coupon").query(Long.class).single()).isEqualTo(5);
		assertThat(jdbc.sql("SELECT count(*) FROM coupon WHERE description LIKE 'SAMPLE DATA:%'").query(Long.class).single()).isEqualTo(5);
		assertThat(jdbc.sql("SELECT used_count FROM coupon WHERE code = 'SAVE10'").query(Integer.class).single())
			.as("a re-load never resets a used count").isEqualTo(7);
	}

	@Test
	void eachSampleCouponBehavesAsTheReadmeSays() throws Exception {
		new CouponSeedRunner(jdbc).run(null);
		Instant now = Instant.now();
		assertThat(CouponRules.check(coupons.findByCode("save10").orElseThrow(), 100, now)).isEmpty();
		assertThat(coupons.findByCode("SAVE10").orElseThrow().maxDiscountPaise()).isEqualTo(15_000L);
		assertThat(CouponRules.check(coupons.findByCode("FLAT100").orElseThrow(), 99_899, now)).contains(CouponProblem.MIN_ORDER_NOT_MET);
		assertThat(CouponRules.check(coupons.findByCode("FLAT100").orElseThrow(), 99_900, now)).isEmpty();
		assertThat(CouponRules.check(coupons.findByCode("OLDDEAL").orElseThrow(), 100, now)).contains(CouponProblem.EXPIRED);
		assertThat(CouponRules.check(coupons.findByCode("SOON50").orElseThrow(), 100, now)).contains(CouponProblem.NOT_YET_VALID);
		assertThat(CouponRules.check(coupons.findByCode("USEDUP").orElseThrow(), 100, now)).contains(CouponProblem.USAGE_LIMIT_REACHED);
	}
}
