package com.storefront.common.api;

import java.util.List;

import jakarta.validation.ConstraintViolationException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Maps every failure to {@link ApiError}. Unexpected errors return a generic 500 and never
 * leak exception text, stack traces or SQL to the client (NFR-8).
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	@ExceptionHandler(ApiException.class)
	ResponseEntity<ApiError> handleApi(ApiException ex) {
		return ResponseEntity.status(ex.getStatus())
			.body(ApiError.of(ex.getCode(), ex.getMessage(), CorrelationIdFilter.current()));
	}

	@ExceptionHandler(ConstraintViolationException.class)
	ResponseEntity<ApiError> handleConstraint(ConstraintViolationException ex) {
		List<ApiError.FieldViolation> fields = ex.getConstraintViolations()
			.stream()
			.map(v -> new ApiError.FieldViolation(v.getPropertyPath().toString(), v.getMessage()))
			.toList();
		return ResponseEntity.badRequest()
			.body(ApiError.of("VALIDATION_FAILED", "Request validation failed", CorrelationIdFilter.current(), fields));
	}

	@ExceptionHandler(Exception.class)
	ResponseEntity<ApiError> handleUnexpected(Exception ex) {
		log.error("Unhandled exception", ex);
		return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
			.body(ApiError.of("INTERNAL_ERROR", "Something went wrong. Quote the correlation id if you contact support.",
					CorrelationIdFilter.current()));
	}

	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		List<ApiError.FieldViolation> fields = ex.getBindingResult()
			.getFieldErrors()
			.stream()
			.map(e -> new ApiError.FieldViolation(e.getField(), e.getDefaultMessage()))
			.toList();
		ApiError body = ApiError.of("VALIDATION_FAILED", "Request validation failed", CorrelationIdFilter.current(),
				fields);
		return ResponseEntity.status(status).headers(headers).body(body);
	}

	/** Covers every other framework exception (404, 405, 415, malformed JSON, ...). */
	@Override
	protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
			HttpStatusCode statusCode, WebRequest request) {
		HttpStatus status = HttpStatus.resolve(statusCode.value());
		String reason = status != null ? status.getReasonPhrase() : "Error";
		String code = reason.toUpperCase().replace(' ', '_');
		ApiError error = ApiError.of(code, reason, CorrelationIdFilter.current());
		return ResponseEntity.status(statusCode).headers(headers).body(error);
	}
}
