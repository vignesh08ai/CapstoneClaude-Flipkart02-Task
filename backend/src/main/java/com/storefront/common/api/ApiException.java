package com.storefront.common.api;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

/**
 * Thrown by business code to produce a specific HTTP status and error code,
 * for example 409 {@code INSUFFICIENT_STOCK} or 422 {@code RETURN_WINDOW_CLOSED}.
 * It can carry response headers that the status requires, such as {@code Retry-After} on a 429.
 */
public class ApiException extends RuntimeException {

	private final HttpStatus status;
	private final String code;
	private final HttpHeaders headers;

	public ApiException(HttpStatus status, String code, String message) {
		this(status, code, message, new HttpHeaders());
	}

	public ApiException(HttpStatus status, String code, String message, HttpHeaders headers) {
		super(message);
		this.status = status;
		this.code = code;
		this.headers = headers;
	}

	public HttpStatus getStatus() {
		return status;
	}

	public String getCode() {
		return code;
	}

	public HttpHeaders getHeaders() {
		return headers;
	}
}
