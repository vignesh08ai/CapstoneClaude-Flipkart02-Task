import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Generates the seed catalogue as tab-separated files (about 500 products, 7 categories, 6 sellers).
 * Deterministic: the same output every run. Run from the backend directory:
 *
 *   java tools/GenerateSeed.java
 *
 * All brands, sellers and products are fictional. Hindi text is machine-generated from word lists and
 * must be reviewed by a Hindi speaker before release (decision D-14).
 */
public class GenerateSeed {

	static final int PRODUCTS_PER_CATEGORY = 72;
	static final Random RND = new Random(42);

	record Type(String en, String hi) {
	}

	record Category(String slug, String[] brands, Type[] types, String[] sizes, String[] colours,
			int minRupees, int maxRupees, String[][] specs) {
	}

	static final Type[] ADJECTIVES = { new Type("Classic", "क्लासिक"), new Type("Premium", "प्रीमियम"),
			new Type("Everyday", "रोज़मर्रा"), new Type("Ultra", "अल्ट्रा"), new Type("Smart", "स्मार्ट"),
			new Type("Eco", "इको"), new Type("Pro", "प्रो"), new Type("Lite", "लाइट") };

	static final String[] SELLERS = { "Metro Retail Pvt Ltd", "BlueOak Traders", "Sunrise Wholesale",
			"Kaveri Enterprises", "Northstar Online", "Lotus Home Mart" };

	static final String[] COLOURS = { "Black", "White", "Blue", "Red", "Green", "Grey", "Navy", "Maroon" };

