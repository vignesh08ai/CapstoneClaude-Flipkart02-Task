package com.storefront.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Random;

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

	// ---- percentOf (D-30: nearest paisa, halves up) ----

	@Test
	void percentOfRoundsToTheNearestPaisaWithHalvesUp() {
		assertThat(Discounts.percentOf(10000, 10)).isEqualTo(1000);
		assertThat(Discounts.percentOf(1005, 10)).isEqualTo(101); // 100.5 rounds up
		assertThat(Discounts.percentOf(1004, 10)).isEqualTo(100); // 100.4 rounds down
		assertThat(Discounts.percentOf(1, 50)).isEqualTo(1); // 0.5 rounds up
		assertThat(Discounts.percentOf(0, 50)).isZero();
		assertThat(Discounts.percentOf(12345, 0)).isZero();
		assertThat(Discounts.percentOf(12345, 100)).isEqualTo(12345);
	}

	@Test
	void percentOfRejectsNonsense() {
		assertThatThrownBy(() -> Discounts.percentOf(-1, 10)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> Discounts.percentOf(100, -1)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> Discounts.percentOf(100, 101)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void percentOfIsExactForHugeAmounts() {
		assertThat(Discounts.percentOf(Long.MAX_VALUE, 100)).isEqualTo(Long.MAX_VALUE);
		assertThat(Discounts.percentOf(9_000_000_000_000_000_001L, 50)).isEqualTo(4_500_000_000_000_000_001L);
	}

	// ---- allocate (D-30: largest remainder, shares always add up) ----

	@Test
	void allocateSplitsInProportionAndTheSharesAddUp() {
		assertThat(Discounts.allocate(100, new long[] { 100, 100, 100 })).containsExactly(34, 33, 33);
		assertThat(Discounts.allocate(2, new long[] { 1, 1, 1 })).containsExactly(1, 1, 0);
		assertThat(Discounts.allocate(300, new long[] { 100, 200 })).containsExactly(100, 200);
	}

	@Test
	void allocateGivesTheLeftoverToTheLargestFractionThenTheHeavierLineThenTheEarlierOne() {
		// 7 over weights 1,2,4 (sum 7): exact shares 1,2,4, nothing left over
		assertThat(Discounts.allocate(7, new long[] { 1, 2, 4 })).containsExactly(1, 2, 4);
		// 5 over 3,3,1 (sum 7): exact 2.14, 2.14, 0.71 -> floors 2,2,0, one left over -> goes to the 0.71 line
		assertThat(Discounts.allocate(5, new long[] { 3, 3, 1 })).containsExactly(2, 2, 1);
		// equal fractions: the heavier line first
		assertThat(Discounts.allocate(1, new long[] { 1, 2 })).containsExactly(0, 1);
		// equal fractions and weights: the earlier line first
		assertThat(Discounts.allocate(1, new long[] { 5, 5 })).containsExactly(1, 0);
	}

	@Test
	void allocateGivesAZeroWeightLineNothingAndHandlesEmptyOrZeroTotals() {
		assertThat(Discounts.allocate(10, new long[] { 0, 10, 0 })).containsExactly(0, 10, 0);
		assertThat(Discounts.allocate(0, new long[] { 5, 5 })).containsExactly(0, 0);
		assertThat(Discounts.allocate(0, new long[] {})).isEmpty();
		assertThat(Discounts.allocate(0, new long[] { 0, 0 })).containsExactly(0, 0);
	}

	@Test
	void allocateRejectsWhatCannotBeShared() {
		assertThatThrownBy(() -> Discounts.allocate(-1, new long[] { 5 })).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> Discounts.allocate(1, new long[] { -1, 5 })).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> Discounts.allocate(1, new long[] {})).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> Discounts.allocate(1, new long[] { 0, 0 })).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> Discounts.allocate(11, new long[] { 5, 5 })).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void allocateDoesNotOverflowWhereATimesBWould() {
		// 5e10 x 5e10 = 2.5e21 is far above Long.MAX_VALUE; the result must still be exact
		long[] shares = Discounts.allocate(50_000_000_000L, new long[] { 50_000_000_000L, 50_000_000_000L });
		assertThat(shares[0] + shares[1]).isEqualTo(50_000_000_000L);
		assertThat(shares).containsExactly(25_000_000_000L, 25_000_000_000L);
	}

	@Test
	void allocateProperty_sharesAlwaysAddUpNeverExceedTheirLineAndNeverGoNegative() {
		Random random = new Random(20261219L); // fixed seed: the same cases on every run
		for (int round = 0; round < 20_000; round++) {
			int n = 1 + random.nextInt(8);
			long[] weights = new long[n];
			long sum = 0;
			for (int i = 0; i < n; i++) {
				weights[i] = random.nextInt(4) == 0 ? 0 : 1 + random.nextInt(random.nextBoolean() ? 20 : 5_000_000);
				sum += weights[i];
			}
			if (sum == 0) {
				continue;
			}
			long total = random.nextInt(5) == 0 ? sum : (long) (random.nextDouble() * (sum + 1));
			total = Math.min(total, sum);
			long[] shares = Discounts.allocate(total, weights);
			long added = 0;
			for (int i = 0; i < n; i++) {
				assertThat(shares[i]).as("round %d line %d", round, i).isBetween(0L, weights[i]);
				added += shares[i];
			}
			assertThat(added).as("round %d: shares add up", round).isEqualTo(total);
			// fairness: within one paisa of the exact proportional share
			for (int i = 0; i < n; i++) {
				java.math.BigDecimal exact = java.math.BigDecimal.valueOf(total).multiply(java.math.BigDecimal.valueOf(weights[i]))
					.divide(java.math.BigDecimal.valueOf(sum), 20, java.math.RoundingMode.HALF_UP);
				assertThat(java.math.BigDecimal.valueOf(shares[i]).subtract(exact).abs().doubleValue()).isLessThan(1.0);
			}
		}
	}
}
