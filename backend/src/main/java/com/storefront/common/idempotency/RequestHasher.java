package com.storefront.common.idempotency;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Fingerprint of a request, stored next to the idempotency key. Reusing a key with a different
 * request must be rejected instead of returning the first request's order (design review F-10).
 */
public final class RequestHasher {

	private RequestHasher() {
	}

	/**
	 * SHA-256 over the parts, each prefixed with its length so that ("ab","c") and ("a","bc")
	 * hash differently.
	 */
	public static String hash(String... parts) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			for (String part : parts) {
				byte[] bytes = (part == null ? "" : part).getBytes(StandardCharsets.UTF_8);
				digest.update((bytes.length + ":").getBytes(StandardCharsets.UTF_8));
				digest.update(bytes);
			}
			return HexFormat.of().formatHex(digest.digest());
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 is required by the Java platform", e);
		}
	}
}
