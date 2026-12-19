package com.storefront.session;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class GuestSessionRepository {

	/** A stored session including the bookkeeping the service needs to decide on expiry and renewal. */
	record Row(UUID id, String csrfToken, Instant lastSeenAt, Instant expiresAt) {
	}

	private final JdbcClient jdbc;

	GuestSessionRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	void insert(UUID id, byte[] tokenHash, String csrfToken, Instant now, Instant expiresAt) {
		jdbc.sql("""
				INSERT INTO guest_session (id, token_hash, csrf_token, created_at, last_seen_at, expires_at)
				VALUES (:id, :hash, :csrf, :now, :now, :expires)
				""")
			.param("id", id)
			.param("hash", tokenHash)
			.param("csrf", csrfToken)
			.param("now", utc(now))
			.param("expires", utc(expiresAt))
			.update();
	}

	Optional<Row> findByTokenHash(byte[] tokenHash) {
		return jdbc.sql("SELECT id, csrf_token, last_seen_at, expires_at FROM guest_session WHERE token_hash = :hash")
			.param("hash", tokenHash)
			.query((rs, i) -> new Row(rs.getObject("id", UUID.class), rs.getString("csrf_token"),
					rs.getObject("last_seen_at", OffsetDateTime.class).toInstant(),
					rs.getObject("expires_at", OffsetDateTime.class).toInstant()))
			.optional();
	}

	void touch(UUID id, Instant now, Instant expiresAt) {
		jdbc.sql("UPDATE guest_session SET last_seen_at = :now, expires_at = :expires WHERE id = :id")
			.param("id", id)
			.param("now", utc(now))
			.param("expires", utc(expiresAt))
			.update();
	}

	void delete(UUID id) {
		jdbc.sql("DELETE FROM guest_session WHERE id = :id").param("id", id).update();
	}

	int deleteExpired(Instant now) {
		return jdbc.sql("DELETE FROM guest_session WHERE expires_at < :now").param("now", utc(now)).update();
	}

	private static OffsetDateTime utc(Instant instant) {
		return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
	}
}
