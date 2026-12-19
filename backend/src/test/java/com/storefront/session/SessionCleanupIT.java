package com.storefront.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;

import com.storefront.testsupport.IntegrationTest;

/** The nightly cleanup actually runs, and is actually scheduled. */
@IntegrationTest
class SessionCleanupIT {

	@Autowired
	SessionCleanup cleanup;
	@Autowired
	JdbcClient jdbc;
	@Autowired
	ScheduledAnnotationBeanPostProcessor scheduler;

	@BeforeEach
	void clean() {
		jdbc.sql("TRUNCATE guest_session CASCADE").update();
	}

	private void insert(String expires) {
		jdbc.sql("INSERT INTO guest_session (id, token_hash, csrf_token, expires_at) VALUES (:id, :hash, 'c', " + expires + ")")
			.param("id", UUID.randomUUID())
			.param("hash", SessionTokens.hash(SessionTokens.generate()))
			.update();
	}

	@Test
	void runDeletesExpiredSessionsAndKeepsLiveOnes() {
		insert("now() - interval '1 day'");
		insert("now() - interval '1 second'");
		insert("now() + interval '1 day'");

		cleanup.run();

		assertThat(jdbc.sql("SELECT count(*) FROM guest_session").query(Long.class).single()).isEqualTo(1);
	}

	@Test
	void runWithNothingToDeleteIsHarmless() {
		insert("now() + interval '1 day'");

		cleanup.run();
		cleanup.run();

		assertThat(jdbc.sql("SELECT count(*) FROM guest_session").query(Long.class).single()).isEqualTo(1);
	}

	@Test
	void theJobIsRegisteredWithTheScheduler() {
		boolean registered = scheduler.getScheduledTasks()
			.stream()
			.anyMatch(task -> task.toString().contains("SessionCleanup"));

		assertThat(registered).as("SessionCleanup.run must be scheduled, otherwise expired sessions pile up").isTrue();
	}
}
