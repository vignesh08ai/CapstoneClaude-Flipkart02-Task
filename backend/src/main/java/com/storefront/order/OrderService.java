package com.storefront.order;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import com.storefront.cart.CartForCheckout;
import com.storefront.common.api.ApiException;
import com.storefront.common.idempotency.RequestHasher;
import com.storefront.inventory.InsufficientStockException;
import com.storefront.inventory.InventoryService;
import com.storefront.inventory.Shortage;
import com.storefront.payment.PaymentDeclinedException;
import com.storefront.payment.PaymentService;
import com.storefront.pricing.CouponProblem;
import com.storefront.pricing.CouponRepository;
import com.storefront.pricing.Pricing;

/**
 * Places an order from the guest's cart (T23; FR-3.1 to FR-3.7, FR-4.2, FR-5.2, FR-2.6, NFR-2).
 *
 * <p>Everything that must succeed together happens in ONE database transaction (decision D-4, for the mock
 * gateway only): lock the cart, replay or refuse a repeated idempotency key, re-price the cart and compare with
 * the total the customer saw, use up one coupon use, deduct the stock, create the order, take the payment, write
 * the shipments and lines, empty the cart. If anything fails the transaction rolls back: no order, stock and
 * coupon unchanged (FR-3.5). If the commit itself fails after a payment was taken, the payment is voided.
 *
 * <p>Nothing in this class logs a name, phone number, email address or street address (NFR-8c).
 */
@Service
public class OrderService {

	private static final Logger log = LoggerFactory.getLogger(OrderService.class);

	/** The order and whether this call created it ({@code false} for a replay of an earlier identical request). */
	public record Placement(OrderResponse order, boolean created) {
	}

	/** What a line did when the order was refused for lack of stock. */
	public record StockLine(long variantId, String title, int requested, int available, String action) {
	}

	/** Thrown inside the order transaction to roll it back and carry the facts to the caller. */
	private static final class StockConflict extends RuntimeException {
		private final transient List<StockLine> lines;

		StockConflict(List<StockLine> lines) {
			super("insufficient stock", null, false, false);
			this.lines = lines;
		}
	}

	/** Keeps the payment reference so it can be voided if the order cannot be saved. */
	private static final class PaymentHolder {
		String reference;
	}

	private final TransactionTemplate tx;
	private final CartForCheckout carts;
	private final InventoryService inventory;
	private final PaymentService payments;
	private final CouponRepository coupons;
	private final OrderRepository orders;

	OrderService(TransactionTemplate tx, CartForCheckout carts, InventoryService inventory, PaymentService payments,
			CouponRepository coupons, OrderRepository orders) {
		this.tx = tx;
		this.carts = carts;
		this.inventory = inventory;
		this.payments = payments;
		this.coupons = coupons;
		this.orders = orders;
	}

