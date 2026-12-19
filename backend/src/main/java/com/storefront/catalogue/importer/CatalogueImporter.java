package com.storefront.catalogue.importer;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Stream;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.storefront.catalogue.Languages;

/**
 * Loads catalogue data from tab-separated files in a directory (a {@code classpath:} or
 * {@code file:} location). The same format serves the generated seed data and a real catalogue.
 *
 * <p>The import works in two steps. First every row of every file is checked and all problems are
 * collected; if there is any, {@link CatalogueImportException} lists them with file and line and
 * nothing is written. Only a clean set of files is saved, in one transaction.
 *
 * <p>Re-importing is safe: products are matched on {@code ref}, variants on {@code sku}, so nothing
 * is duplicated, and existing stock levels are never overwritten. A SKU that already belongs to a
 * different product is rejected, because moving it would silently remove a variant from that product.
 *
 * <p>Files (first line is a header; no tabs or line breaks inside values):
 * <ul>
 * <li>{@code products.tsv}: required ref, category, brand, seller, title, description, rating,
 * rating_count; optional specs_json, images (URLs separated by {@code |}), listed_days_ago.</li>
 * <li>{@code variants.tsv}: required product_ref, sku, mrp_paise, price_paise, stock; optional size, colour,
 * images (URLs separated by {@code |}, shown only when that variant is chosen; a variant without any shows
 * the product's own images, FR-1.5).</li>
 * <li>{@code translations.tsv} (optional file): required product_ref, locale, title; optional description.</li>
 * </ul>
 */
@Service
public class CatalogueImporter {

	private static final Logger log = LoggerFactory.getLogger(CatalogueImporter.class);

	private static final Pattern IMAGE_URL = Pattern.compile("(https?://|/)\\S+");

	private final JdbcClient jdbc;
	private final ResourceLoader resources;

	CatalogueImporter(JdbcClient jdbc, ResourceLoader resources) {
		this.jdbc = jdbc;
		this.resources = resources;
	}

	public record Result(int products, int variants, int translations) {
	}

	// ---- parsed, validated rows ----

	private record ProductRow(int line, String ref, String category, String brand, String seller, String title,
			String description, String specsJson, BigDecimal rating, int ratingCount, List<String> images,
			int listedDaysAgo) {
	}

	private record VariantRow(int line, String productRef, String sku, String size, String colour, long mrpPaise,
			long pricePaise, int stock, List<String> images) {
	}

	private record TranslationRow(int line, String productRef, String locale, String title, String description) {
	}

	@Transactional
	public Result importFrom(String location) {
		String base = location.endsWith("/") ? location : location + "/";
		Problems problems = new Problems();

		List<RawRow> productRows = read(base, "products.tsv", true, List.of("ref", "category", "brand", "seller",
				"title", "description", "rating", "rating_count"), problems);
		List<ProductRow> products = parseProducts(productRows, problems);
		// Variants may refer to any product named in the file, even one with its own problems. Reporting
		// those as "unknown product" would send the data owner looking for a product that is there.
		Set<String> productRefs = new HashSet<>();
		productRows.stream()
			.map(row -> row.cells().get("ref"))
			.filter(ref -> ref != null && !ref.isEmpty())
			.forEach(productRefs::add);

		List<VariantRow> variants = parseVariants(
				read(base, "variants.tsv", true,
						List.of("product_ref", "sku", "mrp_paise", "price_paise", "stock"), problems),
				productRefs, problems);
		List<TranslationRow> translations = parseTranslations(
				read(base, "translations.tsv", false, List.of("product_ref", "locale", "title"), problems),
				productRefs, problems);
		rejectSkusOwnedByOtherProducts(variants, problems);

		problems.throwIfAny();

		Map<String, Long> productIds = new HashMap<>();
		Map<String, String> productTitles = new HashMap<>();
		products.forEach(p -> productTitles.put(p.ref(), p.title()));
		Map<String, Long> brandIds = new HashMap<>();
		Map<String, Long> sellerIds = new HashMap<>();
		for (ProductRow row : products) {
			productIds.put(row.ref(), guarded("products.tsv", row.line(), () -> save(row, brandIds, sellerIds)));
		}
		for (VariantRow row : variants) {
			guarded("variants.tsv", row.line(), () -> save(row, productIds.get(row.productRef()), productTitles.get(row.productRef())));
		}
		for (TranslationRow row : translations) {
			guarded("translations.tsv", row.line(), () -> save(row, productIds.get(row.productRef())));
		}

		log.info("Catalogue import from {}: {} products, {} variants, {} translations", location, products.size(),
				variants.size(), translations.size());
		return new Result(products.size(), variants.size(), translations.size());
	}

