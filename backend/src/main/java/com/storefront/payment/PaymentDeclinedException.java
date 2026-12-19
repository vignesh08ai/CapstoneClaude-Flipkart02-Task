package com.storefront.payment;

/** The (mock) gateway refused or did not answer in time. The order is not placed (FR-3.5). */
public class PaymentDeclinedException extends RuntimeException {

	/** Why it failed, as a stable code. */
	public enum Reason {
		DECLINED, INSUFFICIENT_FUNDS, TIMEOUT
	}

	private final Reason reason;

	public PaymentDeclinedException(Reason reason, String message) {
		super(message);
		this.reason = reason;
	}

	public Reason reason() {
		return reason;
	}
}
