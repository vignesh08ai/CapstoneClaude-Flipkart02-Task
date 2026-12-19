package com.storefront.catalogue;

import java.util.Set;

/** The languages the catalogue can be shown in (NFR-7). One definition, used by every endpoint. */
public final class Languages {

	/** Regular expression for validating a {@code lang} parameter. Must list the same values as {@link #SUPPORTED}. */
	public static final String PATTERN = "en|hi";

	public static final String DEFAULT = "en";

	public static final Set<String> SUPPORTED = Set.of("en", "hi");

	private Languages() {
	}
}
