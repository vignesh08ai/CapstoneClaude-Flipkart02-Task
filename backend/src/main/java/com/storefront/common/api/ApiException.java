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
	private final transient Object details;

	public ApiException(HttpStatus status, String code, String message) {
		this(status, code, message, new HttpHeaders());
	}

	public ApiException(HttpStatus status, String code, String message, HttpHeaders headers) {
		this(status, code, message, headers, null);
	}

	/** With structured facts the client can act on (sent as {@code details} in the error body). */
	public ApiException(HttpStatus status, String code, String message, Object details) {
		this(status, code, message, new HttpHeaders(), details);
	}

	private ApiException(HttpStatus status, String code, String message, HttpHeaders headers, Object details) {
		super(message);
		this.status = status;
		this.code = code;
		this.headers = headers;
		this.details = details;
	}

	public Object getDetails() {
		return details;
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
