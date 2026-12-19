package com.storefront.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.storefront.payment.PaymentDeclinedException.Reason;

/** T22: the payment adapter with its time limit (FR-3.2, FR-3.5, design review F-1). */
class PaymentServiceTest {

	/** A gateway whose behaviour each test chooses; it records what was asked of it. */
	static class FakeGateway implements PaymentGateway {
		final List<String> calls = new ArrayList<>();
		long authorizeMillis;
		boolean captureFails;
		boolean voidFails;

		@Override
		public String authorize(PaymentMethod method, long amountPaise, String token) {
			calls.add("authorize:" + method + ":" + amountPaise);
			if (authorizeMillis > 0) {
				try {
					Thread.sleep(authorizeMillis);
				}
				catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException("interrupted");
				}
			}
			if ("boom".equals(token)) {
				throw new IllegalStateException("gateway exploded");
			}
			return "ref-1";
		}

		@Override
		public void capture(String reference, long amountPaise) {
			calls.add("capture:" + reference);
			if (captureFails) {
				throw new PaymentDeclinedException(Reason.DECLINED, "capture refused");
			}
		}

		@Override
		public void voidAuthorization(String reference) {
			calls.add("void:" + reference);
			if (voidFails) {
				throw new IllegalStateException("cannot void");
			}
		}

		@Override
		public void refund(String reference, long amountPaise) {
			calls.add("refund:" + reference);
		}
	}

	private static PaymentService service(FakeGateway gateway, Duration timeout) {
		PaymentService service = new PaymentService(gateway, new PaymentProperties(timeout));
		return service;
	}

	@Test
	void cashOnDeliveryIsPendingAndNeverTouchesTheGateway() {
		FakeGateway gateway = new FakeGateway();
		PaymentService.Payment payment = service(gateway, Duration.ofSeconds(3)).pay(PaymentMethod.COD, 12_300, null);
		assertThat(payment).isEqualTo(new PaymentService.Payment(PaymentService.State.PENDING, null));
		assertThat(gateway.calls).isEmpty();
	}

	@Test
	void cardAndUpiAreAuthorisedThenCaptured() {
		for (PaymentMethod method : List.of(PaymentMethod.CARD, PaymentMethod.UPI)) {
			FakeGateway gateway = new FakeGateway();
			PaymentService.Payment payment = service(gateway, Duration.ofSeconds(3)).pay(method, 5_000, "tok_success");
			assertThat(payment).isEqualTo(new PaymentService.Payment(PaymentService.State.CAPTURED, "ref-1"));
			assertThat(gateway.calls).containsExactly("authorize:" + method + ":5000", "capture:ref-1");
		}
	}

	@Test
	void aFailedCaptureVoidsTheAuthorisationSoNothingStaysReserved() {
		FakeGateway gateway = new FakeGateway();
		gateway.captureFails = true;
		assertThatThrownBy(() -> service(gateway, Duration.ofSeconds(3)).pay(PaymentMethod.CARD, 5_000, null))
			.isInstanceOfSatisfying(PaymentDeclinedException.class, e -> assertThat(e.reason()).isEqualTo(Reason.DECLINED));
		assertThat(gateway.calls).containsExactly("authorize:CARD:5000", "capture:ref-1", "void:ref-1");
	}

	@Test
	void aGatewayThatIsTooSlowIsATimeout() {
		FakeGateway gateway = new FakeGateway();
		gateway.authorizeMillis = 2_000;
		long started = System.nanoTime();
		assertThatThrownBy(() -> service(gateway, Duration.ofMillis(150)).pay(PaymentMethod.UPI, 5_000, null))
			.isInstanceOfSatisfying(PaymentDeclinedException.class, e -> assertThat(e.reason()).isEqualTo(Reason.TIMEOUT));
		assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(1_500));
	}

	@Test
	void anUnexpectedGatewayErrorIsNotHiddenAsADecline() {
		FakeGateway gateway = new FakeGateway();
		assertThatThrownBy(() -> service(gateway, Duration.ofSeconds(3)).pay(PaymentMethod.CARD, 5_000, "boom"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessage("gateway exploded");
	}

	@Test
	void cancelVoidsAndNeverThrows() {
		FakeGateway gateway = new FakeGateway();
		PaymentService service = service(gateway, Duration.ofSeconds(3));
		service.cancel("ref-9");
		service.cancel(null);
		gateway.voidFails = true;
		service.cancel("ref-10");
		assertThat(gateway.calls).containsExactly("void:ref-9", "void:ref-10");
	}

	@Test
	void shutdownStopsTheWorkerThreads() {
		PaymentService service = service(new FakeGateway(), Duration.ofSeconds(1));
		service.pay(PaymentMethod.CARD, 1, null);
		service.shutdown();
		assertThatThrownBy(() -> service.pay(PaymentMethod.CARD, 1, null)).isInstanceOf(RuntimeException.class);
	}
}
