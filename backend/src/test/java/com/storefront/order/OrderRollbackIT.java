package com.storefront.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.storefront.payment.MockPaymentGateway;
import com.storefront.testsupport.CheckoutTestBase;

/**
 * Design review F-1: if the order cannot be saved after the payment was taken, everything is rolled back and the
 * payment is voided, so no money stays reserved and no stock stays taken.
 */
class OrderRollbackIT extends CheckoutTestBase {

	@MockitoSpyBean
	OrderRepository orders;
	@Autowired
	MockPaymentGateway gateway;

	@Test
	void aFailureAfterThePaymentRollsBackStockAndVoidsThePayment() throws Exception {
		Shopper s = shopper();
		insertCoupon("ROLL", "FLAT", 1_000, null, 0, 5, 0);
		addToCart(s, "P6-PB", 2);
		applyCoupon(s, "ROLL").andExpect(status().isOk());
		long total = cartTotal(s);
		doThrow(new DataAccessResourceFailureException("simulated failure: Failing row contains (Asha Verma, 9876543210)"))
			.when(orders).insertStatusEvent(anyLong(), anyString());

		place(s, newKey(), orderBody(total, "CARD", "tok_success"))
			.andExpect(status().isInternalServerError())
			.andExpect(jsonPath("$.code").value("ORDER_NOT_SAVED"))
			.andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Asha"))));

		assertThat(gateway.openAuthorizations()).as("the authorisation was voided").isZero();
		assertThat(orderCount()).isZero();
		assertThat(stock("P6-PB")).isEqualTo(15);
		assertThat(jdbc.sql("SELECT used_count FROM coupon WHERE code = 'ROLL'").query(Integer.class).single()).isZero();
		assertThat(cartQuantity(s, "P6-PB")).isEqualTo(2);
	}
}
