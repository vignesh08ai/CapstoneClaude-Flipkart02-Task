package com.storefront.session;

import java.time.Instant;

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

	SessionController(GuestSessionService sessions, SessionCookies cookies) {
		this.sessions = sessions;
		this.cookies = cookies;
	}

	@GetMapping
	@Operation(summary = "Is there a session? Returns the CSRF token when there is one. Never creates a session.")
	ResponseEntity<SessionResponse> current(HttpServletRequest request) {
		return noStore(sessions.resolve(cookies.read(request))
			.map(s -> ResponseEntity.ok().body(SessionResponse.of(s)))
			.orElseGet(() -> ResponseEntity.ok().body(SessionResponse.inactive())));
	}

	@PostMapping
	@Operation(summary = "Start a session, or return the existing one. Sets the session cookie when a new one is created.")
	ResponseEntity<SessionResponse> start(HttpServletRequest request) {
		var existing = sessions.resolve(cookies.read(request));
		if (existing.isPresent()) {
			return noStore(ResponseEntity.ok().body(SessionResponse.of(existing.get())));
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

	/** The body holds the CSRF token, so it must never be cached by the browser or a proxy. */
	private static <T> ResponseEntity<T> noStore(ResponseEntity<T> response) {
		return ResponseEntity.status(response.getStatusCode())
			.headers(response.getHeaders())
			.cacheControl(CacheControl.noStore())
			.body(response.getBody());
	}
}
