package com.storefront.catalogue.importer;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loads catalogue data from tab-separated files in a directory (a {@code classpath:} or
 * {@code file:} location). The same format serves the generated seed data and a real catalogue
 * later. Import is idempotent: products are matched on {@code ref}, variants on {@code sku},
 * so running it twice never duplicates anything. Existing stock levels are not overwritten.
 *
 * <p>Files (first line is a header; no tabs or line breaks inside values):
 * <ul>
 * <li>{@code products.tsv}: ref, category, brand, seller, title, description, specs_json, rating,
 * rating_count, images, listed_days_ago. {@code images} are URLs separated by {@code |}.</li>
 * <li>{@code variants.tsv}: product_ref, sku, size, colour, mrp_paise, price_paise, stock</li>
 * <li>{@code translations.tsv}: product_ref, locale, title, description (optional file)</li>
 * </ul>
 */
@Service
public class CatalogueImporter {

	private static final Logger log = LoggerFactory.getLogger(CatalogueImporter.class);

	private final JdbcClient jdbc;
	private final ResourceLoader resources;

	CatalogueImporter(JdbcClient jdbc, ResourceLoader resources) {
		this.jdbc = jdbc;
		this.resources = resources;
	}

	public record Result(int products, int variants, int translations) {
	}

	@Transactional
	public Result importFrom(String location) {
		String base = location.endsWith("/") ? location : location + "/";

		Map<String, Long> productIds = new HashMap<>();
		int products = 0;
		for (Map<String, String> row : read(base + "products.tsv", true)) {
			productIds.put(row.get("ref"), upsertProduct(row));
			products++;
		}

		int variants = 0;
		for (Map<String, String> row : read(base + "variants.tsv", true)) {
			upsertVariant(productId(productIds, row.get("product_ref")), row);
			variants++;
		}

		int translations = 0;
		for (Map<String, String> row : read(base + "translations.tsv", false)) {
			jdbc.sql("""
					INSERT INTO product_translation (product_id, locale, title, description)
					VALUES (:pid, :locale, :title, :description)
					ON CONFLICT (product_id, locale) DO UPDATE
					SET title = EXCLUDED.title, description = EXCLUDED.description
					""")
				.param("pid", productId(productIds, row.get("product_ref")))
				.param("locale", row.get("locale"))
				.param("title", row.get("title"))
				.param("description", row.get("description"))
				.update();
			translations++;
		}

		log.info("Catalogue import from {}: {} products, {} variants, {} translations", location, products,
				variants, translations);
		return new Result(products, variants, translations);
	}

	private long upsertProduct(Map<String, String> r) {
		long categoryId = jdbc.sql("SELECT id FROM category WHERE slug = :slug")
			.param("slug", r.get("category"))
			.query(Long.class)
			.optional()
			.orElseThrow(() -> new IllegalArgumentException("Unknown category: " + r.get("category")));
		long brandId = lookupOrCreate("brand", r.get("brand"));
		long sellerId = lookupOrCreate("seller", r.get("seller"));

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
			.param("ref", r.get("ref"))
			.param("category", categoryId)
			.param("brand", brandId)
			.param("seller", sellerId)
			.param("title", r.get("title"))
			.param("description", r.get("description"))
			.param("specs", blankTo(r.get("specs_json"), "[]"))
			.param("rating", new java.math.BigDecimal(r.get("rating")))
			.param("ratingCount", Integer.parseInt(r.get("rating_count")))
			.param("daysAgo", Integer.parseInt(blankTo(r.get("listed_days_ago"), "0")))
			.query(Long.class)
			.single();

		// Images are replaced as a set so a changed file is reflected exactly.
		jdbc.sql("DELETE FROM product_image WHERE product_id = :id").param("id", id).update();
		String images = r.get("images");
		if (images != null && !images.isBlank()) {
			String[] urls = images.split("\\|");
			for (int i = 0; i < urls.length; i++) {
				jdbc.sql("INSERT INTO product_image (product_id, url, alt, position) VALUES (:id, :url, :alt, :pos)")
					.param("id", id)
					.param("url", urls[i].trim())
					.param("alt", r.get("title") + " - image " + (i + 1))
					.param("pos", i)
					.update();
			}
		}
		return id;
	}

	private void upsertVariant(long productId, Map<String, String> r) {
		long variantId = jdbc.sql("""
				INSERT INTO variant (product_id, sku, size, colour, mrp_paise, price_paise)
				VALUES (:pid, :sku, :size, :colour, :mrp, :price)
				ON CONFLICT (sku) DO UPDATE SET
				    product_id = EXCLUDED.product_id, size = EXCLUDED.size, colour = EXCLUDED.colour,
				    mrp_paise = EXCLUDED.mrp_paise, price_paise = EXCLUDED.price_paise
				RETURNING id
				""")
			.param("pid", productId)
			.param("sku", r.get("sku"))
			.param("size", blankToNull(r.get("size")))
			.param("colour", blankToNull(r.get("colour")))
			.param("mrp", Long.parseLong(r.get("mrp_paise")))
			.param("price", Long.parseLong(r.get("price_paise")))
			.query(Long.class)
			.single();

		// Stock is only set for new variants; re-importing must not reset live inventory.
		jdbc.sql("""
				INSERT INTO inventory (variant_id, available) VALUES (:id, :stock)
				ON CONFLICT (variant_id) DO NOTHING
				""")
			.param("id", variantId)
			.param("stock", Integer.parseInt(r.get("stock")))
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

	private static long productId(Map<String, Long> ids, String ref) {
		Long id = ids.get(ref);
		if (id == null) {
			throw new IllegalArgumentException("Unknown product_ref: " + ref);
		}
		return id;
	}

	private List<Map<String, String>> read(String location, boolean required) {
		Resource resource = resources.getResource(location);
		if (!resource.exists()) {
			if (required) {
				throw new IllegalArgumentException("Missing import file: " + location);
			}
			return List.of();
		}
		try (BufferedReader reader = new BufferedReader(
				new java.io.InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
			String headerLine = reader.readLine();
			if (headerLine == null) {
				return List.of();
			}
			String[] header = headerLine.split("\t", -1);
			List<Map<String, String>> rows = new ArrayList<>();
			String line;
			int lineNo = 1;
			while ((line = reader.readLine()) != null) {
				lineNo++;
				if (line.isBlank()) {
					continue;
				}
				String[] cells = line.split("\t", -1);
				if (cells.length != header.length) {
					throw new IllegalArgumentException("%s line %d: expected %d columns but found %d"
						.formatted(location, lineNo, header.length, cells.length));
				}
				Map<String, String> row = new HashMap<>();
				for (int i = 0; i < header.length; i++) {
					row.put(header[i], cells[i]);
				}
				rows.add(row);
			}
			return rows;
		}
		catch (IOException e) {
			throw new UncheckedIOException("Could not read " + location, e);
		}
	}

	private static String blankToNull(String s) {
		return s == null || s.isBlank() ? null : s;
	}

	private static String blankTo(String s, String fallback) {
		return s == null || s.isBlank() ? fallback : s;
	}
}
