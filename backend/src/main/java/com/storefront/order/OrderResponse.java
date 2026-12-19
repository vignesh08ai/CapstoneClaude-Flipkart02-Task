package com.storefront.order;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A placed order as the customer sees it (FR-3.7, FR-4.2): the order number, the delivery details, one shipment
 * per seller with its lines, and the totals, all amounts in integer paise. Everything is read from what was copied
 * onto the order when it was placed, so it never changes when prices or coupons change later.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OrderResponse(
		String orderId,
		Instant placedAt,
		/** Overall status derived from the shipments (T29 will refine it; for a new order it is PLACED). */
		String status,
		Contact contact,
		Address address,
		Payment payment,
		Coupon coupon,
		List<Shipment> shipments,
		Totals totals) {

	public record Contact(String name, String phone, String email) {
	}

	public record Address(String line1, String line2, String landmark, String city, String state, String pin) {
	}

	/** How it is paid: the method and the state (PENDING for cash on delivery, CAPTURED when taken). */
	public record Payment(String method, String state) {
	}

	public record Coupon(String code, long discountPaise) {
	}

	public record Event(String status, Instant at) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Line(
			long variantId,
			long productId,
			String title,
			String sku,
			String size,
			String colour,
			String imageUrl,
			int quantity,
			long unitPricePaise,
			long mrpPaise,
			long linePricePaise,
			long couponSharePaise,
			/** Days after delivery within which it can be returned; 0 means not returnable (FR-5.2, FR-5.3). */
			int returnWindowDays) {
	}

	public record Shipment(
			long sellerId,
			String sellerName,
			String status,
			long itemsValuePaise,
			long couponSharePaise,
			long deliveryChargePaise,
			long totalPaise,
			List<Line> lines,
			List<Event> events) {
	}

	public record Totals(long mrpTotalPaise, long itemsValuePaise, long productDiscountPaise, long couponDiscountPaise,
			long deliveryPaise, long totalPaise) {
	}
}
