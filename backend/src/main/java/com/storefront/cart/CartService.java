package com.storefront.cart;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.storefront.cart.CartResponse.CouponStatus;
import com.storefront.cart.CartResponse.Line;
import com.storefront.cart.CartResponse.Problem;
import com.storefront.common.api.ApiException;
import com.storefront.pricing.Coupon;
import com.storefront.pricing.CouponProblem;
import com.storefront.pricing.CouponRepository;
import com.storefront.pricing.CouponRules;
import com.storefront.pricing.Pricing;

/**
 * The guest cart rules (FR-2.1, FR-2.3, FR-2.4, FR-1.6). Writes that would pass the stock or per-line
 * limit are rejected and the cart is left exactly as it was (decision D-25). Every answer carries the priced
 * breakdown (T15, T15a), calculated again from the database each time: the coupon is checked afresh on every
 * read and change, so a coupon that has stopped being valid is shown as such and never silently charged
 * (decision D-31). The coupon's usage count is not touched here; that happens when an order is placed (T23).
 */
@Service
class CartService {

	/** Most units of one variant in a cart (decision D-24). Also capped by stock. */
	static final int MAX_QUANTITY_PER_LINE = 10;
	/** Most different variants in one cart (decision D-24). */
	static final int MAX_LINES = 50;

	private final CartRepository repository;
	private final CouponRepository coupons;
	private final Clock clock;

