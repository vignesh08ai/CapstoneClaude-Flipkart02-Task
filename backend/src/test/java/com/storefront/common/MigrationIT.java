package com.storefront.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

	@Test
	void orderTablesExistAndTheDatabaseRefusesBadPinAndBadOrderNumber() {
		assertThat(jdbc.queryForList("SELECT success FROM flyway_schema_history WHERE version = '7'", Boolean.class)).containsExactly(true);
		assertThat(jdbc.queryForList(
				"SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' AND table_name IN "
						+ "('orders', 'sub_order', 'order_line', 'payment_attempt', 'sub_order_status_event') ORDER BY table_name",
				String.class)).containsExactly("order_line", "orders", "payment_attempt", "sub_order", "sub_order_status_event");
		String insert = "INSERT INTO orders (public_id, idempotency_key, request_hash, contact_name, contact_phone, contact_email, address_line1, "
				+ "address_city, address_state, address_pin, payment_method, mrp_total_paise, items_value_paise, coupon_discount_paise, delivery_paise, total_paise) "
				+ "VALUES ('%s', 'k', 'h', 'n', '9876543210', 'a@b.in', 'l', 'c', 's', '%s', 'COD', 1, 1, 0, 0, 1)";
		assertThatThrownBy(() -> jdbc.execute(String.format(insert, "SF-AAAA-AAAA-AAAA", "012345"))).hasMessageContaining("address_pin");
		assertThatThrownBy(() -> jdbc.execute(String.format(insert, "SF-AAAA-AAAA-AAAI", "411001"))).hasMessageContaining("public_id");
		assertThatThrownBy(() -> jdbc.execute(String.format(insert, "1", "411001"))).hasMessageContaining("public_id");
	}
}
