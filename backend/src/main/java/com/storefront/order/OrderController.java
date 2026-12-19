package com.storefront.order;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;

import java.net.URI;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.storefront.catalogue.Languages;
import com.storefront.common.api.ApiException;
import com.storefront.common.idempotency.IdempotencyKey;
import com.storefront.common.ratelimit.FixedWindowRateLimiter;
import com.storefront.session.GuestSession;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Checkout (T23): place an order from the guest's cart and read it back. Both calls need the session cookie,
 * and placing also needs the X-CSRF-Token header (both enforced by the {@link GuestSession} parameter).
 * An order is only ever visible to the session that placed it (NFR-8b).
 */
@RestController
@RequestMapping("/api/v1/orders")
@Tag(name = "Orders")
class OrderController {

	private final OrderService orders;
	private final FixedWindowRateLimiter orderPlaceLimiter;

	OrderController(OrderService orders, FixedWindowRateLimiter orderPlaceLimiter) {
		this.orders = orders;
		this.orderPlaceLimiter = orderPlaceLimiter;
	}

	@PostMapping
	@Operation(summary = "Place an order from the guest's cart (checkout)",
			description = "Requires Idempotency-Key. The first call answers 201; the same key with the same request answers 200 "
					+ "with the original order and creates nothing; the same key with a different request is 409 IDEMPOTENCY_KEY_REUSED. "
					+ "Refusals leave no order, no stock change and no coupon use: 409 PRICE_CHANGED, 409 INSUFFICIENT_STOCK (the cart "
					+ "is adjusted, details.lines says how), 402 PAYMENT_DECLINED, PAYMENT_INSUFFICIENT_FUNDS or PAYMENT_TIMEOUT, "
					+ "422 CART_EMPTY or a COUPON_* code. Limited per client address (429 RATE_LIMITED with Retry-After).")
	ResponseEntity<OrderResponse> place(GuestSession session, IdempotencyKey key, HttpServletRequest http,
			@Valid @RequestBody OrderRequest request,
			@RequestParam(defaultValue = Languages.DEFAULT) @Pattern(regexp = Languages.PATTERN) String lang) {
		FixedWindowRateLimiter.Decision decision = orderPlaceLimiter.tryAcquire(http.getRemoteAddr());
		if (!decision.allowed()) {
			HttpHeaders headers = new HttpHeaders();
			headers.set(HttpHeaders.RETRY_AFTER, String.valueOf(decision.retryAfterSeconds()));
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
					"Too many order attempts from this address. Please wait and try again.", headers);
		}
		OrderService.Placement placement = orders.place(session.id(), key.value(), request, lang);
		ResponseEntity.BodyBuilder response = placement.created()
			? ResponseEntity.created(URI.create("/api/v1/orders/" + placement.order().orderId()))
			: ResponseEntity.ok();
		return response.cacheControl(CacheControl.noStore()).body(placement.order());
	}

	@GetMapping("/{orderId}")
	@Operation(summary = "One order of this session: delivery details, shipments with their lines and status history, totals",
			description = "404 ORDER_NOT_FOUND for an unknown order and for an order of another session alike, so numbers cannot be probed.")
	ResponseEntity<OrderResponse> get(GuestSession session, @PathVariable String orderId) {
		OrderResponse order = orders.find(session.id(), orderId)
			.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found"));
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(order);
	}
}
