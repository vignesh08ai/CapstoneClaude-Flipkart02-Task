package com.storefront.testsupport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Builds catalogue import files for tests, so each test controls exactly what is in the database.
 * Files are written in the same tab-separated format the importer reads.
 */
public class CatalogueFixture {

	private final List<String> products = new ArrayList<>(List.of(row("ref", "category", "brand", "seller", "title",
			"description", "specs_json", "rating", "rating_count", "images", "listed_days_ago")));
	private final List<String> variants = new ArrayList<>(
			List.of(row("product_ref", "sku", "size", "colour", "mrp_paise", "price_paise", "stock", "images")));
	private final List<String> translations = new ArrayList<>(
			List.of(row("product_ref", "locale", "title", "description")));

	public CatalogueFixture product(String ref, String category, String brand, String seller, String title,
			String description, String specsJson, String rating, int ratingCount, int daysAgo) {
		products.add(row(ref, category, brand, seller, title, description, specsJson, rating,
				String.valueOf(ratingCount), "https://img.test/" + ref + "-1.png|https://img.test/" + ref + "-2.png",
				String.valueOf(daysAgo)));
		return this;
	}

	public CatalogueFixture variant(String ref, String sku, String size, String colour, long mrpPaise,
			long pricePaise, int stock) {
		return variant(ref, sku, size, colour, mrpPaise, pricePaise, stock, "");
	}

	/** {@code images} are URLs separated by {@code |}: pictures shown only for this variant (FR-1.5). */
	public CatalogueFixture variant(String ref, String sku, String size, String colour, long mrpPaise,
			long pricePaise, int stock, String images) {
		variants.add(row(ref, sku, size, colour, String.valueOf(mrpPaise), String.valueOf(pricePaise),
				String.valueOf(stock), images));
		return this;
	}

	public CatalogueFixture translation(String ref, String locale, String title, String description) {
		translations.add(row(ref, locale, title, description));
		return this;
	}

	public Path writeTo(Path dir) throws IOException {
		Files.write(dir.resolve("products.tsv"), products, StandardCharsets.UTF_8);
		Files.write(dir.resolve("variants.tsv"), variants, StandardCharsets.UTF_8);
		Files.write(dir.resolve("translations.tsv"), translations, StandardCharsets.UTF_8);
		return dir;
	}

	/** Import location string for the importer. */
	public static String location(Path dir) {
		return dir.toUri().toString();
	}

	public static void resetCatalogue(JdbcClient jdbc) {
		jdbc.sql("TRUNCATE product, brand, seller RESTART IDENTITY CASCADE").update();
	}

	private static String row(String... cells) {
		return String.join("\t", cells);
	}

	/**
	 * Eight sellable products plus one with no variants. Designed so each filter and sort has a
	 * known answer; see ProductSearchIT.
	 */
	public static CatalogueFixture standard() {
		String specs = "[{\"name\":\"Fabric\",\"value\":\"Cotton\"},{\"name\":\"Fit\",\"value\":\"Regular\"}]";
		return new CatalogueFixture()
			.product("P1", "fashion", "Urbanwave", "Metro Retail", "Urbanwave Classic T-Shirt",
					"Soft everyday tee.", specs, "4.5", 100, 1)
			.variant("P1", "P1-M", "M", "Black", 99900, 49900, 10, "https://img.test/P1-M-1.png|https://img.test/P1-M-2.png")
			.variant("P1", "P1-L", "L", "Black", 99900, 54900, 3)
			.translation("P1", "hi", "अर्बनवेव क्लासिक टी-शर्ट", "रोज़ाना पहनने के लिए नरम टी-शर्ट।")
			.product("P2", "fashion", "Urbanwave", "BlueOak", "Urbanwave Premium Jeans", "Slim fit denim.", "[]",
					"4.0", 50, 2)
			.variant("P2", "P2-32", "32", "Blue", 199900, 199900, 5)
			.product("P3", "electronics", "Voltix", "Metro Retail", "Voltix Pro Headphones", "Over-ear sound.", "[]",
					"3.2", 20, 3)
			.variant("P3", "P3-BLK", "", "Black", 249900, 149900, 0)
			.product("P4", "electronics", "Sonara", "Northstar", "Sonara Smart Watch", "Tracks your day.", "[]",
					"4.8", 300, 4)
			.variant("P4", "P4-STD", "Standard", "Grey", 499900, 399900, 20)
			.product("P5", "mobiles", "Nexora", "Northstar", "Nexora 5G Smartphone", "Fast and light.", "[]",
					"4.4", 900, 5)
			.variant("P5", "P5-128", "128 GB", "Blue", 2299900, 1999900, 7)
			.product("P6", "books", "Lighthouse Press", "BlueOak", "Lighthouse Press Novel", "A gripping story.", "[]",
					"4.9", 12, 6)
			.variant("P6", "P6-PB", "Paperback", "", 39900, 29900, 15)
			.product("P7", "grocery-perishables", "Spice Route", "Lotus Home", "Spice Route Masala Tea",
					"100% pure assam leaves.", "[]", "3.9", 40, 7)
			.variant("P7", "P7-250", "250 g", "", 24900, 19900, 30)
			.product("P8", "fashion", "Kiraya", "Sunrise", "Kiraya Eco Kurta", "Light cotton kurta.", "[]", "4.1", 60,
					8)
			.variant("P8", "P8-M", "M", "Red", 129900, 89900, 9)
			.translation("P8", "hi", "कीराया इको कुर्ता", "हल्का सूती कुर्ता।")
			// No variants: not sellable, must never appear.
			.product("P9", "books", "Banyan Books", "BlueOak", "Banyan Books Draft", "Not ready.", "[]", "0.0", 0, 9);
	}
}
