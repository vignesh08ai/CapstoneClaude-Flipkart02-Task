package com.storefront.catalogue.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.storefront.testsupport.CatalogueFixture;
import com.storefront.testsupport.IntegrationTest;

/** The startup seeding rules, which had no tests at all. */
@IntegrationTest
class CatalogueSeedRunnerIT {

	@Autowired
	JdbcClient jdbc;
	@Autowired
	CatalogueImporter importer;
	@Autowired
	ApplicationContext context;
	@TempDir
	Path dir;

	@BeforeEach
	void reset() {
		CatalogueFixture.resetCatalogue(jdbc);
	}

	private long products() {
		return jdbc.sql("SELECT count(*) FROM product").query(Long.class).single();
	}

	@Test
	void seedsAnEmptyCatalogue() {
		new CatalogueSeedRunner(importer, jdbc, "classpath:seed/").run(null);

		assertThat(products()).isEqualTo(504);
	}

	@Test
	void doesNothingWhenTheCatalogueAlreadyHasProducts() throws Exception {
		importer.importFrom(CatalogueFixture.location(CatalogueFixture.standard().writeTo(dir)));
		long before = products();

		new CatalogueSeedRunner(importer, jdbc, "classpath:seed/").run(null);

		assertThat(products()).as("the 504 seed products must not be added on top of existing data").isEqualTo(before);
	}

	@Test
	void runningTwiceDoesNotDuplicate() {
		CatalogueSeedRunner runner = new CatalogueSeedRunner(importer, jdbc, "classpath:seed/");
		runner.run(null);
		runner.run(null);

		assertThat(products()).isEqualTo(504);
	}

	@Test
	void canLoadARealCatalogueFromAFolder() throws Exception {
		new CatalogueFixture().product("R1", "books", "B", "S", "Real product", "d", "[]", "4.0", 1, 0)
			.variant("R1", "R1-1", "Paperback", "", 10000, 9000, 4)
			.writeTo(dir);

		new CatalogueSeedRunner(importer, jdbc, CatalogueFixture.location(dir)).run(null);

		assertThat(products()).isEqualTo(1);
	}

	@Test
	void badDataStopsStartupWithAMessageNamingTheFileAndLine() throws Exception {
		Files.writeString(dir.resolve("products.tsv"), "ref\tcategory\n");
		Files.writeString(dir.resolve("variants.tsv"), "product_ref\tsku\n");
		CatalogueSeedRunner runner = new CatalogueSeedRunner(importer, jdbc, CatalogueFixture.location(dir));

		assertThatThrownBy(() -> runner.run(null)).isInstanceOf(CatalogueImportException.class)
			.hasMessageContaining("products.tsv line 1");
	}

	@Test
	void isNotActiveUnlessSwitchedOn() {
		assertThat(context.getBeansOfType(CatalogueSeedRunner.class))
			.as("storefront.seed.enabled is false by default, so no runner exists")
			.isEmpty();
	}
}
