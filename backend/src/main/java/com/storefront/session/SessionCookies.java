package com.storefront.session;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/** Reads, writes and clears the session cookie. */
@Component
public class SessionCookies {

	private final SessionProperties properties;

	SessionCookies(SessionProperties properties) {
		this.properties = properties;
	}

	/** The raw cookie value, or null when the browser sent none. */
	public String read(HttpServletRequest request) {
		Cookie[] cookies = request.getCookies();
		if (cookies == null) {
			return null;
		}
		for (Cookie cookie : cookies) {
			if (properties.cookieName().equals(cookie.getName())) {
				return cookie.getValue();
			}
		}
		return null;
	}

	/**
	 * HttpOnly keeps scripts from reading it (so an XSS bug cannot steal the session); SameSite=Lax
	 * stops other sites from sending it on cross-site POSTs; Secure and the __Host- prefix keep it
	 * on HTTPS and tied to this exact host.
	 */
	public String create(String token) {
		return base(token).maxAge(properties.ttl()).build().toString();
	}

	public String clear() {
		return base("").maxAge(0).build().toString();
	}

	private ResponseCookie.ResponseCookieBuilder base(String value) {
		return ResponseCookie.from(properties.cookieName(), value)
			.httpOnly(true)
			.secure(properties.secureCookie())
			.sameSite("Lax")
			.path("/");
	}
}