	static final Category[] CATEGORIES = {
			new Category("fashion",
					new String[] { "Urbanwave", "Threadline", "Kiraya", "Westfold", "Nilgiri Wear", "Orchid & Co" },
					new Type[] { new Type("T-Shirt", "टी-शर्ट"), new Type("Shirt", "शर्ट"), new Type("Jeans", "जींस"),
							new Type("Kurta", "कुर्ता"), new Type("Saree", "साड़ी"), new Type("Dress", "ड्रेस"),
							new Type("Jacket", "जैकेट"), new Type("Sneakers", "स्नीकर्स"),
							new Type("Sandals", "सैंडल"), new Type("Hoodie", "हुडी"),
							new Type("Track Pants", "ट्रैक पैंट"), new Type("Handbag", "हैंडबैग") },
					new String[] { "S", "M", "L", "XL" }, COLOURS, 399, 4999,
					new String[][] { { "Fabric", "Cotton", "Polyester", "Linen", "Denim" },
							{ "Fit", "Regular", "Slim", "Relaxed" }, { "Care", "Machine wash", "Hand wash" } }),
			new Category("electronics",
					new String[] { "Voltix", "Sonara", "Pixelon", "Gridwave", "Aerobyte", "Lumina" },
					new Type[] { new Type("Bluetooth Speaker", "ब्लूटूथ स्पीकर"), new Type("Headphones", "हेडफोन"),
							new Type("Smart Watch", "स्मार्ट वॉच"), new Type("Power Bank", "पावर बैंक"),
							new Type("Laptop", "लैपटॉप"), new Type("Tablet", "टैबलेट"),
							new Type("LED Monitor", "एलईडी मॉनिटर"), new Type("Wireless Mouse", "वायरलेस माउस"),
							new Type("Keyboard", "कीबोर्ड"), new Type("Webcam", "वेबकैम"),
							new Type("Smart TV", "स्मार्ट टीवी"), new Type("Earbuds", "ईयरबड्स") },
					new String[] { "Standard", "Plus", "Max" }, COLOURS, 599, 79999,
					new String[][] { { "Warranty", "1 Year", "2 Years" },
							{ "Connectivity", "Bluetooth 5.3", "USB-C", "Wi-Fi 6" },
							{ "Power", "Rechargeable", "Mains powered" } }),
			new Category("mobiles",
					new String[] { "Nexora", "Vantix", "Orbitel", "Kyrotech", "Zephyra", "Altura" },
					new Type[] { new Type("5G Smartphone", "5जी स्मार्टफोन"),
							new Type("Feature Phone", "फीचर फोन"), new Type("Gaming Smartphone", "गेमिंग स्मार्टफोन"),
							new Type("Rugged Smartphone", "रग्ड स्मार्टफोन"),
							new Type("Foldable Smartphone", "फोल्डेबल स्मार्टफोन"),
							new Type("Camera Smartphone", "कैमरा स्मार्टफोन"),
							new Type("Budget Smartphone", "बजट स्मार्टफोन"), new Type("Mobile Case", "मोबाइल कवर"),
							new Type("Screen Guard", "स्क्रीन गार्ड"), new Type("Fast Charger", "फास्ट चार्जर"),
							new Type("USB Cable", "यूएसबी केबल"),
							new Type("Car Mobile Holder", "कार मोबाइल होल्डर") },
					new String[] { "64 GB", "128 GB", "256 GB" }, COLOURS, 199, 89999,
					new String[][] { { "RAM", "4 GB", "6 GB", "8 GB", "12 GB" },
							{ "Battery", "4500 mAh", "5000 mAh", "6000 mAh" },
							{ "Display", "6.1 inch", "6.5 inch", "6.7 inch" } }),
			new Category("home-furniture",
					new String[] { "Hearthly", "Casaverde", "Oakmere", "Nestwell", "Ambera", "Woodcraft Co" },
					new Type[] { new Type("Sofa", "सोफा"), new Type("Bed Sheet", "बेडशीट"),
							new Type("Curtains", "पर्दे"), new Type("Dinner Set", "डिनर सेट"),
							new Type("Pressure Cooker", "प्रेशर कुकर"), new Type("Mixer Grinder", "मिक्सर ग्राइंडर"),
							new Type("Wall Clock", "दीवार घड़ी"), new Type("Study Table", "स्टडी टेबल"),
							new Type("Office Chair", "ऑफिस चेयर"), new Type("Bookshelf", "बुकशेल्फ"),
							new Type("Table Lamp", "टेबल लैंप"), new Type("Mattress", "गद्दा") },
					new String[] { "Small", "Medium", "Large" }, COLOURS, 299, 29999,
					new String[][] { { "Material", "Wood", "Steel", "Cotton", "Ceramic" },
							{ "Warranty", "6 Months", "1 Year", "2 Years" },
							{ "Assembly", "Required", "Not required" } }),
			new Category("books",
					new String[] { "Lighthouse Press", "Banyan Books", "Indigo Pages", "Sapphire Publishing",
							"Deccan Reads", "Maple Leaf Press" },
					new Type[] { new Type("Novel", "उपन्यास"), new Type("Cookbook", "कुकबुक"),
							new Type("Biography", "जीवनी"), new Type("Self-Help Guide", "सेल्फ-हेल्प गाइड"),
							new Type("Children's Storybook", "बच्चों की कहानियाँ"),
							new Type("History Book", "इतिहास की किताब"),
							new Type("Science Primer", "विज्ञान की प्रारंभिक पुस्तक"),
							new Type("Poetry Collection", "कविता संग्रह"), new Type("Travel Guide", "यात्रा गाइड"),
							new Type("Exam Guide", "परीक्षा गाइड"), new Type("Comic Collection", "कॉमिक संग्रह"),
							new Type("Business Handbook", "बिज़नेस हैंडबुक") },
					new String[] { "Paperback", "Hardcover" }, new String[] { "" }, 99, 1499,
					new String[][] { { "Language", "English", "Hindi" }, { "Pages", "180", "256", "320", "412" },
							{ "Publisher country", "India" } }),
			new Category("beauty-personal-care",
					new String[] { "Glowleaf", "Aureo", "Petalia", "Veda Botanics", "Lumea", "Nuvo Care" },
					new Type[] { new Type("Face Wash", "फेस वॉश"), new Type("Moisturiser", "मॉइस्चराइज़र"),
							new Type("Sunscreen", "सनस्क्रीन"), new Type("Shampoo", "शैम्पू"),
							new Type("Hair Oil", "हेयर ऑयल"), new Type("Lipstick", "लिपस्टिक"),
							new Type("Perfume", "परफ्यूम"), new Type("Body Lotion", "बॉडी लोशन"),
							new Type("Face Serum", "फेस सीरम"), new Type("Beard Oil", "बियर्ड ऑयल"),
							new Type("Hand Cream", "हैंड क्रीम"), new Type("Kajal", "काजल") },
					new String[] { "50 ml", "100 ml", "250 ml" }, new String[] { "" }, 99, 1999,
					new String[][] { { "Skin type", "All skin types", "Dry", "Oily", "Sensitive" },
							{ "Dermatologically tested", "Yes" }, { "Cruelty free", "Yes", "No" } }),
			new Category("grocery-perishables",
					new String[] { "Harvest Hearth", "Green Meadow", "Spice Route", "Golden Grain", "Fresh Fields",
							"Annapurna Pantry" },
					new Type[] { new Type("Basmati Rice", "बासमती चावल"),
							new Type("Whole Wheat Flour", "गेहूं का आटा"), new Type("Toor Dal", "तूर दाल"),
							new Type("Masala Tea", "मसाला चाय"), new Type("Ground Coffee", "ग्राउंड कॉफ़ी"),
							new Type("Cooking Oil", "खाना पकाने का तेल"), new Type("Turmeric Powder", "हल्दी पाउडर"),
							new Type("Honey", "शहद"), new Type("Peanut Butter", "पीनट बटर"),
							new Type("Rolled Oats", "ओट्स"), new Type("Mixed Nuts", "मिक्स्ड नट्स"),
							new Type("Ghee", "घी") },
					new String[] { "250 g", "500 g", "1 kg" }, new String[] { "" }, 49, 899,
					new String[][] { { "Shelf life", "6 months", "12 months" }, { "Diet", "Vegetarian" },
							{ "Storage", "Store in a cool, dry place" } }) };

