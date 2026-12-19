package com.storefront.common.money;

/** Shared price arithmetic. All amounts are integer paise. */
public final class Discounts {

	private Discounts() {
	}

	/**
	 * The "% off" shown next to a price: how far the selling price is below the list price (MRP),
	 * rounded to the nearest whole percent. Zero when there is no discount or the MRP is invalid.
	 */
	public static int percentOff(long mrpPaise, long pricePaise) {
		if (mrpPaise <= 0 || pricePaise >= mrpPaise) {
			return 0;
		}
		return (int) Math.round((mrpPaise - pricePaise) * 100.0 / mrpPaise);
	}
}
