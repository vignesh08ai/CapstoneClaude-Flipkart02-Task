package com.storefront.pricing;

import org.springframework.http.HttpStatus;

/**
 * Why a coupon cannot be used, each with a stable code, a plain message and the HTTP status used when the
 * guest tries to apply it (FR-2.6). The messages are in English; the web interface has its own wording
 * for each code in both languages.
 */
public enum CouponProblem {
	NOT_FOUND(HttpStatus.NOT_FOUND, "COUPON_NOT_FOUND", "This coupon code was not found. Check the code and try again."),
	NOT_YET_VALID(HttpStatus.UNPROCESSABLE_ENTITY, "COUPON_NOT_YET_VALID", "This coupon cannot be used yet. It is not valid until a later date."),
	EXPIRED(HttpStatus.UNPROCESSABLE_ENTITY, "COUPON_EXPIRED", "This coupon has expired."),
	MIN_ORDER_NOT_MET(HttpStatus.UNPROCESSABLE_ENTITY, "COUPON_MIN_ORDER_NOT_MET",
			"Your items are below the minimum order value for this coupon."),
	USAGE_LIMIT_REACHED(HttpStatus.UNPROCESSABLE_ENTITY, "COUPON_USAGE_LIMIT_REACHED",
			"This coupon has been used the maximum number of times.");

	private final HttpStatus status;
	private final String code;
	private final String message;

	CouponProblem(HttpStatus status, String code, String message) {
		this.status = status;
		this.code = code;
		this.message = message;
	}

	public HttpStatus status() {
		return status;
	}

	public String code() {
		return code;
	}

	public String message() {
		return message;
	}
}
