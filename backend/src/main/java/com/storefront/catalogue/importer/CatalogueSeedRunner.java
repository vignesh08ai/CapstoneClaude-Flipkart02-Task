package com.storefront.catalogue.importer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Loads the generated seed catalogue on startup when {@code storefront.seed.enabled=true}
 * (environment variable {@code STOREFRONT_SEED_ENABLED}). Off by default, and does nothing if
 * the catalogue already has products. Point {@code storefront.seed.location} at a
 * {@code file:} directory to load a real catalogue in the same format.
 */
@Component
@ConditionalOnProperty(name = "storefront.seed.enabled", havingValue = "true")
class CatalogueSeedRunner implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(CatalogueSeedRunner.class);

	private final CatalogueImporter importer;
	private final JdbcClient jdbc;
	private final String location;

	CatalogueSeedRunner(CatalogueImporter importer, JdbcClient jdbc,
			@Value("${storefront.seed.location:classpath:seed/}") String location) {
		this.importer = importer;
		this.jdbc = jdbc;
		this.location = location;
	}

	@Override
	public void run(ApplicationArguments args) {
		long existing = jdbc.sql("SELECT count(*) FROM product").query(Long.class).single();
		if (existing > 0) {
			log.info("Seed skipped: catalogue already has {} products", existing);
			return;
		}
		importer.importFrom(location);
	}
}
