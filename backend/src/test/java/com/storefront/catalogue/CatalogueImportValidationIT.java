package com.storefront.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.storefront.catalogue.importer.CatalogueImportException;
import com.storefront.catalogue.importer.CatalogueImporter;
import com.storefront.testsupport.CatalogueFixture;
import com.storefront.testsupport.IntegrationTest;

/**
 * What the importer does with bad, missing and conflicting data (code review findings F2 and F3):
 * every problem is reported with file, line and column, and nothing is written when anything is wrong.
 */
@IntegrationTest
class CatalogueImportValidationIT {

	static final String PRODUCTS_HEADER = "ref\tcategory\tbrand\tseller\ttitle\tdescription\tspecs_json\trating\trating_count\timages\tlisted_days_ago";
	static final String VARIANTS_HEADER = "product_ref\tsku\tsize\tcolour\tmrp_paise\tprice_paise\tstock";
	static final String TRANSLATIONS_HEADER = "product_ref\tlocale\ttitle\tdescription";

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

	// ---- helpers: write raw file text so tests can create exactly the bad data they need ----

	private static String row(String... cells) {
		return String.join("\t", cells);
	}

	private static String goodProduct(String ref) {
		return row(ref, "fashion", "Brand", "Seller", "Title " + ref, "desc", "[]", "4.0", "10", "https://img.test/a.png", "3");
	}

	private static String goodVariant(String ref, String sku) {
		return row(ref, sku, "M", "Red", "10000", "8000", "5");
	}

	private void write(String file, String header, String... rows) throws IOException {
		List<String> lines = new ArrayList<>();
		lines.add(header);
		lines.addAll(List.of(rows));
		Files.write(dir.resolve(file), lines, StandardCharsets.UTF_8);
	}

	private void writeValid(String ref, String sku) throws IOException {
		write("products.tsv", PRODUCTS_HEADER, goodProduct(ref));
		write("variants.tsv", VARIANTS_HEADER, goodVariant(ref, sku));
	}

