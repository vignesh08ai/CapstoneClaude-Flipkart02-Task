package com.storefront.testsupport;

import java.io.IOException;
import java.io.UncheckedIOException;

import javax.sql.DataSource;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Real PostgreSQL for integration tests, started in-process (no Docker needed). One server is
 * shared by every Spring context in the test JVM, and stopped when the JVM exits.
 */
@TestConfiguration(proxyBeanMethods = false)
public class EmbeddedPostgresConfig {

	private static final EmbeddedPostgres SERVER = start();

	private static EmbeddedPostgres start() {
		try {
			EmbeddedPostgres server = EmbeddedPostgres.builder().start();
			Runtime.getRuntime().addShutdownHook(new Thread(() -> {
				try {
					server.close();
				}
				catch (IOException ignored) {
					// JVM is exiting
				}
			}));
			return server;
		}
		catch (IOException e) {
			throw new UncheckedIOException("Could not start embedded PostgreSQL", e);
		}
	}

	@Bean
	@Primary
	DataSource dataSource() {
		return SERVER.getPostgresDatabase();
	}
}
