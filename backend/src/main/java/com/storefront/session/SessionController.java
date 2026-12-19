package com.storefront.session;

import java.time.Instant;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonInclude;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.storefront.common.api.ApiException;
import com.storefront.common.ratelimit.FixedWindowRateLimiter;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * The guest session (decision D-17): there are no accounts. The browser asks for a session the first
 * time it needs one (adding to the cart, checking out) and the server answers with a cookie.
 */
@RestController
@RequestMapping("/api/v1/session")
@Tag(name = "Session")
class SessionController {

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record SessionResponse(boolean active, String csrfToken, Instant expiresAt) {

		static SessionResponse inactive() {
			return new SessionResponse(false, null, null);
		}

		static SessionResponse of(GuestSession s) {
			return new SessionResponse(true, s.csrfToken(), s.expiresAt());
		}
	}

	private final GuestSessionService sessions;
	private final SessionCookies cookies;
	private final FixedWindowRateLimiter creationLimiter;

	SessionController(GuestSessionService sessions, SessionCookies cookies,
			FixedWindowRateLimiter sessionCreateLimiter) {
		this.sessions = sessions;
		this.cookies = cookies;
		this.creationLimiter = sessionCreateLimiter;
	}

	@GetMapping
	@Operation(summary = "Is there a session? Returns the CSRF token when there is one. Never creates a session.")
	ResponseEntity<SessionResponse> current(HttpServletRequest request) {
		String token = cookies.read(request);
		Optional<GuestSessionService.Resolution> found = sessions.resolve(token);
		if (found.isPresent()) {
			return existing(found.get(), token);
		}
		ResponseEntity.BodyBuilder response = ResponseEntity.ok();
		if (token != null) {
			// The browser still holds a cookie for a session that is gone: tell it to drop it.
			response.header(HttpHeaders.SET_COOKIE, cookies.clear());
		}
		return noStore(response.body(SessionResponse.inactive()));
	}

	@PostMapping
	@Operation(summary = "Start a session, or return the existing one. Sets the session cookie when a new one is created.")
	ResponseEntity<SessionResponse> start(HttpServletRequest request) {
		String token = cookies.read(request);
		Optional<GuestSessionService.Resolution> found = sessions.resolve(token);
		if (found.isPresent()) {
			return existing(found.get(), token);
		}

		FixedWindowRateLimiter.Decision decision = creationLimiter.tryAcquire(request.getRemoteAddr());
		if (!decision.allowed()) {
			HttpHeaders headers = new HttpHeaders();
			headers.set(HttpHeaders.RETRY_AFTER, String.valueOf(decision.retryAfterSeconds()));
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
					"Too many sessions were started from this address. Please wait and try again.", headers);
		}

		GuestSessionService.Created created = sessions.create();
		return noStore(ResponseEntity.status(HttpStatus.CREATED)
			.header(HttpHeaders.SET_COOKIE, cookies.create(created.token()))
			.body(SessionResponse.of(created.session())));
	}

	@DeleteMapping
	@Operation(summary = "End the session and forget this browser. Requires the X-CSRF-Token header.")
	ResponseEntity<Void> end(GuestSession session) {
		sessions.end(session.id());
		return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookies.clear()).build();
	}

	/** A live session. If this visit renewed it, the cookie is sent again so the browser keeps it as long as the server does. */
	private ResponseEntity<SessionResponse> existing(GuestSessionService.Resolution resolution, String token) {
		ResponseEntity.BodyBuilder response = ResponseEntity.ok();
		if (resolution.renewed()) {
			response.header(HttpHeaders.SET_COOKIE, cookies.create(token));
		}
		return noStore(response.body(SessionResponse.of(resolution.session())));
	}

	/** The body holds the CSRF token, so it must never be cached by the browser or a proxy. */
	private static <T> ResponseEntity<T> noStore(ResponseEntity<T> response) {
		return ResponseEntity.status(response.getStatusCode())
			.headers(response.getHeaders())
			.cacheControl(CacheControl.noStore())
			.body(response.getBody());
	}
}
