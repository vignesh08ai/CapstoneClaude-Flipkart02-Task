package com.storefront.inventory;

/** One variant that could not be supplied in the requested quantity: what was wanted and what there is. */
public record Shortage(long variantId, int requested, int available) {
}
