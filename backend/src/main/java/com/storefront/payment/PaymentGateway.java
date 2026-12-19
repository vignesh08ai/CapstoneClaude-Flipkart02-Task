package com.storefront.payment;

/**
 * What a payment provider offers (T22). The order code only talks to this interface, so a real gateway can
 * replace {@link MockPaymentGateway} later; before that the checkout must be redesigned so that stock is not
 * locked during the call (decision D-4, task T44).
 *
 * Every method may throw {@link PaymentDeclinedException}. {@code token} is a one-use token made by the payment
 * form of the provider, never a card number or UPI id (decision D-38).
 */
public interface PaymentGateway {

	/** Reserves the amount on the customer's instrument. Returns the provider's reference for it. */
	String authorize(PaymentMethod method, long amountPaise, String token);

	/** Takes the authorised amount. */
	void capture(String reference, long amountPaise);

	/** Releases an authorisation that will not be captured. Must be safe to call twice. */
	void voidAuthorization(String reference);

	/** Returns money already captured (cancel and return, T31 and T33). */
	void refund(String reference, long amountPaise);
}