	// ---- step 1: read and validate ----

	private List<ProductRow> parseProducts(List<RawRow> rows, Problems problems) {
		Set<String> categories = new HashSet<>(jdbc.sql("SELECT slug FROM category").query(String.class).list());
		Set<String> seenRefs = new HashSet<>();
		List<ProductRow> result = new ArrayList<>();
		for (RawRow raw : rows) {
			Cells c = new Cells("products.tsv", raw, problems);
			int before = problems.count();

			String ref = c.text("ref", 40);
			if (ref != null && !seenRefs.add(ref)) {
				c.problem("ref", "'" + ref + "' appears more than once in this file");
			}
			String category = c.text("category", 40);
			if (category != null && !categories.contains(category)) {
				c.problem("category", "unknown category '" + category + "' (known: " + String.join(", ", new TreeSet<>(categories)) + ")");
			}
			String brand = c.text("brand", 80);
			String seller = c.text("seller", 120);
			String title = c.text("title", 200);
			String description = c.optionalText("description", 10_000);
			String specs = c.optionalText("specs_json", 20_000);
			if (specs != null && !(specs.startsWith("[") && specs.endsWith("]"))) {
				c.problem("specs_json", "must be a JSON list such as [{\"name\":\"Fabric\",\"value\":\"Cotton\"}]");
			}
			BigDecimal rating = c.decimal("rating", BigDecimal.ZERO, BigDecimal.valueOf(5));
			Integer ratingCount = c.integer("rating_count", 0, Integer.MAX_VALUE, null);
			Integer daysAgo = c.integer("listed_days_ago", 0, 36_500, 0);
			List<String> images = images(c);

			if (problems.count() == before) {
				result.add(new ProductRow(raw.line(), ref, category, brand, seller, title, description == null ? "" : description,
						specs == null ? "[]" : specs, rating, ratingCount, images, daysAgo));
			}
		}
		return result;
	}

	private List<String> images(Cells c) {
		String value = c.optionalText("images", 20_000);
		if (value == null) {
			return List.of();
		}
		List<String> urls = new ArrayList<>();
		for (String part : value.split("\\|")) {
			String url = part.trim();
			if (url.isEmpty()) {
				continue;
			}
			if (!IMAGE_URL.matcher(url).matches() || url.length() > 2000) {
				c.problem("images", "'" + abbreviate(url) + "' is not a valid image address (use http://, https:// or a path starting with /)");
			}
			urls.add(url);
		}
		if (urls.size() > 10) {
			c.problem("images", "at most 10 images are allowed but there are " + urls.size());
		}
		return urls;
	}

	private List<VariantRow> parseVariants(List<RawRow> rows, Set<String> productRefs, Problems problems) {
		Set<String> seenSkus = new HashSet<>();
		List<VariantRow> result = new ArrayList<>();
		for (RawRow raw : rows) {
			Cells c = new Cells("variants.tsv", raw, problems);
			int before = problems.count();

			String productRef = c.text("product_ref", 40);
			if (productRef != null && !productRefs.contains(productRef)) {
				c.problem("product_ref", "unknown product '" + productRef + "' (it must appear in products.tsv)");
			}
			String sku = c.text("sku", 60);
			if (sku != null && !seenSkus.add(sku)) {
				c.problem("sku", "'" + sku + "' appears more than once in this file; every variant needs its own SKU");
			}
			Long mrp = c.longValue("mrp_paise", 1, Long.MAX_VALUE);
			Long price = c.longValue("price_paise", 1, Long.MAX_VALUE);
			if (mrp != null && price != null && price > mrp) {
				c.problem("price_paise", "selling price " + price + " is above the list price (mrp_paise) " + mrp);
			}
			Integer stock = c.integer("stock", 0, Integer.MAX_VALUE, null);
			String size = c.optionalText("size", 30);
			String colour = c.optionalText("colour", 30);
			List<String> images = images(c);

			if (problems.count() == before) {
				result.add(new VariantRow(raw.line(), productRef, sku, size, colour, mrp, price, stock, images));
			}
		}
		return result;
	}

