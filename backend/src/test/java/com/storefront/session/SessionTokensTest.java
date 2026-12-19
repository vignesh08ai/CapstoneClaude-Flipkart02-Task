package com.storefront.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class SessionTokensTest {

	@Test
	void tokensAre256BitsInUrlSafeText() {
		String token = SessionTokens.generate();
		assertThat(token).hasSize(43).matches("[A-Za-z0-9_-]+");
		assertThat(SessionTokens.isWellFormed(token)).isTrue();
	}

	@Test
	void tokensDoNotRepeat() {
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < 5000; i++) {
			assertThat(seen.add(SessionTokens.generate())).isTrue();
		}
	}

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = { "short", "has spaces in it which is not allowed at all..", "contains/slash/and+plus/chars/xxxxxxxxxxxxxx",
			"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", // 44 characters: one too many
			"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", // 42 characters: one too few
			"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA;DROP" })
	void rejectsMalformedTokens(String bad) {
		assertThat(SessionTokens.isWellFormed(bad)).isFalse();
	}

	@Test
	void hashIsStable32BytesAndDiffersPerToken() {
		String a = SessionTokens.generate();
		String b = SessionTokens.generate();
		assertThat(SessionTokens.hash(a)).hasSize(32).isEqualTo(SessionTokens.hash(a));
		assertThat(SessionTokens.hash(a)).isNotEqualTo(SessionTokens.hash(b));
	}

	@Test
	void hashDoesNotContainTheToken() {
		String token = SessionTokens.generate();
		assertThat(new String(SessionTokens.hash(token), java.nio.charset.StandardCharsets.ISO_8859_1)).doesNotContain(token);
	}

	@Test
	void constantTimeEqualsComparesValues() {
		assertThat(SessionTokens.constantTimeEquals("abc", "abc")).isTrue();
		assertThat(SessionTokens.constantTimeEquals("abc", "abd")).isFalse();
		assertThat(SessionTokens.constantTimeEquals("abc", "abcd")).isFalse();
		assertThat(SessionTokens.constantTimeEquals("abc", null)).isFalse();
		assertThat(SessionTokens.constantTimeEquals(null, "abc")).isFalse();
		assertThat(SessionTokens.constantTimeEquals(null, null)).isFalse();
	}
}
