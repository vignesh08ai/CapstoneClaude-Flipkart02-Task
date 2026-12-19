package com.storefront.catalogue.importer;

import java.util.List;

/**
 * The import files contain problems. Every problem found is listed with its file and line, so a
 * data owner can fix them all in one pass instead of one error per run. Nothing is written to the
 * database when this is thrown.
 */
public class CatalogueImportException extends RuntimeException {

	/** Longest list shown in the message; the full list is still available from {@link #getProblems()}. */
	static final int MAX_SHOWN = 20;

	private final List<String> problems;

	public CatalogueImportException(List<String> problems) {
		super(describe(problems));
		this.problems = List.copyOf(problems);
	}

	public List<String> getProblems() {
		return problems;
	}

	private static String describe(List<String> problems) {
		StringBuilder text = new StringBuilder("Catalogue import failed with ")
			.append(problems.size())
			.append(problems.size() == 1 ? " problem:" : " problems:");
		problems.stream().limit(MAX_SHOWN).forEach(problem -> text.append("\n  - ").append(problem));
		if (problems.size() > MAX_SHOWN) {
			text.append("\n  ... and ").append(problems.size() - MAX_SHOWN).append(" more");
		}
		return text.toString();
	}
}