	private List<TranslationRow> parseTranslations(List<RawRow> rows, Set<String> productRefs, Problems problems) {
		Set<String> seen = new HashSet<>();
		List<TranslationRow> result = new ArrayList<>();
		for (RawRow raw : rows) {
			Cells c = new Cells("translations.tsv", raw, problems);
			int before = problems.count();

			String productRef = c.text("product_ref", 40);
			if (productRef != null && !productRefs.contains(productRef)) {
				c.problem("product_ref", "unknown product '" + productRef + "' (it must appear in products.tsv)");
			}
			String locale = c.text("locale", 5);
			if (locale != null && !Languages.SUPPORTED.contains(locale)) {
				c.problem("locale", "'" + locale + "' is not a supported language (use " + String.join(" or ", new TreeSet<>(Languages.SUPPORTED)) + ")");
			}
			if (productRef != null && locale != null && !seen.add(productRef + "/" + locale)) {
				c.problem("locale", "product '" + productRef + "' already has a '" + locale + "' translation in this file");
			}
			String title = c.text("title", 200);
			String description = c.optionalText("description", 10_000);

			if (problems.count() == before) {
				result.add(new TranslationRow(raw.line(), productRef, locale, title, description == null ? "" : description));
			}
		}
		return result;
	}

	/** A SKU that exists under another product must not be silently moved: that would remove the variant from its product. */
	private void rejectSkusOwnedByOtherProducts(List<VariantRow> variants, Problems problems) {
		if (variants.isEmpty()) {
			return;
		}
		Map<String, String> owners = new HashMap<>();
		jdbc.sql("""
				SELECT v.sku, p.external_ref
				FROM variant v JOIN product p ON p.id = v.product_id
				WHERE v.sku IN (:skus)
				""")
			.param("skus", variants.stream().map(VariantRow::sku).toList())
			.query((rs, i) -> {
				owners.put(rs.getString("sku"), rs.getString("external_ref"));
				return null;
			})
			.list();
		for (VariantRow variant : variants) {
			String owner = owners.get(variant.sku());
			if (owner != null && !owner.equals(variant.productRef())) {
				problems.add("variants.tsv", variant.line(), "column 'sku': '" + variant.sku()
						+ "' already belongs to product '" + owner + "' and cannot be reused for '" + variant.productRef() + "'");
			}
		}
	}

	// ---- step 2: save ----

	private long save(ProductRow r, Map<String, Long> brandIds, Map<String, Long> sellerIds) {
		long categoryId = jdbc.sql("SELECT id FROM category WHERE slug = :slug").param("slug", r.category()).query(Long.class).single();
		long brandId = brandIds.computeIfAbsent(r.brand(), name -> lookupOrCreate("brand", name));
		long sellerId = sellerIds.computeIfAbsent(r.seller(), name -> lookupOrCreate("seller", name));

		long id = jdbc.sql("""
				INSERT INTO product (external_ref, category_id, brand_id, seller_id, title, description,
				                     specs, avg_rating, rating_count, created_at)
				VALUES (:ref, :category, :brand, :seller, :title, :description,
				        CAST(:specs AS jsonb), :rating, :ratingCount,
				        now() - make_interval(days => :daysAgo))
				ON CONFLICT (external_ref) DO UPDATE SET
				    category_id = EXCLUDED.category_id, brand_id = EXCLUDED.brand_id,
				    seller_id = EXCLUDED.seller_id, title = EXCLUDED.title,
				    description = EXCLUDED.description, specs = EXCLUDED.specs,
				    avg_rating = EXCLUDED.avg_rating, rating_count = EXCLUDED.rating_count
				RETURNING id
				""")
			.param("ref", r.ref())
			.param("category", categoryId)
			.param("brand", brandId)
			.param("seller", sellerId)
			.param("title", r.title())
			.param("description", r.description())
			.param("specs", r.specsJson())
			.param("rating", r.rating())
			.param("ratingCount", r.ratingCount())
			.param("daysAgo", r.listedDaysAgo())
			.query(Long.class)
			.single();

		// Images are replaced as a set so a changed file is reflected exactly.
		jdbc.sql("DELETE FROM product_image WHERE product_id = :id").param("id", id).update();
		for (int i = 0; i < r.images().size(); i++) {
			jdbc.sql("INSERT INTO product_image (product_id, url, alt, position) VALUES (:id, :url, :alt, :pos)")
				.param("id", id)
				.param("url", r.images().get(i))
				.param("alt", r.title() + " - image " + (i + 1))
				.param("pos", i)
				.update();
		}
		return id;
	}

