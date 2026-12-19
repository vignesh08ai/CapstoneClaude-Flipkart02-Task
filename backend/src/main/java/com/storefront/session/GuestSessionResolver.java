package com.storefront.session;

import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import com.storefront.common.api.ApiException;

/**
 * Supplies the {@link GuestSession} controller parameter and enforces the two rules every
 * session-protected endpoint shares:
 * <ol>
 * <li>a valid session cookie, otherwise 401 {@code SESSION_REQUIRED};</li>
 * <li>for any method that changes data, an {@code X-CSRF-Token} header equal to the session's
 * token, otherwise 403 {@code CSRF_INVALID}. A malicious site can make the browser send the
 * cookie but cannot read the token, so it cannot forge this header.</li>
 * </ol>
 * When a visit renews the session, the cookie is sent again so the browser's copy lasts as long as the server's.
 */
public class GuestSessionResolver implements HandlerMethodArgumentResolver {

	public static final String CSRF_HEADER = "X-CSRF-Token";

	private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

	private final GuestSessionService sessions;
	private final SessionCookies cookies;

	public GuestSessionResolver(GuestSessionService sessions, SessionCookies cookies) {
		this.sessions = sessions;
		this.cookies = cookies;
	}

	@Override
	public boolean supportsParameter(MethodParameter parameter) {
		return GuestSession.class.equals(parameter.getParameterType());
	}

	@Override
	public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
			NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
		HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
		String token = cookies.read(request);
		GuestSessionService.Resolution resolution = sessions.resolve(token).orElseThrow(this::sessionRequired);
		GuestSession session = resolution.session();

		if (!SAFE_METHODS.contains(request.getMethod())
				&& !SessionTokens.constantTimeEquals(session.csrfToken(), request.getHeader(CSRF_HEADER))) {
			throw new ApiException(HttpStatus.FORBIDDEN, "CSRF_INVALID",
					"The X-CSRF-Token header is missing or does not match the session.");
		}

		if (resolution.renewed()) {
			webRequest.getNativeResponse(HttpServletResponse.class)
				.addHeader(HttpHeaders.SET_COOKIE, cookies.create(token));
		}
		return session;
	}

	private ApiException sessionRequired() {
		HttpHeaders headers = new HttpHeaders();
		// A 401 must say how to authenticate (RFC 9110). Here the credential is the session cookie.
		headers.set(HttpHeaders.WWW_AUTHENTICATE, "Session realm=\"storefront\"");
		return new ApiException(HttpStatus.UNAUTHORIZED, "SESSION_REQUIRED",
				"A session is required. Create one with POST /api/v1/session.", headers);
	}
}
