package com.storefront.common.api;

import java.util.ArrayList;
import java.util.List;

import jakarta.validation.ConstraintViolationException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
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
			.headers(ex.getHeaders())
			.body(ex.getDetails() == null ? ApiError.of(ex.getCode(), ex.getMessage(), CorrelationIdFilter.current())
					: ApiError.of(ex.getCode(), ex.getMessage(), CorrelationIdFilter.current(), ex.getDetails()));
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

	/**
	 * A database rule was broken (duplicate key, foreign key, check constraint), typically because
	 * of a concurrent change. The client gets a plain conflict; the details stay in the log.
	 */
	@ExceptionHandler(DataIntegrityViolationException.class)
	ResponseEntity<ApiError> handleIntegrity(DataIntegrityViolationException ex) {
		// Only the SQL state is logged: the database's message can quote the whole failing row, personal data included (NFR-8c).
		Throwable cause = ex.getMostSpecificCause();
		log.warn("Data integrity violation (SQL state {})", cause instanceof java.sql.SQLException sql ? sql.getSQLState() : "unknown");
		return ResponseEntity.status(HttpStatus.CONFLICT)
			.body(ApiError.of("CONFLICT", "The request conflicts with the current state of the data. Please try again.",
					CorrelationIdFilter.current()));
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
			.map(e -> new ApiError.FieldViolation(e.getField(), messageFor(e, ex)))
			.toList();
		return validationFailed(fields, headers, status);
	}

	/**
	 * The text for one invalid field. A value that could not be converted (for example "abc" for a page
	 * number) would otherwise produce Spring's message, which names Java classes such as
	 * {@code java.util.List}. Clients get a plain description instead; the Java detail stays out of the response.
	 */
	private static String messageFor(FieldError error, MethodArgumentNotValidException ex) {
		if (!error.isBindingFailure()) {
			return error.getDefaultMessage();
		}
		Class<?> type = ex.getBindingResult().getFieldType(error.getField());
		if (type == null) {
			return "has an invalid value";
		}
		if (Number.class.isAssignableFrom(type) || type.isPrimitive() && type != boolean.class) {
			boolean whole = Integer.class.equals(type) || Long.class.equals(type) || Short.class.equals(type) || type == int.class || type == long.class;
			return whole ? "must be a whole number" : "must be a number";
		}
		if (Boolean.class.equals(type) || type == boolean.class) {
			return "must be true or false";
		}
		return "has an invalid value";
	}

	/** Constraint annotations directly on controller parameters, for example {@code @Pattern String lang}. */
	@Override
	protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		List<ApiError.FieldViolation> fields = new ArrayList<>();
		ex.getParameterValidationResults().forEach(result -> {
			if (result instanceof ParameterErrors errors && !errors.getFieldErrors().isEmpty()) {
				// A body checked field by field: name the exact field, for example address.pin, so a form can mark it.
				errors.getFieldErrors().forEach(e -> fields.add(new ApiError.FieldViolation(e.getField(), e.getDefaultMessage())));
				return;
			}
			String name = result.getMethodParameter().getParameterName();
			result.getResolvableErrors()
				.forEach(error -> fields.add(new ApiError.FieldViolation(name == null ? "parameter" : name,
						error.getDefaultMessage())));
		});
		return validationFailed(fields, headers, status);
	}

	/** Covers every other framework exception (404, 405, 415, malformed JSON, ...). */
	@Override
	protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
			HttpStatusCode statusCode, WebRequest request) {
		HttpStatus status = HttpStatus.resolve(statusCode.value());
		// The enum name (NOT_FOUND, BAD_REQUEST, ...) is a stable code that does not depend on the server's language settings.
		String code = status != null ? status.name() : "HTTP_" + statusCode.value();
		String message = status != null ? status.getReasonPhrase() : "Error";
		return ResponseEntity.status(statusCode)
			.headers(headers)
			.body(ApiError.of(code, message, CorrelationIdFilter.current()));
	}

	private static ResponseEntity<Object> validationFailed(List<ApiError.FieldViolation> fields, HttpHeaders headers,
			HttpStatusCode status) {
		ApiError body = ApiError.of("VALIDATION_FAILED", "Request validation failed", CorrelationIdFilter.current(),
				fields);
		return ResponseEntity.status(status).headers(headers).body(body);
	}
}