	private void save(VariantRow r, long productId, String productTitle) {
		// product_id is deliberately not updated on conflict: a SKU never moves between products.
		long variantId = jdbc.sql("""
				INSERT INTO variant (product_id, sku, size, colour, mrp_paise, price_paise)
				VALUES (:pid, :sku, :size, :colour, :mrp, :price)
				ON CONFLICT (sku) DO UPDATE SET
				    size = EXCLUDED.size, colour = EXCLUDED.colour,
				    mrp_paise = EXCLUDED.mrp_paise, price_paise = EXCLUDED.price_paise
				RETURNING id
				""")
			.param("pid", productId)
			.param("sku", r.sku())
			.param("size", r.size())
			.param("colour", r.colour())
			.param("mrp", r.mrpPaise())
			.param("price", r.pricePaise())
			.query(Long.class)
			.single();

		// Stock is only set for new variants; re-importing must not reset live inventory.
		jdbc.sql("INSERT INTO inventory (variant_id, available) VALUES (:id, :stock) ON CONFLICT (variant_id) DO NOTHING")
			.param("id", variantId)
			.param("stock", r.stock())
			.update();

		// Variant images are replaced as a set too; none means the product's own images are shown.
		jdbc.sql("DELETE FROM product_image WHERE variant_id = :id").param("id", variantId).update();
		String label = String.join(" ", Stream.of(r.colour(), r.size()).filter(x -> x != null && !x.isEmpty()).toList());
		for (int i = 0; i < r.images().size(); i++) {
			String alt = productTitle + (label.isEmpty() ? "" : " - " + label) + " - image " + (i + 1);
			jdbc.sql("INSERT INTO product_image (product_id, variant_id, url, alt, position) VALUES (:pid, :vid, :url, :alt, :pos)")
				.param("pid", productId)
				.param("vid", variantId)
				.param("url", r.images().get(i))
				.param("alt", alt.length() <= 200 ? alt : alt.substring(0, 200))
				.param("pos", i)
				.update();
		}
	}

	private void save(TranslationRow r, long productId) {
		jdbc.sql("""
				INSERT INTO product_translation (product_id, locale, title, description)
				VALUES (:pid, :locale, :title, :description)
				ON CONFLICT (product_id, locale) DO UPDATE
				SET title = EXCLUDED.title, description = EXCLUDED.description
				""")
			.param("pid", productId)
			.param("locale", r.locale())
			.param("title", r.title())
			.param("description", r.description())
			.update();
	}

	private long lookupOrCreate(String table, String name) {
		// table is one of two fixed literals chosen in this class, never user input
		if (!table.equals("brand") && !table.equals("seller")) {
			throw new IllegalArgumentException(table);
		}
		return jdbc.sql("INSERT INTO " + table + " (name) VALUES (:name) "
				+ "ON CONFLICT (name) DO UPDATE SET name = EXCLUDED.name RETURNING id")
			.param("name", name)
			.query(Long.class)
			.single();
	}

	/** Turns a database rejection into a message that names the file and line instead of a bare SQL error. */
	private static <T> T guarded(String file, int line, Supplier<T> action) {
		try {
			return action.get();
		}
		catch (DataAccessException e) {
			String cause = e.getMostSpecificCause().getMessage();
			String firstLine = cause == null ? e.getClass().getSimpleName() : cause.lines().findFirst().orElse(cause);
			throw new CatalogueImportException(List.of(file + " line " + line + ": the database rejected this row: " + firstLine));
		}
	}

	private static void guarded(String file, int line, Runnable action) {
		guarded(file, line, () -> {
			action.run();
			return null;
		});
	}

	// ---- reading files ----

	private record RawRow(int line, Map<String, String> cells) {
	}