	private CatalogueImportException failure() {
		Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() -> importer.importFrom(CatalogueFixture.location(dir)));
		assertThat(thrown).isInstanceOf(CatalogueImportException.class);
		return (CatalogueImportException) thrown;
	}

	private long count(String table) {
		return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
	}

	// ---- the baseline: good data imports ----

	@Test
	void validFilesImportAndTheTranslationsFileIsOptional() throws Exception {
		writeValid("A1", "SKU-1");
		// no translations.tsv at all

		assertThatCode(() -> importer.importFrom(CatalogueFixture.location(dir))).doesNotThrowAnyException();
		assertThat(count("product")).isEqualTo(1);
		assertThat(count("product_translation")).isZero();
	}

	@Test
	void windowsLineEndingsAreAccepted() throws Exception {
		Files.writeString(dir.resolve("products.tsv"), PRODUCTS_HEADER + "\r\n" + goodProduct("A1") + "\r\n");
		Files.writeString(dir.resolve("variants.tsv"), VARIANTS_HEADER + "\r\n" + goodVariant("A1", "SKU-1") + "\r\n");

		importer.importFrom(CatalogueFixture.location(dir));
		assertThat(count("variant")).isEqualTo(1);
	}

	@Test
	void filesSavedByExcelOrNotepadWithAByteOrderMarkAreAccepted() throws Exception {
		// Windows tools write UTF-8 files starting with an invisible marker (U+FEFF). It must not
		// make the first column ("ref", "product_ref") look missing.
		Files.writeString(dir.resolve("products.tsv"), "\uFEFF" + PRODUCTS_HEADER + "\n" + goodProduct("A1") + "\n");
		Files.writeString(dir.resolve("variants.tsv"), "\uFEFF" + VARIANTS_HEADER + "\n" + goodVariant("A1", "SKU-1") + "\n");
		Files.writeString(dir.resolve("translations.tsv"), "\uFEFF" + TRANSLATIONS_HEADER + "\n" + row("A1", "hi", "शीर्षक", "d") + "\n");

		var result = importer.importFrom(CatalogueFixture.location(dir));

		assertThat(result.products()).isEqualTo(1);
		assertThat(result.translations()).isEqualTo(1);
		assertThat(jdbc.sql("SELECT external_ref FROM product").query(String.class).single()).as("the marker must not end up in the data").isEqualTo("A1");
	}

	@Test
	void spacesAroundColumnNamesAreIgnored() throws Exception {
		Files.writeString(dir.resolve("products.tsv"), PRODUCTS_HEADER.replace("\t", " \t ") + "\n" + goodProduct("A1") + "\n");
		Files.writeString(dir.resolve("variants.tsv"), VARIANTS_HEADER + "\n" + goodVariant("A1", "SKU-1") + "\n");

		assertThat(importer.importFrom(CatalogueFixture.location(dir)).products()).isEqualTo(1);
	}

	// ---- F2: a SKU can never silently move between products ----

	@Test
	void skuOwnedByAnotherProductIsRejectedAndTheOriginalKeepsItsVariant() throws Exception {
		writeValid("A", "SKU-1");
		importer.importFrom(CatalogueFixture.location(dir));

		write("products.tsv", PRODUCTS_HEADER, goodProduct("B"));
		write("variants.tsv", VARIANTS_HEADER, goodVariant("B", "SKU-1")); // typo: reuses A's SKU

		assertThat(failure().getMessage()).contains("variants.tsv line 2")
			.contains("column 'sku'")
			.contains("already belongs to product 'A'");
		long variantsOfA = jdbc.sql("SELECT count(*) FROM variant v JOIN product p ON p.id = v.product_id WHERE p.external_ref = 'A'")
			.query(Long.class)
			.single();
		assertThat(variantsOfA).as("product A must still have its variant").isEqualTo(1);
		assertThat(count("product")).as("nothing from the bad import was saved").isEqualTo(1);
	}

	@Test
	void reimportingTheSameSkuForTheSameProductStillWorks() throws Exception {
		writeValid("A", "SKU-1");
		importer.importFrom(CatalogueFixture.location(dir));
		importer.importFrom(CatalogueFixture.location(dir));

		assertThat(count("variant")).isEqualTo(1);
	}

	@Test
	void sameSkuTwiceInOneFileIsRejected() throws Exception {
		write("products.tsv", PRODUCTS_HEADER, goodProduct("A"), goodProduct("B"));
		write("variants.tsv", VARIANTS_HEADER, goodVariant("A", "SKU-1"), goodVariant("B", "SKU-1"));

		assertThat(failure().getMessage()).contains("variants.tsv line 3").contains("'SKU-1' appears more than once");
	}

	@Test
	void sameProductRefTwiceInOneFileIsRejected() throws Exception {
		write("products.tsv", PRODUCTS_HEADER, goodProduct("A"), goodProduct("A"));
		write("variants.tsv", VARIANTS_HEADER, goodVariant("A", "SKU-1"));

		assertThat(failure().getMessage()).contains("products.tsv line 3").contains("'A' appears more than once");
	}

	// ---- FR-1.5: pictures of one variant ----

	private static final String VARIANTS_HEADER_WITH_IMAGES = VARIANTS_HEADER + "\timages";

	@Test
	void aBadVariantImageAddressNamesTheVariantsFileLineAndColumn() throws Exception {
		write("products.tsv", PRODUCTS_HEADER, goodProduct("A"));
		write("variants.tsv", VARIANTS_HEADER_WITH_IMAGES, goodVariant("A", "SKU-1") + "\thttps://img.test/ok.png",
				goodVariant("A", "SKU-2") + "\tjavascript:alert(1)");

		assertThat(failure().getMessage()).contains("variants.tsv line 3").contains("column 'images'")
			.contains("not a valid image address");
		assertThat(count("product")).isZero();
	}

	@Test
	void moreThanTenImagesForOneVariantAreRejected() throws Exception {
		String many = String.join("|", IntStream.rangeClosed(1, 11).mapToObj(i -> "https://img.test/" + i + ".png").toList());
		write("products.tsv", PRODUCTS_HEADER, goodProduct("A"));
		write("variants.tsv", VARIANTS_HEADER_WITH_IMAGES, goodVariant("A", "SKU-1") + "\t" + many);

		assertThat(failure().getMessage()).contains("variants.tsv line 2").contains("at most 10 images");
	}

	@Test
	void variantImagesAreSavedAndReplacedAsASet() throws Exception {
		write("products.tsv", PRODUCTS_HEADER, goodProduct("A"));
		write("variants.tsv", VARIANTS_HEADER_WITH_IMAGES,
				goodVariant("A", "SKU-1") + "\thttps://img.test/1.png|https://img.test/2.png",
				row("A", "SKU-2", "", "", "10000", "8000", "5", ""));
		importer.importFrom(CatalogueFixture.location(dir));
		importer.importFrom(CatalogueFixture.location(dir));

		assertThat(jdbc.sql("SELECT url FROM product_image WHERE variant_id IS NOT NULL ORDER BY position")
			.query(String.class).list()).containsExactly("https://img.test/1.png", "https://img.test/2.png");
		assertThat(jdbc.sql("SELECT alt FROM product_image WHERE variant_id IS NOT NULL ORDER BY position")
			.query(String.class).list()).containsExactly("Title A - Red M - image 1", "Title A - Red M - image 2");
		// the product's own picture is untouched, and a variant without pictures has no rows
		assertThat(jdbc.sql("SELECT count(*) FROM product_image WHERE variant_id IS NULL").query(Long.class).single()).isEqualTo(1);

		write("variants.tsv", VARIANTS_HEADER_WITH_IMAGES, goodVariant("A", "SKU-1") + "\thttps://img.test/3.png",
				row("A", "SKU-2", "", "", "10000", "8000", "5", ""));
		importer.importFrom(CatalogueFixture.location(dir));
		assertThat(jdbc.sql("SELECT url FROM product_image WHERE variant_id IS NOT NULL").query(String.class).list())
			.containsExactly("https://img.test/3.png");
	}

	@Test
	void variantImagesAreOptionalSoOlderFilesStillImport() throws Exception {
		writeValid("A", "SKU-1");
		importer.importFrom(CatalogueFixture.location(dir));

		assertThat(jdbc.sql("SELECT count(*) FROM product_image WHERE variant_id IS NOT NULL").query(Long.class).single()).isZero();
	}

	// ---- F3: missing and invalid fields name their file, line and column ----

	@Test
	void textThatIsNotANumberNamesTheColumn() throws Exception {
		write("products.tsv", PRODUCTS_HEADER,
				row("A", "fashion", "B", "S", "Title", "d", "[]", "four", "1", "", "0"));
		write("variants.tsv", VARIANTS_HEADER, goodVariant("A", "SKU-1"));

		assertThat(failure().getMessage()).contains("products.tsv line 2")
			.contains("column 'rating'")
			.contains("must be a number between 0 and 5 but was 'four'");
	}

	@Test
	void blankRequiredFieldsAreReportedOnePerColumn() throws Exception {
		write("products.tsv", PRODUCTS_HEADER, row("A", "", "", "S", "", "d", "[]", "4.0", "1", "", "0"));
		write("variants.tsv", VARIANTS_HEADER, goodVariant("A", "SKU-1"));

		assertThat(failure().getProblems()).anySatisfy(p -> assertThat(p).contains("products.tsv line 2").contains("column 'category'").contains("required but empty"))
			.anySatisfy(p -> assertThat(p).contains("column 'brand'").contains("required but empty"))
			.anySatisfy(p -> assertThat(p).contains("column 'title'").contains("required but empty"));
	}

	@Test
	void valuesOutsideTheirAllowedRangeAreRejected() throws Exception {
		write("products.tsv", PRODUCTS_HEADER,
				row("A", "fashion", "B", "S", "T", "d", "[]", "7.5", "-3", "", "0"));
		write("variants.tsv", VARIANTS_HEADER, row("A", "SKU-1", "M", "Red", "0", "-5", "-1"));

		List<String> problems = failure().getProblems();
		assertThat(problems).anySatisfy(p -> assertThat(p).contains("column 'rating'").contains("between 0 and 5"));
		assertThat(problems).anySatisfy(p -> assertThat(p).contains("column 'rating_count'").contains("between 0"));
		assertThat(problems).anySatisfy(p -> assertThat(p).contains("column 'mrp_paise'").contains("at least 1"));
		assertThat(problems).anySatisfy(p -> assertThat(p).contains("column 'price_paise'").contains("at least 1"));
		assertThat(problems).anySatisfy(p -> assertThat(p).contains("column 'stock'").contains("between 0"));
	}

	@Test
	void sellingPriceAboveListPriceIsRejectedWithAClearMessage() throws Exception {
		write("products.tsv", PRODUCTS_HEADER, goodProduct("A"));
		write("variants.tsv", VARIANTS_HEADER, row("A", "SKU-1", "M", "Red", "5000", "8000", "1"));

		assertThat(failure().getMessage()).contains("variants.tsv line 2")
			.contains("selling price 8000 is above the list price (mrp_paise) 5000");
	}

	@Test
	void tooLongTextIsRejectedBeforeTheDatabaseSeesIt() throws Exception {
		write("products.tsv", PRODUCTS_HEADER,
				row("A", "fashion", "B", "S", "x".repeat(201), "d", "[]", "4.0", "1", "", "0"));
		write("variants.tsv", VARIANTS_HEADER, goodVariant("A", "SKU-1"));

		assertThat(failure().getMessage()).contains("column 'title'").contains("201 characters long but the limit is 200");
	}

	@Test
	void unknownCategoryListsTheValidOnes() throws Exception {
		write("products.tsv", PRODUCTS_HEADER, row("A", "toys", "B", "S", "T", "d", "[]", "4.0", "1", "", "0"));
		write("variants.tsv", VARIANTS_HEADER, goodVariant("A", "SKU-1"));

		assertThat(failure().getMessage()).contains("unknown category 'toys'").contains("fashion").contains("grocery-perishables");
	}

	@Test
	void specsThatAreNotAJsonListAreRejected() throws Exception {
		write("products.tsv", PRODUCTS_HEADER, row("A", "fashion", "B", "S", "T", "d", "Fabric: Cotton", "4.0", "1", "", "0"));
		write("variants.tsv", VARIANTS_HEADER, goodVariant("A", "SKU-1"));

		assertThat(failure().getMessage()).contains("column 'specs_json'").contains("JSON list");
	}

	@Test
	void brokenJsonInsideTheListIsReportedWithItsLineNotAsABareSqlError() throws Exception {
		write("products.tsv", PRODUCTS_HEADER, row("A", "fashion", "B", "S", "T", "d", "[{oops}]", "4.0", "1", "", "0"));
		write("variants.tsv", VARIANTS_HEADER, goodVariant("A", "SKU-1"));

		assertThat(failure().getMessage()).contains("products.tsv line 2").contains("the database rejected this row");
		assertThat(count("product")).isZero();
	}

	@Test
	void badImageAddressesAreRejected() throws Exception {
		write("products.tsv", PRODUCTS_HEADER,
				row("A", "fashion", "B", "S", "T", "d", "[]", "4.0", "1", "javascript:alert(1)", "0"));
		write("variants.tsv", VARIANTS_HEADER, goodVariant("A", "SKU-1"));

		assertThat(failure().getMessage()).contains("column 'images'").contains("not a valid image address");
	}

	@Test
	void variantForAnUnknownProductIsRejected() throws Exception {
		write("products.tsv", PRODUCTS_HEADER, goodProduct("A"));
		write("variants.tsv", VARIANTS_HEADER, goodVariant("NOPE", "SKU-1"));

		assertThat(failure().getMessage()).contains("variants.tsv line 2").contains("unknown product 'NOPE'");
	}

	@Test
	void translationProblemsAreReported() throws Exception {
		writeValid("A", "SKU-1");
		write("translations.tsv", TRANSLATIONS_HEADER,
				row("A", "fr", "Titre", "d"),
				row("A", "hi", "शीर्षक", "d"),
				row("A", "hi", "फिर से", "d"),
				row("NOPE", "hi", "x", "d"));

		List<String> problems = failure().getProblems();
		assertThat(problems).anySatisfy(p -> assertThat(p).contains("translations.tsv line 2").contains("'fr' is not a supported language"));
		assertThat(problems).anySatisfy(p -> assertThat(p).contains("translations.tsv line 4").contains("already has a 'hi' translation"));
		assertThat(problems).anySatisfy(p -> assertThat(p).contains("translations.tsv line 5").contains("unknown product 'NOPE'"));
	}

	// ---- file level problems ----

	@Test
	void missingRequiredFileIsReported() {
		assertThat(failure().getMessage()).contains("products.tsv: Missing import file").contains("variants.tsv: Missing import file");
	}

	@Test
	void emptyFileNeedsAHeader() throws Exception {
		Files.writeString(dir.resolve("products.tsv"), "");
		Files.writeString(dir.resolve("variants.tsv"), VARIANTS_HEADER + "\n");

		assertThat(failure().getMessage()).contains("products.tsv line 1: the file is empty");
	}

	@Test
	void headerWithMissingColumnsListsThem() throws Exception {
		Files.writeString(dir.resolve("products.tsv"), "ref\tcategory\nA\tfashion\n");
		Files.writeString(dir.resolve("variants.tsv"), VARIANTS_HEADER + "\n");

		assertThat(failure().getMessage()).contains("products.tsv line 1: header is missing required column(s)")
			.contains("brand")
			.contains("rating_count");
	}

	@Test
	void rowWithTheWrongNumberOfCellsIsReportedWithItsLine() throws Exception {
		write("products.tsv", PRODUCTS_HEADER, goodProduct("A"), "only\tthree\tcells");
		write("variants.tsv", VARIANTS_HEADER, goodVariant("A", "SKU-1"));

		assertThat(failure().getMessage()).contains("products.tsv line 3: expected 11 columns but found 3");
	}

	@Test
	void blankLinesAreIgnored() throws Exception {
		write("products.tsv", PRODUCTS_HEADER, "", goodProduct("A"), "   ");
		write("variants.tsv", VARIANTS_HEADER, goodVariant("A", "SKU-1"), "");

		assertThat(importer.importFrom(CatalogueFixture.location(dir)).products()).isEqualTo(1);
	}

	// ---- reporting many problems at once ----

	@Test
	void everyProblemIsFoundInOnePassAndLongListsAreShortened() throws Exception {
		String[] bad = IntStream.range(0, 30)
			.mapToObj(i -> row("P" + i, "fashion", "B", "S", "T", "d", "[]", "bad", "1", "", "0"))
			.toArray(String[]::new);
		write("products.tsv", PRODUCTS_HEADER, bad);
		write("variants.tsv", VARIANTS_HEADER);

		CatalogueImportException e = failure();
		assertThat(e.getProblems()).hasSize(30);
		assertThat(e.getMessage()).contains("failed with 30 problems").contains("... and 10 more");
		assertThat(e.getMessage().lines().filter(l -> l.startsWith("  - ")).count()).isEqualTo(20);
	}

	@Test
	void aSingleProblemIsDescribedInTheSingular() throws Exception {
		write("products.tsv", PRODUCTS_HEADER, row("A", "fashion", "B", "S", "", "d", "[]", "4.0", "1", "", "0"));
		write("variants.tsv", VARIANTS_HEADER, goodVariant("A", "SKU-1"));

		assertThat(failure().getMessage()).startsWith("Catalogue import failed with 1 problem:");
	}

	@Test
	void aFailedImportLeavesExistingDataUntouched() throws Exception {
		writeValid("A", "SKU-1");
		importer.importFrom(CatalogueFixture.location(dir));

		write("products.tsv", PRODUCTS_HEADER, goodProduct("A"), row("B", "toys", "B", "S", "T", "d", "[]", "4.0", "1", "", "0"));
		write("variants.tsv", VARIANTS_HEADER, goodVariant("A", "SKU-1"), goodVariant("B", "SKU-2"));
		assertThatThrownBy(() -> importer.importFrom(CatalogueFixture.location(dir))).isInstanceOf(CatalogueImportException.class);

		assertThat(count("product")).isEqualTo(1);
		assertThat(count("variant")).isEqualTo(1);
	}
}
