package com.storefront.pricing;

import java.time.Instant;
import java.util.Optional;

/**
 * Whether a coupon may be used right now for a cart (FR-2.6). Pure: the caller supplies the time and the
 * items value. The same check runs when a coupon is applied, on every read of the cart, and (T23) again
 * when an order is placed, so a coupon that stops being valid is never silently charged.
 *
 * <p>The validity window is half open: valid from {@code validFrom} (included) until {@code validTo}
 * (excluded). The minimum order value is compared with the items value after product discounts and before
 * delivery (decision D-31).
 */
public final class CouponRules {

	private CouponRules() {
	}

	/** The first reason the coupon cannot be used, or empty when it can. */
	public static Optional<CouponProblem> check(Coupon coupon, long itemsValuePaise, Instant now) {
		if (now.isBefore(coupon.validFrom())) {
			return Optional.of(CouponProblem.NOT_YET_VALID);
		}
		if (!now.isBefore(coupon.validTo())) {
			return Optional.of(CouponProblem.EXPIRED);
		}
		if (coupon.usageLimit() != null && coupon.usedCount() >= coupon.usageLimit()) {
			return Optional.of(CouponProblem.USAGE_LIMIT_REACHED);
		}
		if (itemsValuePaise < coupon.minOrderPaise()) {
			return Optional.of(CouponProblem.MIN_ORDER_NOT_MET);
		}
		return Optional.empty();
	}
}
