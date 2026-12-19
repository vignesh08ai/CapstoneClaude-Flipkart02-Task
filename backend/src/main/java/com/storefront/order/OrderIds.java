package com.storefront.order;

import java.security.SecureRandom;
import java.util.regex.Pattern;

/**
 * The order number the customer sees and quotes (decision D-36): {@code SF-} and twelve random characters in
 * three groups of four, for example {@code SF-7K3Q-9XM2-4TBD}. The characters are Crockford's base32 (digits and
 * letters without I, L, O and U, so it can be read over the phone), 60 random bits from a secure generator: too many to guess
 * even at the rate limit, and nothing in it reveals how many orders exist.
 */
final class OrderIds {

	static final Pattern FORMAT = Pattern.compile("^SF-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$");

	private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
	private static final SecureRandom RANDOM = new SecureRandom();

	private OrderIds() {
	}

	static String next() {
		StringBuilder id = new StringBuilder("SF-");
		for (int i = 0; i < 12; i++) {
			if (i > 0 && i % 4 == 0) {
				id.append('-');
			}
			id.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
		}
		return id.toString();
	}

	/** The id as typed: surrounding spaces and lower case are tolerated. Returns null when it cannot be an order number. */
	static String normalise(String raw) {
		if (raw == null) {
			return null;
		}
		String id = raw.trim().toUpperCase(java.util.Locale.ROOT);
		return FORMAT.matcher(id).matches() ? id : null;
	}
}
