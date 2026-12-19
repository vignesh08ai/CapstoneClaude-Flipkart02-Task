package com.storefront.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

class OrderIdsTest {

	@Test
	void anIdLooksLikeSfAndThreeGroupsOfFourWithoutConfusingLetters() {
		for (int i = 0; i < 2_000; i++) {
			String id = OrderIds.next();
			assertThat(id).matches("^SF-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$");
			assertThat(id).doesNotContain("I", "L", "O", "U").hasSize(17);
		}
	}

	@Test
	void tenThousandIdsDoNotRepeat() {
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < 10_000; i++) {
			assertThat(seen.add(OrderIds.next())).isTrue();
		}
	}

	@Test
	void normaliseAcceptsLowerCaseAndSpacesAndRejectsEverythingElse() {
		assertThat(OrderIds.normalise("  sf-7k3q-9xm2-4tbd ")).isEqualTo("SF-7K3Q-9XM2-4TBD");
		assertThat(OrderIds.normalise("SF-7K3Q-9XM2-4TBD")).isEqualTo("SF-7K3Q-9XM2-4TBD");
		assertThat(OrderIds.normalise(null)).isNull();
		assertThat(OrderIds.normalise("")).isNull();
		assertThat(OrderIds.normalise("SF-7K3Q-9XM2")).isNull();
		assertThat(OrderIds.normalise("SF-7K3Q-9XM2-4TBI")).isNull();
		assertThat(OrderIds.normalise("12345")).isNull();
		assertThat(OrderIds.normalise("SF-7K3Q-9XM2-4TBD' OR '1'='1")).isNull();
	}
}
