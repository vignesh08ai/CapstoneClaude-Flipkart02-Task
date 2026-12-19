package com.storefront.catalogue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.storefront.catalogue.ProductSearchResponse.BrandFacet;
import com.storefront.catalogue.ProductSearchResponse.CategoryFacet;
import com.storefront.catalogue.ProductSearchResponse.Facets;
import com.storefront.catalogue.ProductSearchResponse.PriceRange;
import com.storefront.catalogue.ProductSearchResponse.ProductSummary;

/**
 * Keyword search and filtering on PostgreSQL. Every user value goes in as a bound parameter;
 * the only text spliced into SQL is fixed fragments chosen from a whitelist.
 *
 * <p>Keyword matching: every word the user typed must appear (as a substring, so "shoe" finds
 * "Shoes") in the title, brand, description or any translated title. This also works for Hindi.
 */
@Repository
class ProductSearchRepository {

	private static final int MAX_TERMS = 8;

	private static final String FROM = """
			FROM product_summary p
			JOIN category c ON c.id = p.category_id
			JOIN brand b ON b.id = p.brand_id
			LEFT JOIN product_translation t ON t.product_id = p.id AND t.locale = :lang
			""";

	/** Sort whitelist: the request value is only ever used as a key into this map. */
	private static final Map<String, String> ORDER_BY = Map.of(
			"price_asc", "p.min_price_paise ASC, p.id ASC",
			"price_desc", "p.min_price_paise DESC, p.id ASC",
			"rating", "p.avg_rating DESC, p.rating_count DESC, p.id ASC",
			"newest", "p.created_at DESC, p.id DESC");

	private static final String RELEVANCE_ORDER = """
			(CASE WHEN lower(p.title) = :qlower THEN 100
			      WHEN p.title ILIKE :qprefix THEN 60
			      WHEN p.title ILIKE :qfull THEN 40
			      WHEN b.name ILIKE :qfull THEN 20
			      ELSE 0 END) DESC,
			p.avg_rating DESC, p.rating_count DESC, p.id ASC
			""";

	private final JdbcClient jdbc;

	ProductSearchRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	ProductSearchResponse search(ProductSearchRequest req) {
		Map<String, Object> params = new HashMap<>();
		params.put("lang", req.lang());
		List<Condition> conditions = conditions(req, params);

		String where = where(conditions, Set.of());
		long total = jdbc.sql("SELECT count(*) " + FROM + where).params(params).query(Long.class).single();

		String orderBy = "relevance".equals(req.sort()) ? RELEVANCE_ORDER : ORDER_BY.get(req.sort());
		Map<String, Object> pageParams = new HashMap<>(params);
		pageParams.put("limit", req.size());
		pageParams.put("offset", (long) req.page() * req.size());

		List<ProductSummary> items = jdbc.sql("""
				SELECT p.id, COALESCE(t.title, p.title) AS title, b.name AS brand, c.slug AS category_slug,
				       p.image_url, p.min_price_paise, p.max_price_paise, p.mrp_paise,
				       p.avg_rating, p.rating_count, (p.total_stock > 0) AS in_stock,
				       (c.return_window_days > 0) AS returnable
				""" + FROM + where + " ORDER BY " + orderBy + " LIMIT :limit OFFSET :offset")
			.params(pageParams)
			.query((rs, i) -> {
				long price = rs.getLong("min_price_paise");
				long mrp = rs.getLong("mrp_paise");
				return new ProductSummary(rs.getLong("id"), rs.getString("title"), rs.getString("brand"),
						rs.getString("category_slug"), rs.getString("image_url"), price,
						rs.getLong("max_price_paise"), mrp, discountPercent(mrp, price),
						rs.getDouble("avg_rating"), rs.getInt("rating_count"), rs.getBoolean("in_stock"),
						rs.getBoolean("returnable"));
			})
			.list();

		int totalPages = (int) ((total + req.size() - 1) / req.size());
		return new ProductSearchResponse(items, req.page(), req.size(), total, totalPages,
				facets(conditions, params));
	}

