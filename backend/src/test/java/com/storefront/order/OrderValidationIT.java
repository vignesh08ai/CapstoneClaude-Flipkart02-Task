package com.storefront.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.MediaType;

import com.storefront.testsupport.CheckoutTestBase;

/**
 * FR-3.1 and NFR-8: every field of the order request is checked on the server. Each bad body is refused with
 * 400 and one error shape, nothing is ordered, and the stock and cart are untouched.
 */
class OrderValidationIT extends CheckoutTestBase {

	private static final String GOOD = orderBody(49_900, "COD", null);

	static Stream<Arguments> badFields() {
		return Stream.of(
				// PIN code: six digits, the first not 0
				Arguments.of("pin starts with 0", GOOD.replace("411001", "011001"), "address.pin"),
				Arguments.of("pin all zeros", GOOD.replace("411001", "000000"), "address.pin"),
				Arguments.of("pin too short", GOOD.replace("411001", "41100"), "address.pin"),
				Arguments.of("pin too long", GOOD.replace("411001", "4110011"), "address.pin"),
				Arguments.of("pin has letters", GOOD.replace("411001", "41100A"), "address.pin"),
				Arguments.of("pin has a space", GOOD.replace("411001", "411 001"), "address.pin"),
				Arguments.of("pin with fullwidth digits", GOOD.replace("411001", "\uFF14\uFF11\uFF11\uFF10\uFF10\uFF11"), "address.pin"),
				Arguments.of("pin empty", GOOD.replace("411001", ""), "address.pin"),
				// phone: ten digits starting 6 to 9
				Arguments.of("phone starts with 5", GOOD.replace("9876543210", "5876543210"), "contact.phone"),
				Arguments.of("phone too short", GOOD.replace("9876543210", "98765"), "contact.phone"),
				Arguments.of("phone too long", GOOD.replace("9876543210", "98765432101"), "contact.phone"),
				Arguments.of("phone with +91", GOOD.replace("9876543210", "+919876543210"), "contact.phone"),
				Arguments.of("phone with spaces", GOOD.replace("9876543210", "98765 43210"), "contact.phone"),
				Arguments.of("phone with letters", GOOD.replace("9876543210", "98765abcde"), "contact.phone"),
				Arguments.of("phone empty", GOOD.replace("9876543210", ""), "contact.phone"),
				// email
				Arguments.of("email without a dot in the domain", GOOD.replace("asha@example.in", "asha@example"), "contact.email"),
				Arguments.of("email without @", GOOD.replace("asha@example.in", "asha.example.in"), "contact.email"),
				Arguments.of("email with two @", GOOD.replace("asha@example.in", "asha@@example.in"), "contact.email"),
				Arguments.of("email with a space", GOOD.replace("asha@example.in", "as ha@example.in"), "contact.email"),
				Arguments.of("email with no name", GOOD.replace("asha@example.in", "@example.in"), "contact.email"),
				Arguments.of("email with angle brackets", GOOD.replace("asha@example.in", "<a>@example.in"), "contact.email"),
				Arguments.of("email far too long", GOOD.replace("asha@example.in", "a".repeat(250) + "@example.in"), "contact.email"),
				Arguments.of("email empty", GOOD.replace("asha@example.in", ""), "contact.email"),
				// name and address text
				Arguments.of("name empty", GOOD.replace("Asha Verma", ""), "contact.name"),
				Arguments.of("name one letter", GOOD.replace("Asha Verma", "A"), "contact.name"),
				Arguments.of("name with a line break", GOOD.replace("Asha Verma", "Asha\\nVerma"), "contact.name"),
				Arguments.of("name with a tab", GOOD.replace("Asha Verma", "Asha\\tVerma"), "contact.name"),
				Arguments.of("name too long", GOOD.replace("Asha Verma", "N".repeat(81)), "contact.name"),
				Arguments.of("address line empty", GOOD.replace("12 MG Road", ""), "address.line1"),
				Arguments.of("address line with a control character", GOOD.replace("12 MG Road", "12 MG\\u0007Road"), "address.line1"),
				Arguments.of("address line too long", GOOD.replace("12 MG Road", "x".repeat(121)), "address.line1"),
				Arguments.of("city empty", GOOD.replace("Pune", ""), "address.city"),
				Arguments.of("state empty", GOOD.replace("Maharashtra", ""), "address.state"),
				Arguments.of("landmark too long", GOOD.replace("Near the post office", "x".repeat(81)), "address.landmark"),
				// payment
				Arguments.of("unknown payment method", GOOD.replace("COD", "BITCOIN"), null),
				Arguments.of("a card number sent as the token", orderBody(49_900, "CARD", "4111111111111111"), "payment.token"),
				Arguments.of("a card number with spaces as the token", orderBody(49_900, "CARD", "4111 1111 1111 1111"), "payment.token"),
				Arguments.of("a token with a capital letter", orderBody(49_900, "CARD", "tok_Success"), "payment.token"),
				Arguments.of("a token for cash on delivery", orderBody(49_900, "COD", "tok_success"), "payment.token"),
				// expected total
				Arguments.of("expected total missing", GOOD.replace("\"expectedTotalPaise\":49900,", ""), "expectedTotalPaise"),
				Arguments.of("expected total negative", GOOD.replace("49900", "-1"), "expectedTotalPaise"),
				Arguments.of("expected total a word", GOOD.replace("\"expectedTotalPaise\":49900", "\"expectedTotalPaise\":\"lots\""), null),
				Arguments.of("expected total a fraction", GOOD.replace("49900", "499.5"), null),
				// whole sections missing
				Arguments.of("no contact", GOOD.replaceAll("\"contact\":\\{[^}]*\\},", ""), "contact"),
				Arguments.of("no address", GOOD.replaceAll("\"address\":\\{[^}]*\\},", ""), "address"),
				Arguments.of("no payment", GOOD.replaceAll(",\"payment\":\\{[^}]*\\}", ""), "payment"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("badFields")
	void aBadFieldIsRefusedWithTheFieldNamedAndNothingIsOrdered(String why, String body, String field) throws Exception {
		Shopper s = shopper();
		addToCart(s, "P1-M", 1);
		var result = place(s, newKey(), body).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.correlationId").exists())
			.andExpect(jsonPath("$.code").isString());
		if (field != null) {
			result.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
			String json = result.andReturn().getResponse().getContentAsString();
			assertThat(json).as("the response names the field %s", field).contains(field);
		}
		assertThat(result.andReturn().getResponse().getContentAsString()).as("the value is not echoed back").doesNotContain("4111");
		assertThat(orderCount()).isZero();
		assertThat(stock("P1-M")).isEqualTo(10);
		assertThat(cartQuantity(s, "P1-M")).isEqualTo(1);
	}

	@ParameterizedTest
	@MethodSource("brokenBodies")
	void aBodyThatIsNotAnOrderIsRefusedCleanly(String body, String contentType) throws Exception {
		Shopper s = shopper();
		mvc.perform(post("/api/v1/orders").cookie(s.cookie()).header("X-CSRF-Token", s.csrf()).header("Idempotency-Key", newKey())
			.contentType(contentType).content(body))
			.andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(400, 415))
			.andExpect(jsonPath("$.code").isString())
			.andExpect(jsonPath("$.correlationId").exists());
		assertThat(orderCount()).isZero();
	}

	static Stream<Arguments> brokenBodies() {
		return Stream.of(
				Arguments.of("", MediaType.APPLICATION_JSON_VALUE),
				Arguments.of("{", MediaType.APPLICATION_JSON_VALUE),
				Arguments.of("[]", MediaType.APPLICATION_JSON_VALUE),
				Arguments.of("null", MediaType.APPLICATION_JSON_VALUE),
				Arguments.of("\"just text\"", MediaType.APPLICATION_JSON_VALUE),
				Arguments.of("{}", MediaType.APPLICATION_JSON_VALUE),
				Arguments.of("{\"contact\":[],\"address\":7,\"payment\":\"COD\",\"expectedTotalPaise\":1}", MediaType.APPLICATION_JSON_VALUE),
				Arguments.of(GOOD, MediaType.TEXT_PLAIN_VALUE),
				Arguments.of("x".repeat(5_000), MediaType.APPLICATION_JSON_VALUE));
	}

	@Test
	void theLanguageParameterIsValidated() throws Exception {
		Shopper s = shopper();
		addToCart(s, "P1-M", 1);
		mvc.perform(post("/api/v1/orders").param("lang", "fr").cookie(s.cookie()).header("X-CSRF-Token", s.csrf())
			.header("Idempotency-Key", newKey()).contentType(MediaType.APPLICATION_JSON).content(GOOD))
			.andExpect(status().isBadRequest());
	}

	@Test
	void noColumnInTheDatabaseCouldHoldACardNumberOrCredential() {
		var names = jdbc.sql("""
				SELECT table_name || '.' || column_name FROM information_schema.columns
				WHERE table_schema = 'public' AND table_name IN ('orders', 'sub_order', 'order_line', 'payment_attempt', 'sub_order_status_event')
				  AND (column_name ~* '(card|pan|cvv|cvc|expiry|upi|vpa|token|secret|password)')
				""").query(String.class).list();
		assertThat(names).as("no column is meant for card or UPI credentials").isEmpty();
	}

	@Test
	void aTestTokenIsNotStoredWithTheOrderEither() throws Exception {
		Shopper s = shopper();
		addToCart(s, "P6-PB", 1);
		place(s, newKey(), orderBody(cartTotal(s), "CARD", "tok_success")).andExpect(status().isCreated());
		String everything = jdbc.sql("SELECT row_to_json(a)::text FROM payment_attempt a").query(String.class).list().toString()
				+ jdbc.sql("SELECT row_to_json(o)::text FROM orders o").query(String.class).list();
		assertThat(everything).doesNotContain("tok_success");
		assertThat(jdbc.sql("SELECT reference FROM payment_attempt").query(String.class).single()).startsWith("mock_");
	}
}
