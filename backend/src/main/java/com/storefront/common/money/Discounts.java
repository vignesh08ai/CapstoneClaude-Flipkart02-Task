package com.storefront.common.money;

import java.math.BigInteger;

/**
 * Shared price arithmetic. All amounts are integer paise and no floating point is used anywhere, so a
 * result is the same on every machine. The rounding rules (decision D-30):
 * <ul>
 * <li>a percentage of an amount is rounded to the nearest paisa, halves up ({@link #percentOf});</li>
 * <li>an amount shared across lines is split in proportion to line value with the largest-remainder
 * method, so the shares always add up to the amount exactly ({@link #allocate}).</li>
 * </ul>
 */
public final class Discounts {

	private Discounts() {
	}

	/**
	 * The "% off" shown next to a price: how far the selling price is below the list price (MRP),
	 * rounded to the nearest whole percent (halves up). Zero when there is no discount or the MRP is invalid.
	 */
	public static int percentOff(long mrpPaise, long pricePaise) {
		if (mrpPaise <= 0 || pricePaise >= mrpPaise) {
			return 0;
		}
		return (int) percentOf(mrpPaise - Math.max(pricePaise, 0), 100, mrpPaise);
	}

	/**
	 * {@code percent} percent of {@code amountPaise}, rounded to the nearest paisa, halves up.
	 * {@code percent} may be 0 to 100; the amount must not be negative.
	 */
	public static long percentOf(long amountPaise, int percent) {
		if (amountPaise < 0 || percent < 0 || percent > 100) {
			throw new IllegalArgumentException("amount must be >= 0 and percent between 0 and 100");
		}
		return percentOf(amountPaise, percent, 100);
	}

	/** amount x numerator / denominator, rounded to the nearest whole number, halves up. Exact for any long. */
	private static long percentOf(long amount, long numerator, long denominator) {
		BigInteger twice = BigInteger.valueOf(amount).multiply(BigInteger.valueOf(numerator)).shiftLeft(1)
			.add(BigInteger.valueOf(denominator));
		return twice.divide(BigInteger.valueOf(denominator).shiftLeft(1)).longValueExact();
	}

	/**
	 * Shares {@code totalPaise} across lines in proportion to their {@code weightsPaise} so that the shares
	 * add up to exactly {@code totalPaise}: every line first gets its exact share rounded down, then the
	 * leftover paise go one each to the lines with the largest fractional parts (a tie goes to the heavier
	 * line, then to the earlier one). No share is ever above its line's weight when the total is not above
	 * the sum of weights, and a line with weight 0 gets nothing.
	 *
	 * @throws IllegalArgumentException for a negative total or weight, a total above the sum of weights,
	 *         or a positive total with nothing to share it across
	 */
	public static long[] allocate(long totalPaise, long[] weightsPaise) {
		if (totalPaise < 0) {
			throw new IllegalArgumentException("total must not be negative");
		}
		int n = weightsPaise.length;
		BigInteger sum = BigInteger.ZERO;
		for (long w : weightsPaise) {
			if (w < 0) {
				throw new IllegalArgumentException("weights must not be negative");
			}
			sum = sum.add(BigInteger.valueOf(w));
		}
		long[] shares = new long[n];
		if (totalPaise == 0) {
			return shares;
		}
		if (sum.compareTo(BigInteger.valueOf(totalPaise)) < 0) {
			throw new IllegalArgumentException("total is more than the value to share it across");
		}
		BigInteger total = BigInteger.valueOf(totalPaise);
		BigInteger[] remainders = new BigInteger[n];
		long assigned = 0;
		for (int i = 0; i < n; i++) {
			BigInteger[] qr = total.multiply(BigInteger.valueOf(weightsPaise[i])).divideAndRemainder(sum);
			shares[i] = qr[0].longValueExact();
			remainders[i] = qr[1];
			assigned += shares[i];
		}
		long leftover = totalPaise - assigned;
		Integer[] order = new Integer[n];
		for (int i = 0; i < n; i++) {
			order[i] = i;
		}
		java.util.Arrays.sort(order, (a, b) -> {
			int byRemainder = remainders[b].compareTo(remainders[a]);
			if (byRemainder != 0) {
				return byRemainder;
			}
			int byWeight = Long.compare(weightsPaise[b], weightsPaise[a]);
			return byWeight != 0 ? byWeight : Integer.compare(a, b);
		});
		for (int k = 0; k < leftover; k++) {
			shares[order[k]]++;
		}
		return shares;
	}
}
