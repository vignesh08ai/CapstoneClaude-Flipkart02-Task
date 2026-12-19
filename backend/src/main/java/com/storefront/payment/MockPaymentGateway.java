package com.storefront.payment;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * The simulated gateway (T22, decision D-38). It never moves money and never sees a card number: the outcome of
 * a UPI or card payment is chosen by the test token the caller sends, so every outcome can be reproduced exactly.
 *
 * <table>
 * <caption>Test tokens</caption>
 * <tr><td>{@code tok_success}</td><td>succeeds (also used when no token is sent)</td></tr>
 * <tr><td>{@code tok_declined}</td><td>refused by the bank</td></tr>
 * <tr><td>{@code tok_insufficient_funds}</td><td>refused: not enough balance</td></tr>
 * <tr><td>{@code tok_timeout}</td><td>no answer within the time limit (answered at once, as a timeout, so tests are fast)</td></tr>
 * <tr><td>{@code tok_slow}</td><td>really answers after {@value #SLOW_MILLIS} ms, which is longer than the 3 s limit</td></tr>
 * <tr><td>any other</td><td>refused (an unknown token is never treated as good)</td></tr>
 * </table>
 */
@Component
public class MockPaymentGateway implements PaymentGateway {

	public static final String SUCCESS = "tok_success";
	public static final String DECLINED = "tok_declined";
	public static final String INSUFFICIENT_FUNDS = "tok_insufficient_funds";
	public static final String TIMEOUT = "tok_timeout";
	public static final String SLOW = "tok_slow";
	/** How long {@code tok_slow} takes to answer. */
	static final long SLOW_MILLIS = 4_000;

	public static final Set<String> TEST_TOKENS = Set.of(SUCCESS, DECLINED, INSUFFICIENT_FUNDS, TIMEOUT, SLOW);

	private static final SecureRandom RANDOM = new SecureRandom();

	/** References that have been authorised and not yet voided, so a repeated void is a no-op. */
	private final Set<String> open = ConcurrentHashMap.newKeySet();

	@Override
	public String authorize(PaymentMethod method, long amountPaise, String token) {
		if (!method.isPrepaid()) {
			throw new IllegalArgumentException("Cash on delivery is not authorised through a gateway");
		}
		String effective = token == null ? SUCCESS : token;
		switch (effective) {
			case SUCCESS -> {
			}
			case INSUFFICIENT_FUNDS -> throw new PaymentDeclinedException(PaymentDeclinedException.Reason.INSUFFICIENT_FUNDS,
					"The payment was declined: insufficient funds.");
			case TIMEOUT -> throw new PaymentDeclinedException(PaymentDeclinedException.Reason.TIMEOUT,
					"The payment provider did not answer in time.");
			case SLOW -> {
				try {
					Thread.sleep(SLOW_MILLIS);
				}
				catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new PaymentDeclinedException(PaymentDeclinedException.Reason.TIMEOUT,
							"The payment provider did not answer in time.");
				}
			}
			default -> throw new PaymentDeclinedException(PaymentDeclinedException.Reason.DECLINED,
					"The payment was declined by the bank.");
		}
		String reference = "mock_" + HexFormat.of().formatHex(randomBytes());
		open.add(reference);
		return reference;
	}

	@Override
	public void capture(String reference, long amountPaise) {
		if (!open.contains(reference)) {
			throw new PaymentDeclinedException(PaymentDeclinedException.Reason.DECLINED, "Unknown or released authorisation.");
		}
	}

	@Override
	public void voidAuthorization(String reference) {
		open.remove(reference);
	}

	@Override
	public void refund(String reference, long amountPaise) {
		// Nothing to do for a simulation; a real gateway would call the provider here.
	}

	/** Authorisations not yet voided; lets tests check that none is left dangling. */
	public int openAuthorizations() {
		return open.size();
	}

	private static byte[] randomBytes() {
		byte[] bytes = new byte[8];
		RANDOM.nextBytes(bytes);
		return bytes;
	}
}
