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
	 * session: malformed, unknown or expired. A valid visit renews the session, but writes to the
	 * database at most once per {@code touchInterval}.
	 */
	public Optional<GuestSession> resolve(String token) {
		if (!SessionTokens.isWellFormed(token)) {
			return Optional.empty();
		}
		Instant now = clock.instant();
		return repository.findByTokenHash(SessionTokens.hash(token))
			.filter(row -> row.expiresAt().isAfter(now))
			.map(row -> {
				Instant expires = row.expiresAt();
				if (row.lastSeenAt().plus(properties.touchInterval()).isBefore(now)) {
					expires = now.plus(properties.ttl());
					repository.touch(row.id(), now, expires);
				}
				return new GuestSession(row.id(), row.csrfToken(), expires);
			});
	}

	public void end(UUID sessionId) {
		repository.delete(sessionId);
	}

	/** Removes sessions that can no longer be used. Returns how many were removed. */
	public int deleteExpired() {
		return repository.deleteExpired(clock.instant());
	}
}
