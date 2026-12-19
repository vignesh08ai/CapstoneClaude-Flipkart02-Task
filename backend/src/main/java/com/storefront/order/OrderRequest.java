package com.storefront.order;

import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import com.storefront.payment.PaymentMethod;

/**
 * The body of {@code POST /api/v1/orders} (FR-3.1, FR-3.2). Every field is checked again on the server
 * (NFR-8); the web form's checks are only a convenience.
 *
 * <p>There is no card number, expiry or CVV field anywhere: the payment carries only the method and, for card and UPI, a
 * test token of the mock gateway (decision D-38). A body that tries to send card data is refused by the
 * token pattern.
 *
 * @param expectedTotalPaise the total the customer was shown; if the real total differs the order is refused with
 *        409 PRICE_CHANGED so nobody pays an amount they have not seen (design review F-8, decision D-40)
 */
public record OrderRequest(
		@NotNull @PositiveOrZero Long expectedTotalPaise,
		@NotNull @Valid Contact contact,
		@NotNull @Valid Address address,
		@NotNull @Valid Payment payment) {

	/** Printable text: no control characters, so nothing odd reaches a log line, a label or a database report. */
	static final String TEXT = "^[^\\p{Cntrl}]+$";

	public record Contact(
			@NotBlank @Size(min = 2, max = 80) @Pattern(regexp = TEXT, message = "must not contain control characters") String name,
			// Indian mobile number: ten digits starting 6 to 9. The web form removes spaces, dashes and +91 before sending.
			@NotBlank @Pattern(regexp = "^[6-9][0-9]{9}$", message = "must be a 10-digit Indian mobile number starting with 6, 7, 8 or 9") String phone,
			@NotBlank @Size(max = 254) @Pattern(regexp = "^[A-Za-z0-9._%+'-]{1,64}@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+$", message = "must be a valid email address") String email) {
	}

	public record Address(
			@NotBlank @Size(min = 3, max = 120) @Pattern(regexp = TEXT, message = "must not contain control characters") String line1,
			@Size(max = 120) @Pattern(regexp = "^[^\\p{Cntrl}]*$", message = "must not contain control characters") String line2,
			@Size(max = 80) @Pattern(regexp = "^[^\\p{Cntrl}]*$", message = "must not contain control characters") String landmark,
			@NotBlank @Size(min = 2, max = 60) @Pattern(regexp = TEXT, message = "must not contain control characters") String city,
			@NotBlank @Size(min = 2, max = 60) @Pattern(regexp = TEXT, message = "must not contain control characters") String state,
			// Six digits, the first not 0 (FR-3.1).
			@NotBlank @Pattern(regexp = "^[1-9][0-9]{5}$", message = "must be a 6-digit PIN code that does not start with 0") String pin) {
	}

	/**
	 * @param token the mock gateway's test token (see {@code MockPaymentGateway}); optional, defaults to success; not allowed for COD
	 */
	@TokenOnlyForPrepaid
	public record Payment(
			@NotNull PaymentMethod method,
			@Pattern(regexp = "^tok_[a-z0-9_]{1,40}$", message = "must be a test token such as tok_success; card numbers are never accepted") String token) {
	}
}
