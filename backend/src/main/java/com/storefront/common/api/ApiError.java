package com.storefront.common.api;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The single error body returned by every endpoint (NFR-9): a stable machine-readable
 * {@code code}, a human-readable {@code message}, optional per-field problems and the
 * correlation id so a user report can be matched to the server log. {@code details} is present only for a few
 * business refusals that give the client structured facts to act on (for example the stock left per cart line).
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ApiError(
		String code,
		String message,
		String correlationId,
		Instant timestamp,
		List<FieldViolation> fieldErrors,
		Object details) {

	public record FieldViolation(String field, String message) {
	}

	public static ApiError of(String code, String message, String correlationId) {
		return new ApiError(code, message, correlationId, Instant.now(), List.of(), null);
	}

	/** An error that also carries structured facts for the client, for example which cart lines were short of stock. */
	public static ApiError of(String code, String message, String correlationId, Object details) {
		return new ApiError(code, message, correlationId, Instant.now(), List.of(), details);
	}

	public static ApiError of(String code, String message, String correlationId, List<FieldViolation> fieldErrors) {
		return new ApiError(code, message, correlationId, Instant.now(), fieldErrors, null);
	}
}