	public static void main(String[] args) throws IOException {
		Path out = Path.of("src/main/resources/seed");
		Files.createDirectories(out);

		List<String> products = new ArrayList<>();
		List<String> variants = new ArrayList<>();
		List<String> translations = new ArrayList<>();
		products.add(row("ref", "category", "brand", "seller", "title", "description", "specs_json", "rating",
				"rating_count", "images", "listed_days_ago"));
		variants.add(row("product_ref", "sku", "size", "colour", "mrp_paise", "price_paise", "stock", "images"));
		translations.add(row("product_ref", "locale", "title", "description"));

		int counter = 0;
		for (Category cat : CATEGORIES) {
			Set<String> used = new HashSet<>();
			int made = 0;
			while (made < PRODUCTS_PER_CATEGORY) {
				String brand = cat.brands[RND.nextInt(cat.brands.length)];
				Type type = cat.types[RND.nextInt(cat.types.length)];
				Type adj = ADJECTIVES[RND.nextInt(ADJECTIVES.length)];
				String key = brand + "|" + adj.en + "|" + type.en;
				if (!used.add(key)) {
					continue;
				}
				made++;
				counter++;
				String ref = "P%04d".formatted(counter);
				String title = brand + " " + adj.en + " " + type.en;
				String titleHi = brand + " " + adj.hi + " " + type.hi;
				String seller = SELLERS[RND.nextInt(SELLERS.length)];
				String description = "The " + adj.en + " " + type.en + " from " + brand
						+ " is made for everyday use. Dependable quality, honest pricing and a design that lasts.";
				String descriptionHi = brand + " का " + adj.hi + " " + type.hi
						+ " रोज़ाना इस्तेमाल के लिए बना है। भरोसेमंद गुणवत्ता, सही कीमत और टिकाऊ डिज़ाइन।";

				double rating = Math.round((2.8 + RND.nextDouble() * 2.1) * 10.0) / 10.0;
				int ratingCount = (int) Math.min(5000, Math.round(5 + Math.pow(RND.nextDouble(), 3) * 5000));
				String slugText = URLEncoder.encode(title, StandardCharsets.UTF_8);
				String images = String.join("|",
						"https://placehold.co/600x600/png?text=" + slugText,
						"https://placehold.co/600x600/png?text=" + slugText + "+2",
						"https://placehold.co/600x600/png?text=" + slugText + "+3");

				products.add(row(ref, cat.slug, brand, seller, title, description, specs(cat),
						String.valueOf(rating), String.valueOf(ratingCount), images,
						String.valueOf(RND.nextInt(365))));
				translations.add(row(ref, "hi", titleHi, descriptionHi));

				// Variants: every size, up to 3 colours (or just one when the category has no colour).
				int basePrice = cat.minRupees + RND.nextInt(cat.maxRupees - cat.minRupees + 1);
				int discount = RND.nextInt(5) == 0 ? 0 : 5 + RND.nextInt(56);
				List<String> colours = pickColours(cat);
				int v = 0;
				for (String size : cat.sizes) {
					for (String colour : colours) {
						v++;
						int price = Math.max(1, basePrice + (v % 3) * (basePrice / 20));
						int mrp = (int) Math.round(price / (1.0 - discount / 100.0));
						if (mrp < price) {
							mrp = price;
						}
						int stock = RND.nextInt(12) == 0 ? 0 : (RND.nextInt(6) == 0 ? 1 + RND.nextInt(5) : 6 + RND.nextInt(60));
						// Variants that differ in colour get their own pictures (FR-1.5); a product with one
						// colour (or none) shows the product's pictures for every variant. This consumes no
						// random numbers, so the rest of the seed is the same as before.
						String variantImages = colours.size() > 1
								? String.join("|",
										"https://placehold.co/600x600/png?text=" + slugText + "+" + URLEncoder.encode(colour, StandardCharsets.UTF_8),
										"https://placehold.co/600x600/png?text=" + slugText + "+" + URLEncoder.encode(colour, StandardCharsets.UTF_8) + "+2")
								: "";
						variants.add(row(ref, ref + "-V%02d".formatted(v), size, colour,
								String.valueOf(mrp * 100L), String.valueOf(price * 100L), String.valueOf(stock),
								variantImages));
					}
				}
			}
		}

		write(out.resolve("products.tsv"), products);
		write(out.resolve("variants.tsv"), variants);
		write(out.resolve("translations.tsv"), translations);
		System.out.println("Wrote " + (products.size() - 1) + " products, " + (variants.size() - 1)
				+ " variants, " + (translations.size() - 1) + " translations to " + out.toAbsolutePath());
	}

	static List<String> pickColours(Category cat) {
		if (cat.colours.length == 1) {
			return List.of(cat.colours[0]);
		}
		List<String> all = new ArrayList<>(List.of(cat.colours));
		java.util.Collections.shuffle(all, RND);
		return all.subList(0, 1 + RND.nextInt(3));
	}

	/** JSON array of {"name","value"} pairs; values contain no characters that need escaping. */
	static String specs(Category cat) {
		StringBuilder sb = new StringBuilder("[");
		for (int i = 0; i < cat.specs.length; i++) {
			String[] s = cat.specs[i];
			String value = s[1 + RND.nextInt(s.length - 1)];
			if (i > 0) {
				sb.append(',');
			}
			sb.append("{\"name\":\"").append(s[0]).append("\",\"value\":\"").append(value).append("\"}");
		}
		return sb.append(']').toString();
	}

	static String row(String... cells) {
		for (String c : cells) {
			if (c.contains("\t") || c.contains("\n")) {
				throw new IllegalArgumentException("Cell contains tab or newline: " + c);
			}
		}
		return String.join("\t", cells);
	}

	static void write(Path file, List<String> lines) throws IOException {
		Files.write(file, lines, StandardCharsets.UTF_8);
	}
}
