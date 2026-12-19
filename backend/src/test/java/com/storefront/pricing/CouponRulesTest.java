package com.storefront.pricing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;

/** Whether a coupon may be used now (FR-2.6): each rejection reason and its boundaries. */
class CouponRulesTest {

	private static final Instant FROM = Instant.parse("2026-01-01T00:00:00Z");
	private static final Instant TO = Instant.parse("2026-12-31T00:00:00Z");
	private static final Instant NOW = Instant.parse("2026-06-01T10:00:00Z");

	private static Coupon coupon(long minOrder, Integer limit, int used) {
		return new Coupon(1, "X", CouponType.FLAT, 1000, null, minOrder, FROM, TO, limit, used);
	}

	@Test
	void aCouponInsideItsWindowAboveItsMinimumAndWithUsesLeftIsAccepted() {
		assertThat(CouponRules.check(coupon(30_000, 5, 4), 30_000, NOW)).isEmpty();
		assertThat(CouponRules.check(coupon(0, null, 1_000_000), 0, NOW)).as("no limit, no minimum").isEmpty();
	}

	@Test
	void theWindowIsHalfOpenFromIncludedUntilExcluded() {
		assertThat(CouponRules.check(coupon(0, null, 0), 100, FROM.minusMillis(1))).contains(CouponProblem.NOT_YET_VALID);
		assertThat(CouponRules.check(coupon(0, null, 0), 100, FROM)).isEmpty();
		assertThat(CouponRules.check(coupon(0, null, 0), 100, TO.minusMillis(1))).isEmpty();
		assertThat(CouponRules.check(coupon(0, null, 0), 100, TO)).contains(CouponProblem.EXPIRED);
	}

	@Test
	void theMinimumOrderValueIsInclusive() {
		assertThat(CouponRules.check(coupon(30_000, null, 0), 29_999, NOW)).contains(CouponProblem.MIN_ORDER_NOT_MET);
		assertThat(CouponRules.check(coupon(30_000, null, 0), 30_000, NOW)).isEmpty();
	}

	@Test
	void theUsageLimitIsReachedWhenTheCountEqualsIt() {
		assertThat(CouponRules.check(coupon(0, 5, 5), 100, NOW)).contains(CouponProblem.USAGE_LIMIT_REACHED);
		assertThat(CouponRules.check(coupon(0, 5, 6), 100, NOW)).contains(CouponProblem.USAGE_LIMIT_REACHED);
		assertThat(CouponRules.check(coupon(0, 5, 4), 100, NOW)).isEmpty();
	}

	@Test
	void whenSeveralThingsAreWrongTheWindowIsReportedFirstThenUsageThenMinimum() {
		assertThat(CouponRules.check(coupon(30_000, 1, 1), 0, TO.plusSeconds(1))).contains(CouponProblem.EXPIRED);
		assertThat(CouponRules.check(coupon(30_000, 1, 1), 0, FROM.minusSeconds(1))).contains(CouponProblem.NOT_YET_VALID);
		assertThat(CouponRules.check(coupon(30_000, 1, 1), 0, NOW)).contains(CouponProblem.USAGE_LIMIT_REACHED);
	}

	@Test
	void everyProblemHasAStableCodeAMessageAndAStatus() {
		for (CouponProblem p : CouponProblem.values()) {
			assertThat(p.code()).startsWith("COUPON_");
			assertThat(p.message()).isNotBlank();
			assertThat(p.status().value()).isIn(404, 422);
		}
		assertThat(CouponProblem.NOT_FOUND.status().value()).isEqualTo(404);
	}

	@Test
	void aCouponExposesItsTermsForPricing() {
		Coupon c = new Coupon(9, "P", CouponType.PERCENT, 10, 15_000L, 0, FROM, TO, null, 0);
		assertThat(c.terms()).isEqualTo(new Pricing.CouponTerms(CouponType.PERCENT, 10, 15_000L));
	}
}
