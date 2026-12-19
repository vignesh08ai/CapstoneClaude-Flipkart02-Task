package com.storefront.cart;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.storefront.catalogue.Languages;
import com.storefront.session.GuestSession;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * The guest cart (T17). Every call needs the session cookie; calls that change data also need the
 * X-CSRF-Token header (both enforced by the {@link GuestSession} parameter). The cart is always the
 * caller's own: there is no cart id in any address for someone else to guess (NFR-8b).
 */
@RestController
@RequestMapping("/api/v1/cart")
@Tag(name = "Cart")
class CartController {

	record AddItemRequest(@NotNull @Positive Long variantId, @NotNull @Min(1) Integer quantity) {
	}

	record SetQuantityRequest(@NotNull @Min(1) Integer quantity) {
	}

	private final CartService cart;

	CartController(CartService cart) {
		this.cart = cart;
	}

	@GetMapping
	@Operation(summary = "The guest's cart: lines with catalogue unit price, stock state and quantity limits. No totals (pricing is on hold)")
	ResponseEntity<CartResponse> get(GuestSession session,
			@RequestParam(defaultValue = Languages.DEFAULT) @Pattern(regexp = Languages.PATTERN) String lang) {
		return noStore(cart.get(session.id(), lang));
	}

	@PostMapping("/items")
	@Operation(summary = "Add a variant, or increase its quantity if it is already in the cart",
			description = "Not idempotent: repeating the call adds again. To retry safely use PATCH with the wanted quantity. "
					+ "Rejected (cart unchanged) with 409 OUT_OF_STOCK or INSUFFICIENT_STOCK, or 422 QUANTITY_LIMIT_EXCEEDED or CART_FULL.")
	ResponseEntity<CartResponse> add(GuestSession session, @Valid @RequestBody AddItemRequest request,
			@RequestParam(defaultValue = Languages.DEFAULT) @Pattern(regexp = Languages.PATTERN) String lang) {
		return noStore(cart.add(session.id(), request.variantId(), request.quantity(), lang));
	}

	@PatchMapping("/items/{variantId}")
	@Operation(summary = "Set the quantity of a line (idempotent)",
			description = "The quantity is absolute. Rejected with the cart unchanged when it is above stock or the per-line limit.")
	ResponseEntity<CartResponse> setQuantity(GuestSession session, @PathVariable @Positive long variantId,
			@Valid @RequestBody SetQuantityRequest request,
			@RequestParam(defaultValue = Languages.DEFAULT) @Pattern(regexp = Languages.PATTERN) String lang) {
		return noStore(cart.setQuantity(session.id(), variantId, request.quantity(), lang));
	}

	@DeleteMapping("/items/{variantId}")
	@Operation(summary = "Remove a line. Removing a line that is not there succeeds")
	ResponseEntity<CartResponse> remove(GuestSession session, @PathVariable @Positive long variantId,
			@RequestParam(defaultValue = Languages.DEFAULT) @Pattern(regexp = Languages.PATTERN) String lang) {
		return noStore(cart.remove(session.id(), variantId, lang));
	}

	@DeleteMapping
	@Operation(summary = "Empty the cart")
	ResponseEntity<Void> clear(GuestSession session) {
		cart.clear(session.id());
		return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
	}

	/** A cart is private to one visitor, so no browser or shared cache may keep it. */
	private static ResponseEntity<CartResponse> noStore(CartResponse body) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}
}
