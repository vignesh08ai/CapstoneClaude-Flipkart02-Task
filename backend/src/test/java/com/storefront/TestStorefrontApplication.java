package com.storefront;

import org.springframework.boot.SpringApplication;

import com.storefront.testsupport.EmbeddedPostgresConfig;

/**
 * Runs the real application on a throwaway embedded PostgreSQL, so you can try it locally without
 * Docker or an installed database:
 *
 * <pre>
 * STOREFRONT_SEED_ENABLED=true ./mvnw spring-boot:test-run
 * </pre>
 *
 * Data is lost when it stops. This class is only on the test classpath and is never packaged.
 */
public class TestStorefrontApplication {

	public static void main(String[] args) {
		SpringApplication.from(StorefrontApplication::main).with(EmbeddedPostgresConfig.class).run(args);
	}
}