	public Placement place(UUID sessionId, String idempotencyKey, OrderRequest request, String lang) {
		String hash = hashOf(request);
		PaymentHolder holder = new PaymentHolder();
		try {
			return tx.execute(status -> doPlace(sessionId, idempotencyKey, hash, request, lang, holder));
		}
		catch (PaymentDeclinedException e) {
			recordFailedAttempt(sessionId, request, e);
			throw paymentFailed(e);
		}
		catch (StockConflict e) {
			// The order transaction is rolled back; now make the cart match the shelf (FR-3.4), in its own transaction.
			carts.adjustToStock(sessionId, e.lines.stream().map(l -> new Shortage(l.variantId(), l.requested(), l.available())).toList());
			throw stockRefused(e.lines);
		}
		catch (DataIntegrityViolationException e) {
			payments.cancel(holder.reference);
			// The unique index on (session, key) is the backstop for a double submit that slipped past the cart lock.
			Optional<OrderRepository.Existing> existing = orders.findByKey(sessionId, idempotencyKey);
			if (existing.isPresent()) {
				return replay(existing.get(), hash);
			}
			throw e;
		}
		catch (DataAccessException | TransactionException e) {
			// Includes a failed commit: whatever was paid is released so no money is left reserved. The database's own
			// message can quote the failing row, personal data included, so only its class and SQL state are logged (NFR-8c).
			payments.cancel(holder.reference);
			Throwable cause = e instanceof DataAccessException ? ((DataAccessException) e).getMostSpecificCause() : e;
			log.error("The order could not be saved ({}, SQL state {})", e.getClass().getSimpleName(),
					cause instanceof SQLException sql ? sql.getSQLState() : "unknown");
			throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "ORDER_NOT_SAVED",
					"The order could not be saved and you have not been charged. Please try again with the same Idempotency-Key.");
		}
		catch (RuntimeException e) {
			payments.cancel(holder.reference);
			throw e;
		}
	}

	/** The order, only if it belongs to this session. */
	public Optional<OrderResponse> find(UUID sessionId, String orderId) {
		String id = OrderIds.normalise(orderId);
		return id == null ? Optional.empty() : orders.find(sessionId, id);
	}

	private Placement doPlace(UUID sessionId, String key, String hash, OrderRequest request, String lang, PaymentHolder holder) {
		CartForCheckout.Snapshot cart = carts.lockAndRead(sessionId, lang);

		Optional<OrderRepository.Existing> existing = orders.findByKey(sessionId, key);
		if (existing.isPresent()) {
			return replay(existing.get(), hash);
		}
		if (cart.isEmpty()) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "CART_EMPTY", "Your cart is empty, so there is nothing to order.");
		}

		// FR-2.6: the coupon is checked one last time, with the same rules as the cart.
		CouponProblem couponProblem = cart.couponProblem();
		if (couponProblem != null) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, couponProblem.code(), couponProblem.message());
		}

		// Design review F-8: never charge an amount the customer has not seen.
		long total = cart.totals().grandTotalPaise();
		if (total != request.expectedTotalPaise()) {
			throw new ApiException(HttpStatus.CONFLICT, "PRICE_CHANGED",
					"The price of something in your cart has changed. Please review the new total and confirm again.",
					Map.of("expectedTotalPaise", request.expectedTotalPaise(), "currentTotalPaise", total));
		}

		// One conditional UPDATE: the usage limit cannot be passed by orders racing for the last use (D-32).
		if (cart.coupon() != null && !coupons.consumeUse(cart.coupon().id())) {
			throw new ApiException(CouponProblem.USAGE_LIMIT_REACHED.status(), CouponProblem.USAGE_LIMIT_REACHED.code(),
					CouponProblem.USAGE_LIMIT_REACHED.message());
		}

		try {
			inventory.deduct(cart.lines().stream().map(l -> new InventoryService.Request(l.variantId(), l.quantity())).toList());
		}
		catch (InsufficientStockException e) {
			throw new StockConflict(stockLines(e.shortages(), cart));
		}

		long orderId = insertOrder(sessionId, key, hash, request, cart, total);

		// FR-3.2, FR-3.5: a failure here throws and the whole transaction, stock and coupon use included, rolls back.
		PaymentService.Payment payment = payments.pay(request.payment().method(), total, request.payment().token());
		holder.reference = payment.reference();
		orders.insertPaymentAttempt(orderId, sessionId, request.payment().method(), payment.state().name(), total,
				payment.reference(), null);

		for (Pricing.Shipment shipment : cart.shipments()) {
			long subOrderId = orders.insertSubOrder(orderId, shipment.sellerId(), shipment.sellerName(), shipment.itemsValuePaise(),
					shipment.couponSharePaise(), shipment.deliveryChargePaise(), shipment.totalPaise());
			for (CartForCheckout.Line line : cart.lines()) {
				if (shipment.variantIds().contains(line.variantId())) {
					orders.insertLine(subOrderId, line);
				}
			}
			orders.insertStatusEvent(subOrderId, "PLACED");
		}
		carts.clear(sessionId);

		OrderResponse placed = orders.findById(orderId).orElseThrow();
		log.info("Order {} placed: {} shipment(s), {} paise, {}", placed.orderId(), cart.shipments().size(), total,
				request.payment().method());
		return new Placement(placed, true);
	}

	private long insertOrder(UUID sessionId, String key, String hash, OrderRequest request, CartForCheckout.Snapshot cart, long total) {
		Pricing.Totals t = cart.totals();
		for (int attempt = 0; attempt < 5; attempt++) {
			OrderRepository.NewOrder row = new OrderRepository.NewOrder(OrderIds.next(), sessionId, key, hash, request,
					request.payment().method(), cart.coupon() == null ? null : cart.coupon().id(),
					cart.coupon() == null ? null : cart.coupon().code(), t.mrpTotalPaise(), t.itemsValuePaise(),
					t.couponDiscountPaise(), t.deliveryPaise(), total);
			Optional<Long> id = orders.insertOrder(row);
			if (id.isPresent()) {
				return id.get();
			}
		}
		throw new IllegalStateException("Could not draw an unused order number");
	}

	private Placement replay(OrderRepository.Existing existing, String hash) {
		if (!existing.requestHash().equals(hash)) {
			throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED",
					"This Idempotency-Key was already used for a different order request. Use a new key for a new request.");
		}
		return new Placement(orders.findById(existing.id()).orElseThrow(), false);
	}

	private void recordFailedAttempt(UUID sessionId, OrderRequest request, PaymentDeclinedException e) {
		try {
			tx.executeWithoutResult(s -> orders.insertPaymentAttempt(null, sessionId, request.payment().method(), "FAILED", 0, null,
					e.reason().name()));
		}
		catch (RuntimeException ignored) {
			// Losing a record of a failed attempt must not change what the customer is told.
			log.warn("Could not record a failed payment attempt");
		}
	}

	private static ApiException paymentFailed(PaymentDeclinedException e) {
		String code = switch (e.reason()) {
			case INSUFFICIENT_FUNDS -> "PAYMENT_INSUFFICIENT_FUNDS";
			case TIMEOUT -> "PAYMENT_TIMEOUT";
			case DECLINED -> "PAYMENT_DECLINED";
		};
		return new ApiException(HttpStatus.PAYMENT_REQUIRED, code,
				e.getMessage() + " Your order was not placed and you have not been charged. You can try again or choose another payment method.");
	}

	private static List<StockLine> stockLines(List<Shortage> shortages, CartForCheckout.Snapshot cart) {
		Map<Long, CartForCheckout.Line> byVariant = cart.lines().stream()
			.collect(Collectors.toMap(CartForCheckout.Line::variantId, Function.identity()));
		List<StockLine> lines = new ArrayList<>();
		for (Shortage s : shortages) {
			lines.add(new StockLine(s.variantId(), byVariant.get(s.variantId()).title(), s.requested(), s.available(),
					s.available() > 0 ? "REDUCED" : "REMOVED"));
		}
		return lines;
	}

	private static ApiException stockRefused(List<StockLine> lines) {
		String what = lines.stream()
			.map(l -> l.available() > 0
					? l.title() + " (you wanted " + l.requested() + ", only " + l.available() + " left)"
					: l.title() + " (sold out)")
			.collect(Collectors.joining("; "));
		return new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK",
				"Some items are no longer available in the quantity you wanted: " + what
						+ ". Your cart has been updated to what is left. Nothing was ordered or charged.",
				Map.of("lines", lines, "cartAdjusted", true));
	}

	/** A fingerprint of everything that defines the request, so a reused key with a different request is caught (F-10). */
	static String hashOf(OrderRequest r) {
		OrderRequest.Contact c = r.contact();
		OrderRequest.Address a = r.address();
		return RequestHasher.hash(String.valueOf(r.expectedTotalPaise()), c.name().trim(), c.phone(), c.email(), a.line1().trim(),
				a.line2() == null ? "" : a.line2().trim(), a.landmark() == null ? "" : a.landmark().trim(), a.city().trim(),
				a.state().trim(), a.pin(), r.payment().method().name(), r.payment().token());
	}
}
