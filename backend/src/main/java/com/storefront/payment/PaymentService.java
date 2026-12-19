package com.storefront.payment;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

/**
 * Takes payment for an order through a {@link PaymentGateway} with a hard time limit (T22, FR-3.2, FR-3.5).
 * Card and UPI are authorised and captured at once; cash on delivery is only recorded as pending (FR-2.10).
 * If the capture fails the authorisation is voided, so nothing is left reserved.
 */
@Service
@EnableConfigurationProperties(PaymentProperties.class)
public class PaymentService {

	private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

	/** The state a payment is in after {@link #pay}. */
	public enum State {
		/** Cash on delivery: money is due when the parcel arrives. */
		PENDING,
		/** Card or UPI: the money has been taken. */
		CAPTURED
	}

	/** A successful payment. {@code reference} is null for cash on delivery. */
	public record Payment(State state, String reference) {
	}

	private final PaymentGateway gateway;
	private final PaymentProperties properties;
	private final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
		Thread thread = new Thread(runnable, "payment-gateway");
		thread.setDaemon(true);
		return thread;
	});

	PaymentService(PaymentGateway gateway, PaymentProperties properties) {
		this.gateway = gateway;
		this.properties = properties;
	}

	@PreDestroy
	void shutdown() {
		executor.shutdownNow();
	}

	/** Takes the payment, or throws {@link PaymentDeclinedException} (also when the gateway is too slow). */
	public Payment pay(PaymentMethod method, long amountPaise, String token) {
		if (!method.isPrepaid()) {
			return new Payment(State.PENDING, null);
		}
		String reference = within(() -> gateway.authorize(method, amountPaise, token));
		try {
			within(() -> {
				gateway.capture(reference, amountPaise);
				return reference;
			});
		}
		catch (PaymentDeclinedException e) {
			cancel(reference);
			throw e;
		}
		return new Payment(State.CAPTURED, reference);
	}

	/** Releases a payment taken for an order that then could not be saved (void on commit failure, design review F-1). Never throws. */
	public void cancel(String reference) {
		if (reference == null) {
			return;
		}
		try {
			gateway.voidAuthorization(reference);
		}
		catch (RuntimeException e) {
			// Nothing more can be done here; the reference is logged so it can be reconciled by hand.
			log.error("Could not void payment authorisation {}", reference, e);
		}
	}

	private <T> T within(java.util.concurrent.Callable<T> call) {
		Future<T> future = executor.submit(call);
		try {
			return future.get(properties.timeout().toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (TimeoutException e) {
			future.cancel(true);
			throw new PaymentDeclinedException(PaymentDeclinedException.Reason.TIMEOUT, "The payment provider did not answer in time.");
		}
		catch (InterruptedException e) {
			future.cancel(true);
			Thread.currentThread().interrupt();
			throw new PaymentDeclinedException(PaymentDeclinedException.Reason.TIMEOUT, "The payment was interrupted.");
		}
		catch (ExecutionException e) {
			if (e.getCause() instanceof PaymentDeclinedException declined) {
				throw declined;
			}
			if (e.getCause() instanceof RuntimeException runtime) {
				throw runtime;
			}
			throw new IllegalStateException(e.getCause());
		}
	}
}
