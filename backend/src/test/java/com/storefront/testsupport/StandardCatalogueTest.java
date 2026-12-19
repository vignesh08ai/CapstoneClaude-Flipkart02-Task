package com.storefront.testsupport;

import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

import com.storefront.catalogue.importer.CatalogueImporter;

/**
 * Base for tests that need the standard small catalogue ({@link CatalogueFixture#standard()}).
 * Every test starts from the same freshly loaded data.
 */
@IntegrationTest
public abstract class StandardCatalogueTest {

	@Autowired
	protected MockMvc mvc;
	@Autowired
	protected JdbcClient jdbc;
	@Autowired
	protected CatalogueImporter importer;
	@TempDir
	protected Path dir;

	@BeforeEach
	void loadStandardCatalogue() throws Exception {
		CatalogueFixture.resetCatalogue(jdbc);
		importer.importFrom(CatalogueFixture.location(CatalogueFixture.standard().writeTo(dir)));
	}
}
