package com.storefront.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.storefront.payment.PaymentDeclinedException.Reason;

/** T22: the documented test tokens give the documented outcomes, every time (decision D-38). */
class MockPaymentGatewayTest {

	private final MockPaymentGateway gateway = new MockPaymentGateway();

	@Test
	void noTokenAndTheSuccessTokenSucceed() {
		assertThat(gateway.authorize(PaymentMethod.CARD, 100, null)).startsWith("mock_");
		assertThat(gateway.authorize(PaymentMethod.UPI, 100, MockPaymentGateway.SUCCESS)).startsWith("mock_");
		assertThat(gateway.openAuthorizations()).isEqualTo(2);
	}

	@ParameterizedTest
	@CsvSource({ "tok_declined,DECLINED", "tok_insufficient_funds,INSUFFICIENT_FUNDS", "tok_timeout,TIMEOUT", "tok_never_heard_of,DECLINED" })
	void everyOtherTokenIsRefusedWithItsReason(String token, Reason reason) {
		assertThatThrownBy(() -> gateway.authorize(PaymentMethod.CARD, 100, token))
			.isInstanceOfSatisfying(PaymentDeclinedException.class, e -> assertThat(e.reason()).isEqualTo(reason));
		assertThat(gateway.openAuthorizations()).isZero();
	}

	@Test
	void everyDocumentedTokenIsListed() {
		assertThat(MockPaymentGateway.TEST_TOKENS).containsExactlyInAnyOrder("tok_success", "tok_declined", "tok_insufficient_funds",
				"tok_timeout", "tok_slow");
	}

	@Test
	void theSlowTokenAnswersLateAndAnInterruptIsATimeout() throws Exception {
		Thread thread = new Thread(() -> {
			assertThatThrownBy(() -> gateway.authorize(PaymentMethod.CARD, 100, MockPaymentGateway.SLOW))
				.isInstanceOfSatisfying(PaymentDeclinedException.class, e -> assertThat(e.reason()).isEqualTo(Reason.TIMEOUT));
		});
		thread.start();
		Thread.sleep(100);
		thread.interrupt();
		thread.join(2_000);
		assertThat(thread.isAlive()).isFalse();
	}

	@Test
	void captureNeedsALiveAuthorisationAndVoidIsSafeTwice() {
		String ref = gateway.authorize(PaymentMethod.CARD, 100, null);
		gateway.capture(ref, 100);
		gateway.voidAuthorization(ref);
		gateway.voidAuthorization(ref);
		assertThatThrownBy(() -> gateway.capture(ref, 100)).isInstanceOf(PaymentDeclinedException.class);
		assertThatThrownBy(() -> gateway.capture("mock_unknown", 100)).isInstanceOf(PaymentDeclinedException.class);
		gateway.refund(ref, 100);
	}

	@Test
	void cashOnDeliveryIsNeverSentToTheGateway() {
		assertThatThrownBy(() -> gateway.authorize(PaymentMethod.COD, 100, null)).isInstanceOf(IllegalArgumentException.class);
		assertThat(PaymentMethod.COD.isPrepaid()).isFalse();
		assertThat(PaymentMethod.UPI.isPrepaid()).isTrue();
	}
}
