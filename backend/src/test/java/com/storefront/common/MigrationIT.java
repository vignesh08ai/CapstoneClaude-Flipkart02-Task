package com.storefront.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.storefront.testsupport.IntegrationTest;

/** Database migrations apply cleanly on a real PostgreSQL, which safe rolling deploys depend on (NFR-3). */
@IntegrationTest
class MigrationIT {

	@Autowired
	JdbcTemplate jdbc;

	@Test
	void flywayAppliedBaselineSuccessfully() {
		List<Boolean> results = jdbc.queryForList(
				"SELECT success FROM flyway_schema_history WHERE version = '1'", Boolean.class);
		assertThat(results).containsExactly(true);
	}

	@Test
	void shedlockTableExistsWithExpectedColumns() {
		List<String> columns = jdbc.queryForList(
				"SELECT column_name FROM information_schema.columns WHERE table_name = 'shedlock' ORDER BY column_name",
				String.class);
		assertThat(columns).containsExactly("lock_until", "locked_at", "locked_by", "name");
	}

	@Test
	void runsOnRealPostgres() {
		String version = jdbc.queryForObject("SELECT version()", String.class);
		assertThat(version).startsWith("PostgreSQL");
	}
}
