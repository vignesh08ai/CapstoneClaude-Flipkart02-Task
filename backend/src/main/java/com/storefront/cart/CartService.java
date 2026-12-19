package com.storefront.cart;

import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.storefront.common.api.ApiException;

/**
 * The guest cart rules (FR-2.1, FR-2.3, FR-2.4, FR-1.6). Writes that would pass the stock or per-line
 * limit are rejected and the cart is left exactly as it was (decision D-25). Nothing here prices the cart.
 */
@Service
class CartService {

	/** Most units of one variant in a cart (decision D-24). Also capped by stock. */
	static final int MAX_QUANTITY_PER_LINE = 10;
	/** Most different variants in one cart (decision D-24). */
	static final int MAX_LINES = 50;

	private final CartRepository repository;

	CartService(CartRepository repository) {
		this.repository = repository;
	}

	@Transactional(readOnly = true)
	CartResponse get(UUID sessionId, String lang) {
		return CartResponse.of(repository.lines(sessionId, lang, MAX_QUANTITY_PER_LINE));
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