	/**
	 * Each facet is counted with every filter applied except its own, so the user can still see
	 * and switch to other categories or brands.
	 */
	private Facets facets(List<Condition> conditions, Map<String, Object> params) {
		List<CategoryFacet> categories = jdbc.sql("""
				SELECT c.slug, c.name, count(*) AS n
				""" + FROM + where(conditions, Set.of("category")) + " GROUP BY c.slug, c.name ORDER BY n DESC, c.name")
			.params(params)
			.query((rs, i) -> new CategoryFacet(rs.getString("slug"), rs.getString("name"), rs.getLong("n")))
			.list();

		List<BrandFacet> brands = jdbc.sql("""
				SELECT b.id, b.name, count(*) AS n
				""" + FROM + where(conditions, Set.of("brand")) + " GROUP BY b.id, b.name ORDER BY n DESC, b.name")
			.params(params)
			.query((rs, i) -> new BrandFacet(rs.getLong("id"), rs.getString("name"), rs.getLong("n")))
			.list();

		PriceRange range = jdbc.sql("SELECT min(p.min_price_paise) AS lo, max(p.min_price_paise) AS hi "
				+ FROM + where(conditions, Set.of("price")))
			.params(params)
			.query((rs, i) -> new PriceRange(rs.getObject("lo", Long.class), rs.getObject("hi", Long.class)))
			.single();

		return new Facets(categories, brands, range);
	}

	// ---- condition building ----

	private record Condition(String key, String sql) {
	}

	private static List<Condition> conditions(ProductSearchRequest req, Map<String, Object> params) {
		List<Condition> list = new ArrayList<>();

		if (req.q() != null) {
			String[] terms = Arrays.stream(req.q().toLowerCase(Locale.ROOT).split("\\s+"))
				.filter(s -> !s.isEmpty())
				.limit(MAX_TERMS)
				.toArray(String[]::new);
			StringBuilder sql = new StringBuilder();
			for (int i = 0; i < terms.length; i++) {
				String name = "term" + i;
				params.put(name, like(terms[i]));
				if (i > 0) {
					sql.append(" AND ");
				}
				sql.append("(p.title ILIKE :").append(name)
					.append(" OR b.name ILIKE :").append(name)
					.append(" OR p.description ILIKE :").append(name)
					.append(" OR EXISTS (SELECT 1 FROM product_translation tt WHERE tt.product_id = p.id AND tt.title ILIKE :")
					.append(name).append("))");
			}
			list.add(new Condition("q", sql.toString()));
			String phrase = String.join(" ", terms);
			params.put("qlower", phrase);
			params.put("qprefix", escape(phrase) + "%");
			params.put("qfull", like(phrase));
		}
		if (!req.category().isEmpty()) {
			params.put("categories", req.category());
			list.add(new Condition("category", "c.slug IN (:categories)"));
		}
		if (!req.brand().isEmpty()) {
			params.put("brands", req.brand());
			list.add(new Condition("brand", "b.id IN (:brands)"));
		}
		if (req.minPricePaise() != null) {
			params.put("minPrice", req.minPricePaise());
			list.add(new Condition("price", "p.min_price_paise >= :minPrice"));
		}
		if (req.maxPricePaise() != null) {
			params.put("maxPrice", req.maxPricePaise());
			list.add(new Condition("price", "p.min_price_paise <= :maxPrice"));
		}
		if (req.minRating() != null) {
			params.put("minRating", req.minRating());
			list.add(new Condition("rating", "p.avg_rating >= :minRating"));
		}
		if (Boolean.TRUE.equals(req.inStock())) {
			list.add(new Condition("stock", "p.total_stock > 0"));
		}
		return list;
	}

	private static String where(List<Condition> conditions, Set<String> exclude) {
		String joined = conditions.stream()
			.filter(c -> !exclude.contains(c.key()))
			.map(Condition::sql)
			.collect(Collectors.joining(" AND "));
		return joined.isEmpty() ? "" : "WHERE " + joined + " ";
	}

	private static String like(String term) {
		return "%" + escape(term) + "%";
	}

	/** Escapes LIKE wildcards so "100%" searches for the text, not a pattern. */
	private static String escape(String s) {
		return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}

	static int discountPercent(long mrp, long price) {
		if (mrp <= 0 || price >= mrp) {
			return 0;
		}
		return (int) Math.round((mrp - price) * 100.0 / mrp);
	}
}
