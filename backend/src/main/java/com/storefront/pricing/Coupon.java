package com.storefront.pricing;

import java.time.Instant;

/**
 * A coupon as stored (table {@code coupon}). Amounts are paise. {@code value} is a whole percent for
 * {@link CouponType#PERCENT} and paise for {@link CouponType#FLAT}. {@code maxDiscountPaise} and
 * {@code usageLimit} are null when there is no cap or no limit.
 */
public record Coupon(
		long id,
		String code,
		CouponType type,
		long value,
		Long maxDiscountPaise,
		long minOrderPaise,
		Instant validFrom,
		Instant validTo,
		Integer usageLimit,
		int usedCount) {

	public Pricing.CouponTerms terms() {
		return new Pricing.CouponTerms(type, value, maxDiscountPaise);
	}
}
