package com.storefront.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.storefront.common.idempotency.RequestHasher;

class RequestHasherTest {

	@Test
	void sameInputGivesSameHash() {
		assertThat(RequestHasher.hash("cart-1", "addr-2", "UPI")).isEqualTo(RequestHasher.hash("cart-1", "addr-2", "UPI"));
	}

	@Test
	void differentInputGivesDifferentHash() {
		assertThat(RequestHasher.hash("cart-1", "addr-2", "UPI")).isNotEqualTo(RequestHasher.hash("cart-1", "addr-2", "CARD"));
	}

	@Test
	void partBoundariesMatter() {
		assertThat(RequestHasher.hash("ab", "c")).isNotEqualTo(RequestHasher.hash("a", "bc"));
	}

	@Test
	void nullIsTreatedAsEmpty() {
		assertThat(RequestHasher.hash((String) null)).isEqualTo(RequestHasher.hash(""));
	}

	@Test
	void hashIsSha256Hex() {
		assertThat(RequestHasher.hash("x")).matches("[0-9a-f]{64}");
	}
}
