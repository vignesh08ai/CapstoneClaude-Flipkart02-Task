package com.storefront.common.idempotency;

import java.util.regex.Pattern;

import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import com.storefront.common.api.ApiException;

/** Reads and validates the {@code Idempotency-Key} header for {@link IdempotencyKey} parameters. */
public class IdempotencyKeyResolver implements HandlerMethodArgumentResolver {

	// 16 to 64 URL-safe characters: long enough to be unguessable, short enough to index.
	private static final Pattern VALID = Pattern.compile("[A-Za-z0-9_-]{16,64}");

	@Override
	public boolean supportsParameter(MethodParameter parameter) {
		return IdempotencyKey.class.equals(parameter.getParameterType());
	}

	@Override
	public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
			NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
		String header = webRequest.getHeader(IdempotencyKey.HEADER);
		if (header == null || header.isBlank()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_REQUIRED",
					"The Idempotency-Key header is required for this request");
		}
		if (!VALID.matcher(header).matches()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_INVALID",
					"The Idempotency-Key header must be 16 to 64 characters: letters, digits, '-' or '_'");
		}
		return new IdempotencyKey(header);
	}
}
