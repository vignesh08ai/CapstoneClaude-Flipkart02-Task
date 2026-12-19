package com.storefront.payment;

/** The ways to pay (FR-3.2). All of them are simulated (decision D-38). */
public enum PaymentMethod {
	UPI, CARD, COD;

	/** True for the methods that take money when the order is placed; cash on delivery is paid later (FR-2.10). */
	public boolean isPrepaid() {
		return this != COD;
	}
}
