package com.storefront.common.api;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The single error body returned by every endpoint (NFR-9): a stable machine-readable
 * {@code code}, a human-readable {@code message}, optional per-field problems and the
 * correlation id so a user report can be matched to the server log.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ApiError(
		String code,
		String message,
		String correlationId,
		Instant timestamp,
		List<FieldViolation> fieldErrors) {

	public record FieldViolation(String field, String message) {
	}

	public static ApiError of(String code, String message, String correlationId) {
		return new ApiError(code, message, correlationId, Instant.now(), List.of());
	}

	public static ApiError of(String code, String message, String correlationId, List<FieldViolation> fieldErrors) {
		return new ApiError(code, message, correlationId, Instant.now(), fieldErrors);
	}
}
