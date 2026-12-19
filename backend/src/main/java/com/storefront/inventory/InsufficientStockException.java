package com.storefront.inventory;

import java.util.List;

/**
 * Thrown by {@link InventoryService#deduct} when at least one variant cannot be supplied. Lists every short
 * variant, not just the first, so the customer can be told about all of them at once. It is a runtime
 * exception so that the surrounding order transaction rolls back every deduction made before it.
 */
public class InsufficientStockException extends RuntimeException {

	private final transient List<Shortage> shortages;

	public InsufficientStockException(List<Shortage> shortages) {
		super("Insufficient stock for " + shortages.size() + " variant(s)");
		this.shortages = List.copyOf(shortages);
	}

	public List<Shortage> shortages() {
		return shortages;
	}
}
