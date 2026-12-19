package com.storefront.common.api;

import org.springframework.http.HttpStatus;

/**
 * Thrown by business code to produce a specific HTTP status and error code,
 * for example 409 {@code INSUFFICIENT_STOCK} or 422 {@code RETURN_WINDOW_CLOSED}.
 */
public class ApiException extends RuntimeException {

	private final HttpStatus status;
	private final String code;

	public ApiException(HttpStatus status, String code, String message) {
		super(message);
		this.status = status;
		this.code = code;
	}

	public HttpStatus getStatus() {
		return status;
	}

	public String getCode() {
		return code;
	}
}
