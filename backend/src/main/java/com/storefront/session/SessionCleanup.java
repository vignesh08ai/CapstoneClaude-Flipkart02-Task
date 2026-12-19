package com.storefront.session;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes expired sessions every night. An expired session is already unusable, so this only keeps
 * the table small. Running on several instances is harmless: each just deletes what is expired.
 */
@Component
class SessionCleanup {

	private static final Logger log = LoggerFactory.getLogger(SessionCleanup.class);

	private final GuestSessionService sessions;

	SessionCleanup(GuestSessionService sessions) {
		this.sessions = sessions;
	}

	@Scheduled(cron = "${storefront.session.cleanup-cron:0 30 3 * * *}")
	void run() {
		int removed = sessions.deleteExpired();
		if (removed > 0) {
			log.info("Removed {} expired guest sessions", removed);
		}
	}
}
