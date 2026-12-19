package com.storefront.common.idempotency;

/**
 * The validated value of the {@code Idempotency-Key} request header (FR-3.6).
 * Controllers that must be safe to retry declare a parameter of this type; a missing or
 * malformed header is rejected before the controller runs.
 */
public record IdempotencyKey(String value) {

	public static final String HEADER = "Idempotency-Key";
}
