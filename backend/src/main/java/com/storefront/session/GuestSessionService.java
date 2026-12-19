package com.storefront.session;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

@Service
public class GuestSessionService {

	/** A new session together with the raw token to put in the cookie. The token is not stored. */
	public record Created(GuestSession session, String token) {
	}

	/**
	 * A live session found for a cookie.
	 *
	 * @param renewed true when this visit extended the session's lifetime. The caller must then send
	 *        the cookie again, otherwise the browser would discard it at the original expiry while the
	 *        server still considers the session valid.
	 */
	public record Resolution(GuestSession session, boolean renewed) {
	}

	private final GuestSessionRepository repository;
	private final SessionProperties properties;
	private final Clock clock;

	GuestSessionService(GuestSessionRepository repository, SessionProperties properties, Clock clock) {
		this.repository = repository;
		this.properties = properties;
		this.clock = clock;
	}

	public Created create() {
		Instant now = clock.instant();
		Instant expires = now.plus(properties.ttl());
		String token = SessionTokens.generate();
		String csrf = SessionTokens.generate();
		UUID id = UUID.randomUUID();
		repository.insert(id, SessionTokens.hash(token), csrf, now, expires);
		return new Created(new GuestSession(id, csrf, expires), token);
	}

	/**
	 * Finds the live session for a cookie value. Returns empty for anything that is not a live
	 * session: malformed, unknown or expired. A visit renews the session, but writes to the
	 * database at most once per {@code touchInterval}.
	 */
	public Optional<Resolution> resolve(String token) {
		if (!SessionTokens.isWellFormed(token)) {
			return Optional.empty();
		}
		Instant now = clock.instant();
		Optional<GuestSessionRepository.Row> found = repository.findByTokenHash(SessionTokens.hash(token));
		if (found.isEmpty() || !found.get().expiresAt().isAfter(now)) {
			return Optional.empty();
		}

		GuestSessionRepository.Row row = found.get();
		if (!isDueForRenewal(row, now)) {
			return Optional.of(new Resolution(new GuestSession(row.id(), row.csrfToken(), row.expiresAt()), false));
		}
		Instant renewedExpiry = now.plus(properties.ttl());
		repository.touch(row.id(), now, renewedExpiry);
		return Optional.of(new Resolution(new GuestSession(row.id(), row.csrfToken(), renewedExpiry), true));
	}

	public void end(UUID sessionId) {
		repository.delete(sessionId);
	}

	/** Removes sessions that can no longer be used. Returns how many were removed. */
	public int deleteExpired() {
		return repository.deleteExpired(clock.instant());
	}

	private boolean isDueForRenewal(GuestSessionRepository.Row row, Instant now) {
		return row.lastSeenAt().plus(properties.touchInterval()).isBefore(now);
	}
}
