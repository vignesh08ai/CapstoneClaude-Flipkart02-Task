package com.storefront.catalogue;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.storefront.common.money.Discounts;
import com.storefront.catalogue.ProductDetailResponse.Category;
import com.storefront.catalogue.ProductDetailResponse.Image;
import com.storefront.catalogue.ProductDetailResponse.Seller;
import com.storefront.catalogue.ProductDetailResponse.Spec;
import com.storefront.catalogue.ProductDetailResponse.Variant;

@Repository
class ProductDetailRepository {

	static final int LOW_STOCK_THRESHOLD = 5;

	private final JdbcClient jdbc;

	ProductDetailRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	Optional<ProductDetailResponse> find(long id, String lang) {
		return jdbc.sql("""
				SELECT p.id, COALESCE(t.title, p.title) AS title,
				       COALESCE(t.description, p.description) AS description,
				       b.name AS brand, c.slug AS category_slug, c.name AS category_name,
				       c.return_window_days, s.id AS seller_id, s.name AS seller_name,
				       p.avg_rating, p.rating_count
				FROM product p
				JOIN category c ON c.id = p.category_id
				JOIN brand b ON b.id = p.brand_id
				JOIN seller s ON s.id = p.seller_id
				LEFT JOIN product_translation t ON t.product_id = p.id AND t.locale = :lang
				WHERE p.id = :id
				  AND EXISTS (SELECT 1 FROM variant v WHERE v.product_id = p.id)
				""")
			.param("id", id)
			.param("lang", lang)
			.query((rs, i) -> new ProductDetailResponse(rs.getLong("id"), rs.getString("title"),
					rs.getString("description"), rs.getString("brand"),
					new Category(rs.getString("category_slug"), rs.getString("category_name")),
					new Seller(rs.getLong("seller_id"), rs.getString("seller_name")), specs(id),
					rs.getDouble("avg_rating"), rs.getInt("rating_count"), rs.getInt("return_window_days"),
					rs.getInt("return_window_days") > 0, images(id), variants(id)))
			.optional();
	}

	private List<Spec> specs(long productId) {
		return jdbc.sql("""
				SELECT e ->> 'name' AS name, e ->> 'value' AS value
				FROM product p, jsonb_array_elements(p.specs) WITH ORDINALITY AS x(e, n)
				WHERE p.id = :id
				ORDER BY n
				""")
			.param("id", productId)
			.query((rs, i) -> new Spec(rs.getString("name"), rs.getString("value")))
			.list();
	}

	private List<Image> images(long productId) {
		return jdbc.sql("SELECT url, alt, variant_id FROM product_image WHERE product_id = :id ORDER BY position, id")
			.param("id", productId)
			.query((rs, i) -> new Image(rs.getString("url"), rs.getString("alt"), (Long) rs.getObject("variant_id")))
			.list();
	}

	private List<Variant> variants(long productId) {
		return jdbc.sql("""
				SELECT v.id, v.sku, v.size, v.colour, v.price_paise, v.mrp_paise,
				       COALESCE(i.available, 0) AS available
				FROM variant v
				LEFT JOIN inventory i ON i.variant_id = v.id
				WHERE v.product_id = :id
				ORDER BY v.price_paise, v.id
				""")
			.param("id", productId)
			.query((rs, i) -> {
				int available = rs.getInt("available");
				long price = rs.getLong("price_paise");
				long mrp = rs.getLong("mrp_paise");
				return new Variant(rs.getLong("id"), rs.getString("sku"), rs.getString("size"),
						rs.getString("colour"), price, mrp, Discounts.percentOff(mrp, price),
						available > 0, available > 0 && available <= LOW_STOCK_THRESHOLD);
			})
			.list();
	}
}
