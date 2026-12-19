package com.storefront.cart;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.storefront.inventory.Shortage;
import com.storefront.pricing.Coupon;
import com.storefront.pricing.CouponProblem;
import com.storefront.pricing.Pricing;

/**
 * What the order module may do with a guest's cart (T23). It is the only way in: the order code never reads cart
 * tables itself, and the prices come from the same pricing run as the cart screen, so the cart and the order can
 * never disagree (decisions D-35, D-40).
 */
@Service
public class CartForCheckout {

	/** One cart line as priced now, with everything an order line copies from it. */
	public record Line(long variantId, long productId, String title, String sku, String size, String colour,
			String imageUrl, long sellerId, String sellerName, int quantity, long unitPricePaise, long mrpPaise,
			long linePricePaise, long couponSharePaise, int returnWindowDays) {
	}

	/**
	 * The cart priced from the database right now. {@code coupon} is the coupon on the cart (null when none) and
	 * {@code couponProblem} says why it cannot be used (null when it can, or when there is none).
	 */
	public record Snapshot(List<Line> lines, List<Pricing.Shipment> shipments, Pricing.Totals totals, Coupon coupon,
			CouponProblem couponProblem) {

		public boolean isEmpty() {
			return lines.isEmpty();
		}
	}

	private final CartRepository repository;
	private final CartService service;

	CartForCheckout(CartRepository repository, CartService service) {
		this.repository = repository;
		this.service = service;
	}

	/**
	 * Locks the session's cart until the surrounding order transaction ends, then prices it. The lock makes two
	 * placements from one cart (two tabs, a double click with different keys) take turns: the second finds the
	 * cart already emptied by the first (decision D-41).
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Snapshot lockAndRead(UUID sessionId, String lang) {
		repository.lockCart(sessionId);
		CartService.PricedCart priced = service.pricedFully(sessionId, repository.lines(sessionId, lang, CartService.MAX_QUANTITY_PER_LINE));
		Map<Long, Pricing.PricedLine> byVariant = priced.pricing().lines().stream()
			.collect(Collectors.toMap(Pricing.PricedLine::variantId, Function.identity()));
		List<Line> lines = priced.rows().stream().map(r -> {
			Pricing.PricedLine p = byVariant.get(r.variantId());
			return new Line(r.variantId(), r.productId(), r.title(), r.sku(), r.size(), r.colour(), r.imageUrl(), r.sellerId(),
					r.sellerName(), r.quantity(), r.unitPricePaise(), r.mrpPaise(), p.linePricePaise(), p.couponSharePaise(),
					r.returnWindowDays());
		}).toList();
		return new Snapshot(lines, priced.pricing().shipments(), priced.pricing().totals(), priced.coupon().orElse(null),
				priced.couponProblem().orElse(null));
	}

	/** Empties the cart and removes its coupon after an order was placed from it. Runs in the order transaction. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void clear(UUID sessionId) {
		repository.clear(sessionId);
	}

	/**
	 * Makes the cart match the shelf after an order was refused for lack of stock (FR-3.4): a line that wants more
	 * than is left is lowered to what is left; a line with nothing left is removed. Never raises a quantity.
	 * Runs in its own transaction, because the order transaction was rolled back.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void adjustToStock(UUID sessionId, List<Shortage> shortages) {
		for (Shortage s : shortages) {
			repository.fitLineToStock(sessionId, s.variantId(), s.available());
		}
		repository.touch(sessionId);
	}
}
