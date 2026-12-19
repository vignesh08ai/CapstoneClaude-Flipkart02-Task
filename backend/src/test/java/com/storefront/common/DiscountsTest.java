package com.storefront.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.storefront.common.money.Discounts;

class DiscountsTest {

	@Test
	void halfPriceIsFiftyPercent() {
		assertThat(Discounts.percentOff(99900, 49900)).isEqualTo(50);
	}

	@Test
	void roundsToTheNearestWholePercent() {
		assertThat(Discounts.percentOff(10000, 6667)).isEqualTo(33);
		assertThat(Discounts.percentOff(10000, 6650)).isEqualTo(34);
	}

	@Test
	void noDiscountWhenThePriceEqualsTheListPrice() {
		assertThat(Discounts.percentOff(199900, 199900)).isZero();
	}

	@Test
	void neverNegativeEvenIfDataIsWrongAndPriceIsAboveListPrice() {
		assertThat(Discounts.percentOff(5000, 8000)).isZero();
	}

	@Test
	void invalidListPriceGivesZeroInsteadOfDividingByZero() {
		assertThat(Discounts.percentOff(0, 0)).isZero();
		assertThat(Discounts.percentOff(-100, 50)).isZero();
	}

	@Test
	void handlesLargeAmountsExactly() {
		assertThat(Discounts.percentOff(2_299_900, 1_999_900)).isEqualTo(13);
	}
}
