package com.storefront.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

import com.storefront.testsupport.IntegrationTest;

/** The remaining branches of the global error handler (NFR-9; code review F11 and F12 and the coverage gaps). */
@IntegrationTest
class ErrorHandlingIT {

	@Autowired
	MockMvc mvc;

	@Test
	void brokenConstraintOnAParameterIsAValidationError() throws Exception {
		mvc.perform(get("/test-support/errors/constraint").param("n", "0"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.fieldErrors[0].field").value("constraint.n"))
			.andExpect(jsonPath("$.correlationId").isNotEmpty());
		mvc.perform(get("/test-support/errors/constraint").param("n", "5")).andExpect(status().isOk());
	}

	@Test
	void aDatabaseRuleViolationIsAConflictThatDoesNotLeakDetails() throws Exception {
		mvc.perform(post("/test-support/errors/integrity"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("CONFLICT"))
			.andExpect(content().string(not(containsString("brand"))))
			.andExpect(content().string(not(containsString("duplicate"))))
			.andExpect(content().string(not(containsString("integrity-test"))))
			.andExpect(content().string(not(containsString("constraint"))));
	}

	@Test
	void anUnusualStatusCodeGetsAGenericCodeInsteadOfCrashing() throws Exception {
		mvc.perform(get("/test-support/errors/unusual-status"))
			.andExpect(status().is(499))
			.andExpect(jsonPath("$.code").value("HTTP_499"));
	}

	@Test
	void errorCodesDoNotDependOnTheServersLanguageSettings() throws Exception {
		Locale original = Locale.getDefault();
		try {
			// In Turkish, "i" upper-cases to a dotted capital that would corrupt "NOT_IMPLEMENTED".
			Locale.setDefault(Locale.forLanguageTag("tr-TR"));
			mvc.perform(get("/test-support/errors/not-implemented"))
				.andExpect(status().isNotImplemented())
				.andExpect(jsonPath("$.code").value("NOT_IMPLEMENTED"));
			assertThat("implemented".toUpperCase()).as("sanity check: the Turkish locale really is active").contains("\u0130");
		}
		finally {
			Locale.setDefault(original);
		}
	}

	@Test
	void methodNotAllowedHasAStableCode() throws Exception {
		mvc.perform(post("/api/v1/products"))
			.andExpect(status().isMethodNotAllowed())
			.andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
	}
}
