package com.storefront.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.storefront.catalogue.importer.CatalogueImporter;
import com.storefront.testsupport.CatalogueFixture;
import com.storefront.testsupport.IntegrationTest;

/** T09: the generated seed loads correctly, and import is idempotent and safe. */
@IntegrationTest
class CatalogueImporterIT {

	@Autowired
	JdbcClient jdbc;
	@Autowired
	CatalogueImporter importer;
	@TempDir
	Path dir;

	@BeforeEach
	void reset() {
		CatalogueFixture.resetCatalogue(jdbc);
	}

	private long count(String sql) {
		return jdbc.sql(sql).query(Long.class).single();
	}

	// ---- the real seed data ----

	@Test
	void seedCatalogueHasTheAgreedShape() {
		var result = importer.importFrom("classpath:seed/");

		assertThat(result.products()).isEqualTo(504);
		assertThat(count("SELECT count(*) FROM product")).isEqualTo(504);
		assertThat(count("SELECT count(DISTINCT category_id) FROM product")).isEqualTo(7);
		assertThat(count("SELECT count(*) FROM seller")).isGreaterThanOrEqualTo(5);
		assertThat(count("SELECT count(*) FROM variant")).isEqualTo(result.variants());
		// every product has Hindi text, three images, specs, and at least one variant
		assertThat(count("SELECT count(*) FROM product_translation WHERE locale = 'hi'")).isEqualTo(504);
		assertThat(count("SELECT count(*) FROM product p WHERE (SELECT count(*) FROM product_image i WHERE i.product_id = p.id) <> 3")).isZero();
		assertThat(count("SELECT count(*) FROM product WHERE jsonb_array_length(specs) = 0")).isZero();
		assertThat(count("SELECT count(*) FROM product p WHERE NOT EXISTS (SELECT 1 FROM variant v WHERE v.product_id = p.id)")).isZero();
		assertThat(count("SELECT count(*) FROM product_summary")).isEqualTo(504);
	}

	@Test
	void seedCatalogueHasRealisticMix() {
		importer.importFrom("classpath:seed/");

		assertThat(count("SELECT count(*) FROM inventory WHERE available = 0")).isPositive();
		assertThat(count("SELECT count(*) FROM inventory WHERE available BETWEEN 1 AND 5")).isPositive();
		assertThat(count("SELECT count(*) FROM variant WHERE price_paise = mrp_paise")).isPositive();
		assertThat(count("SELECT count(*) FROM variant WHERE price_paise < mrp_paise")).isPositive();
		assertThat(count("SELECT count(*) FROM product WHERE avg_rating < 3.5")).isPositive();
		assertThat(count("SELECT count(*) FROM product WHERE avg_rating >= 4.5")).isPositive();
		// money is whole rupees expressed in paise
		assertThat(count("SELECT count(*) FROM variant WHERE price_paise % 100 <> 0 OR mrp_paise % 100 <> 0")).isZero();
	}

	@Test
	void seedProductsSpanMultipleSellersWithinACategory() {
		importer.importFrom("classpath:seed/");

		// needed to exercise per-seller order splitting later (decision D-1)
		assertThat(count("SELECT count(DISTINCT seller_id) FROM product WHERE category_id = (SELECT id FROM category WHERE slug = 'fashion')"))
			.isGreaterThanOrEqualTo(3);
	}

	// ---- idempotency ----

	@Test
	void importingTwiceDoesNotDuplicate() {
		importer.importFrom("classpath:seed/");
		long products = count("SELECT count(*) FROM product");
		long variants = count("SELECT count(*) FROM variant");
		long images = count("SELECT count(*) FROM product_image");
		long translations = count("SELECT count(*) FROM product_translation");

		importer.importFrom("classpath:seed/");

		assertThat(count("SELECT count(*) FROM product")).isEqualTo(products);
		assertThat(count("SELECT count(*) FROM variant")).isEqualTo(variants);
		assertThat(count("SELECT count(*) FROM product_image")).isEqualTo(images);
		assertThat(count("SELECT count(*) FROM product_translation")).isEqualTo(translations);
		assertThat(count("SELECT count(*) FROM inventory")).isEqualTo(variants);
	}