	private List<RawRow> read(String base, String file, boolean required, List<String> requiredColumns,
			Problems problems) {
		Resource resource = resources.getResource(base + file);
		if (!resource.exists()) {
			if (required) {
				problems.add(file, 0, "Missing import file " + base + file);
			}
			return List.of();
		}
		try (BufferedReader reader = new BufferedReader(
				new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
			String headerLine = reader.readLine();
			if (headerLine == null) {
				problems.add(file, 1, "the file is empty; it needs a header line");
				return List.of();
			}
			String[] header = columnNames(headerLine);
			Set<String> columns = new HashSet<>(List.of(header));
			List<String> missing = requiredColumns.stream().filter(col -> !columns.contains(col)).toList();
			if (!missing.isEmpty()) {
				problems.add(file, 1, "header is missing required column(s): " + String.join(", ", missing));
				return List.of();
			}

			List<RawRow> rows = new ArrayList<>();
			String line;
			int lineNo = 1;
			while ((line = reader.readLine()) != null) {
				lineNo++;
				if (line.isBlank()) {
					continue;
				}
				String[] cells = line.split("\t", -1);
				if (cells.length != header.length) {
					problems.add(file, lineNo, "expected " + header.length + " columns but found " + cells.length);
					continue;
				}
				Map<String, String> row = new LinkedHashMap<>();
				for (int i = 0; i < header.length; i++) {
					row.put(header[i], cells[i].strip());
				}
				rows.add(new RawRow(lineNo, row));
			}
			return rows;
		}
		catch (IOException e) {
			throw new UncheckedIOException("Could not read " + base + file, e);
		}
	}

	/**
	 * Column names from the header line. Excel and Windows Notepad save "UTF-8" files with an invisible
	 * byte-order mark (U+FEFF) at the very start, which would otherwise stick to the first column name
	 * and make a perfectly good file look as if its first column were missing. Stray spaces are ignored too.
	 */
	private static String[] columnNames(String headerLine) {
		String line = headerLine.startsWith("\uFEFF") ? headerLine.substring(1) : headerLine;
		String[] names = line.split("\t", -1);
		for (int i = 0; i < names.length; i++) {
			names[i] = names[i].strip();
		}
		return names;
	}

	private static String abbreviate(String value) {
		return value.length() <= 40 ? value : value.substring(0, 37) + "...";
	}

	// ---- collecting problems ----

	private static final class Problems {

		private final List<String> list = new ArrayList<>();

		void add(String file, int line, String message) {
			list.add(line > 0 ? file + " line " + line + ": " + message : file + ": " + message);
		}

		int count() {
			return list.size();
		}

		void throwIfAny() {
			if (!list.isEmpty()) {
				throw new CatalogueImportException(list);
			}
		}
	}

	/** Typed, validated access to one row's cells. Every failure is recorded with its column name. */
	private static final class Cells {

		private final String file;
		private final RawRow row;
		private final Problems problems;

		Cells(String file, RawRow row, Problems problems) {
			this.file = file;
			this.row = row;
			this.problems = problems;
		}

		void problem(String column, String message) {
			problems.add(file, row.line(), "column '" + column + "': " + message);
		}

		String text(String column, int maxLength) {
			String value = row.cells().get(column);
			if (value == null || value.isEmpty()) {
				problem(column, "is required but empty");
				return null;
			}
			return limited(column, value, maxLength);
		}

		String optionalText(String column, int maxLength) {
			String value = row.cells().get(column);
			if (value == null || value.isEmpty()) {
				return null;
			}
			return limited(column, value, maxLength);
		}

		BigDecimal decimal(String column, BigDecimal min, BigDecimal max) {
			String value = row.cells().getOrDefault(column, "");
			try {
				BigDecimal number = new BigDecimal(value);
				if (number.compareTo(min) < 0 || number.compareTo(max) > 0) {
					problem(column, "must be between " + min + " and " + max + " but was " + value);
					return null;
				}
				return number;
			}
			catch (NumberFormatException e) {
				problem(column, "must be a number between " + min + " and " + max + " but was '" + abbreviate(value) + "'");
				return null;
			}
		}

		/** An optional column falls back to {@code fallback}; with a null fallback the column is required. */
		Integer integer(String column, int min, int max, Integer fallback) {
			String value = row.cells().getOrDefault(column, "");
			if (value.isEmpty() && fallback != null) {
				return fallback;
			}
			try {
				int number = Integer.parseInt(value);
				if (number < min || number > max) {
					problem(column, "must be between " + min + " and " + max + " but was " + value);
					return null;
				}
				return number;
			}
			catch (NumberFormatException e) {
				problem(column, "must be a whole number but was '" + abbreviate(value) + "'");
				return null;
			}
		}

		Long longValue(String column, long min, long max) {
			String value = row.cells().getOrDefault(column, "");
			try {
				long number = Long.parseLong(value);
				if (number < min || number > max) {
					problem(column, "must be at least " + min + " but was " + value);
					return null;
				}
				return number;
			}
			catch (NumberFormatException e) {
				problem(column, "must be a whole number of paise but was '" + abbreviate(value) + "'");
				return null;
			}
		}

		private String limited(String column, String value, int maxLength) {
			if (value.length() > maxLength) {
				problem(column, "is " + value.length() + " characters long but the limit is " + maxLength);
				return null;
			}
			return value;
		}
	}
}