	CartService(CartRepository repository, CouponRepository coupons, Clock clock) {
		this.repository = repository;
		this.coupons = coupons;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	CartResponse get(UUID sessionId, String lang) {
		return priced(sessionId, repository.lines(sessionId, lang, MAX_QUANTITY_PER_LINE));
	}

	/**
	 * Puts a coupon on the cart, replacing any other (one per cart, FR-2.7). Refused with the reason when the
	 * code is unknown, not valid yet, expired, used up, or the items are below its minimum order value; the cart
	 * is then unchanged. The usage count is not changed (decision D-32).
	 */
	@Transactional
	CartResponse applyCoupon(UUID sessionId, String code, String lang) {
		Coupon coupon = coupons.findByCode(code.trim())
			.orElseThrow(() -> couponError(CouponProblem.NOT_FOUND));
		List<CartRepository.Row> rows = repository.lines(sessionId, lang, MAX_QUANTITY_PER_LINE);
		if (rows.isEmpty()) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "CART_EMPTY", "Add an item to the cart before applying a coupon.");
		}
		CouponRules.check(coupon, itemsValue(rows), clock.instant()).ifPresent(problem -> {
			throw couponError(problem);
		});
		if (!coupons.apply(sessionId, coupon.id())) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "CART_EMPTY", "Add an item to the cart before applying a coupon.");
		}
		return get(sessionId, lang);
	}

	/** Takes the coupon off. Succeeds when there is none. */
	@Transactional
	CartResponse removeCoupon(UUID sessionId, String lang) {
		coupons.remove(sessionId);
		return get(sessionId, lang);
	}

	private CartResponse priced(UUID sessionId, List<CartRepository.Row> rows) {
		return pricedFully(sessionId, rows).response();
	}

	/** Everything the cart screen and the order need from one pricing run, so both use the same numbers (D-35, D-40). */
	record PricedCart(CartResponse response, List<CartRepository.Row> rows, Pricing.Result pricing, Optional<Coupon> coupon,
			Optional<CouponProblem> couponProblem) {
	}

	PricedCart pricedFully(UUID sessionId, List<CartRepository.Row> rows) {
		long itemsValue = itemsValue(rows);
		Optional<Coupon> applied = coupons.appliedTo(sessionId);
		Optional<CouponProblem> problem = applied.flatMap(c -> CouponRules.check(c, itemsValue, clock.instant()));
		Pricing.CouponTerms terms = applied.isPresent() && problem.isEmpty() ? applied.get().terms() : null;

		Pricing.Result result = Pricing.price(rows.stream()
			.map(r -> new Pricing.Line(r.variantId(), r.sellerId(), r.sellerName(), r.unitPricePaise(), r.mrpPaise(), r.quantity()))
			.toList(), terms);

		List<Line> lines = new ArrayList<>(rows.size());
		for (int i = 0; i < rows.size(); i++) {
			CartRepository.Row r = rows.get(i);
			Pricing.PricedLine p = result.lines().get(i);
			lines.add(new Line(r.variantId(), r.productId(), r.title(), r.sku(), r.size(), r.colour(), r.imageUrl(),
					r.imageAlt(), r.unitPricePaise(), r.mrpPaise(), p.percentOff(), r.quantity(), p.linePricePaise(),
					p.lineMrpPaise(), p.couponSharePaise(), r.sellerId(), r.maxQuantity(), r.stockIssue()));
		}
		CouponStatus status = applied
			.map(c -> new CouponStatus(c.code(), problem.isEmpty(), result.totals().couponDiscountPaise(), c.minOrderPaise(),
					problem.map(pr -> new Problem(pr.code(), pr.message())).orElse(null)))
			.orElse(null);
		int count = rows.stream().mapToInt(CartRepository.Row::quantity).sum();
		CartResponse response = new CartResponse(lines, count, MAX_QUANTITY_PER_LINE, status, result.shipments(), result.totals());
		return new PricedCart(response, rows, result, applied, problem);
	}

	private static long itemsValue(List<CartRepository.Row> rows) {
		return rows.stream().mapToLong(r -> Math.multiplyExact(r.unitPricePaise(), (long) r.quantity())).sum();
	}

	private static ApiException couponError(CouponProblem problem) {
		return new ApiException(problem.status(), problem.code(), problem.message());
	}

	@Transactional
	CartResponse add(UUID sessionId, long variantId, int quantity, String lang) {
		CartRepository.Facts facts = repository.facts(sessionId, variantId)
			.orElseThrow(CartService::variantNotFound);
		if (!facts.lineExists() && repository.lineCount(sessionId) >= MAX_LINES) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "CART_FULL",
					"The cart can hold at most " + MAX_LINES + " different items.");
		}
		try {
			repository.ensureCart(sessionId);
		}
		catch (DataIntegrityViolationException e) {
			throw sessionGone();
		}
		if (repository.addOrIncrease(sessionId, variantId, quantity, MAX_QUANTITY_PER_LINE) == 0) {
			// Re-read: the write failed because of a limit, or the variant disappeared in between.
			CartRepository.Facts now = repository.facts(sessionId, variantId).orElseThrow(CartService::variantNotFound);
			throw limitError(now, now.currentQuantity() + quantity);
		}
		repository.touch(sessionId);
		return get(sessionId, lang);
	}

	@Transactional
	CartResponse setQuantity(UUID sessionId, long variantId, int quantity, String lang) {
		if (repository.setQuantity(sessionId, variantId, quantity, MAX_QUANTITY_PER_LINE) == 0) {
			CartRepository.Facts facts = repository.facts(sessionId, variantId)
				.orElseThrow(CartService::itemNotFound);
			if (!facts.lineExists()) {
				throw itemNotFound();
			}
			throw limitError(facts, quantity);
		}
		repository.touch(sessionId);
		return get(sessionId, lang);
	}

	/** Removing a line that is not there is not an error: the cart already looks the way the guest wants. */
	@Transactional
	CartResponse remove(UUID sessionId, long variantId, String lang) {
		repository.removeLine(sessionId, variantId);
		repository.touch(sessionId);
		return get(sessionId, lang);
	}

	@Transactional
	void clear(UUID sessionId) {
		repository.clear(sessionId);
	}

	/** The error for a quantity that was refused: no stock, not enough stock, or over the per-line limit. */
	private static ApiException limitError(CartRepository.Facts facts, int requested) {
		if (facts.available() == 0) {
			return new ApiException(HttpStatus.CONFLICT, "OUT_OF_STOCK", "This item is out of stock and cannot be added to the cart.");
		}
		// The per-line limit is checked first, so "Only N in stock" is only ever said for N below the limit and
		// the exact stock of well-stocked items is not revealed (the product API hides it too).
		if (requested > MAX_QUANTITY_PER_LINE) {
			return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "QUANTITY_LIMIT_EXCEEDED",
					"At most " + MAX_QUANTITY_PER_LINE + " of one item can be bought at a time. The cart was not changed.");
		}
		return new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK",
				"Only " + facts.available() + " in stock. The cart was not changed.");
	}

	private static ApiException variantNotFound() {
		return new ApiException(HttpStatus.NOT_FOUND, "VARIANT_NOT_FOUND", "Item not found");
	}

	private static ApiException itemNotFound() {
		return new ApiException(HttpStatus.NOT_FOUND, "CART_ITEM_NOT_FOUND", "That item is not in the cart");
	}

	private static ApiException sessionGone() {
		return new ApiException(HttpStatus.UNAUTHORIZED, "SESSION_REQUIRED",
				"A session is required. Create one with POST /api/v1/session.");
	}
}