	@Test
	void reimportKeepsLiveStockButUpdatesPrice() throws Exception {
		importer.importFrom(CatalogueFixture.location(
				new CatalogueFixture().product("A1", "fashion", "B", "S", "Title", "d", "[]", "4.0", 1, 0)
					.variant("A1", "A1-1", "M", "Red", 10000, 8000, 10)
					.writeTo(dir)));
		jdbc.sql("UPDATE inventory SET available = 3").update(); // customers bought 7

		importer.importFrom(CatalogueFixture.location(
				new CatalogueFixture().product("A1", "fashion", "B", "S", "Title", "d", "[]", "4.0", 1, 0)
					.variant("A1", "A1-1", "M", "Red", 10000, 7500, 99)
					.writeTo(dir)));

		assertThat(count("SELECT available FROM inventory")).isEqualTo(3);
		assertThat(count("SELECT price_paise FROM variant")).isEqualTo(7500);
	}

	@Test
	void reimportReplacesImagesAsASet() throws Exception {
		CatalogueFixture f = new CatalogueFixture().product("A1", "fashion", "B", "S", "Title", "d", "[]", "4.0", 1, 0)
			.variant("A1", "A1-1", "M", "Red", 10000, 8000, 1);
		importer.importFrom(CatalogueFixture.location(f.writeTo(dir)));
		importer.importFrom(CatalogueFixture.location(f.writeTo(dir)));

		assertThat(count("SELECT count(*) FROM product_image")).isEqualTo(2);
	}

	// ---- bad input ----

	@Test
	void unknownCategoryRollsBackEverything() throws Exception {
		CatalogueFixture f = new CatalogueFixture()
			.product("A1", "fashion", "B", "S", "Good", "d", "[]", "4.0", 1, 0)
			.variant("A1", "A1-1", "M", "Red", 10000, 8000, 1)
			.product("A2", "not-a-category", "B", "S", "Bad", "d", "[]", "4.0", 1, 0);
		String location = CatalogueFixture.location(f.writeTo(dir));

		assertThatThrownBy(() -> importer.importFrom(location)).hasMessageContaining("Unknown category");
		assertThat(count("SELECT count(*) FROM product")).isZero();
	}

	@Test
	void priceAboveMrpIsRejectedByTheDatabase() throws Exception {
		CatalogueFixture f = new CatalogueFixture().product("A1", "fashion", "B", "S", "T", "d", "[]", "4.0", 1, 0)
			.variant("A1", "A1-1", "M", "Red", 5000, 8000, 1);
		String location = CatalogueFixture.location(f.writeTo(dir));

		assertThatThrownBy(() -> importer.importFrom(location)).isInstanceOf(RuntimeException.class);
		assertThat(count("SELECT count(*) FROM product")).isZero();
	}

	@Test
	void variantForUnknownProductIsRejected() throws Exception {
		CatalogueFixture f = new CatalogueFixture().product("A1", "fashion", "B", "S", "T", "d", "[]", "4.0", 1, 0)
			.variant("NOPE", "X-1", "M", "Red", 10000, 8000, 1);
		String location = CatalogueFixture.location(f.writeTo(dir));

		assertThatThrownBy(() -> importer.importFrom(location)).hasMessageContaining("Unknown product_ref");
	}

	@Test
	void missingProductsFileIsReported() {
		String location = CatalogueFixture.location(dir);

		assertThatThrownBy(() -> importer.importFrom(location)).hasMessageContaining("Missing import file");
	}

	@Test
	void wrongColumnCountIsReportedWithLineNumber() throws Exception {
		new CatalogueFixture().writeTo(dir);
		java.nio.file.Files.writeString(dir.resolve("products.tsv"), "ref\tcategory\nonly-one-cell\n");
		String location = CatalogueFixture.location(dir);

		assertThatThrownBy(() -> importer.importFrom(location)).hasMessageContaining("line 2");
	}

	@Test
	void stockCannotGoNegative() {
		importer.importFrom("classpath:seed/");

		assertThatThrownBy(() -> jdbc.sql("UPDATE inventory SET available = -1 WHERE variant_id = (SELECT min(variant_id) FROM inventory)").update())
			.hasMessageContaining("inventory_available_check");
	}
}
