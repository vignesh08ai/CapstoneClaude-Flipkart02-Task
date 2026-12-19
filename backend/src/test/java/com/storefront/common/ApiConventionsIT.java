package com.storefront.common;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.storefront.testsupport.IntegrationTest;

/** One error format, correlation ids and idempotency keys (NFR-9, FR-3.6). */
@IntegrationTest
class ApiConventionsIT {

	@Autowired
	MockMvc mvc;

	// ---- correlation id ----

	@Test
	void generatesCorrelationIdWhenAbsent() throws Exception {
		mvc.perform(get("/actuator/health"))
			.andExpect(status().isOk())
			.andExpect(header().string("X-Correlation-Id",
					matchesPattern("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")));
	}

	@Test
	void echoesWellFormedCorrelationId() throws Exception {
		mvc.perform(get("/actuator/health").header("X-Correlation-Id", "client-trace-12345"))
			.andExpect(header().string("X-Correlation-Id", "client-trace-12345"));
	}

	@Test
	void replacesMalformedCorrelationId() throws Exception {
		mvc.perform(get("/actuator/health").header("X-Correlation-Id", "bad id with spaces\tand\u0001chars"))
			.andExpect(header().string("X-Correlation-Id", not(containsString(" "))));
	}

	// ---- error format ----

	@Test
	void validationErrorListsEachField() throws Exception {
		mvc.perform(post("/test-support/validate").contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"\",\"quantity\":0}"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.correlationId").isNotEmpty())
			.andExpect(jsonPath("$.fieldErrors", hasSize(2)))
			.andExpect(jsonPath("$.fieldErrors[?(@.field=='name')]").exists())
			.andExpect(jsonPath("$.fieldErrors[?(@.field=='quantity')]").exists());
	}

	@Test
	void businessErrorUsesItsStatusAndCode() throws Exception {
		mvc.perform(get("/test-support/business-error"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("INSUFFICIENT_STOCK"))
			.andExpect(jsonPath("$.message").value("Only 2 left"));
	}

	@Test
	void unexpectedErrorDoesNotLeakInternals() throws Exception {
		mvc.perform(get("/test-support/boom"))
			.andExpect(status().isInternalServerError())
			.andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
			.andExpect(jsonPath("$.correlationId").isNotEmpty())
			.andExpect(content().string(not(containsString("jdbc"))))
			.andExpect(content().string(not(containsString("secret"))));
	}

	@Test
	void unknownRouteUsesApiErrorBody() throws Exception {
		mvc.perform(get("/does-not-exist"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"))
			.andExpect(jsonPath("$.correlationId").isNotEmpty());
	}

	@Test
	void malformedJsonUsesApiErrorBody() throws Exception {
		mvc.perform(post("/test-support/validate").contentType(MediaType.APPLICATION_JSON).content("{not json"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("BAD_REQUEST"));
	}

	// ---- idempotency key ----

	@Test
	void missingIdempotencyKeyIsRejected() throws Exception {
		mvc.perform(post("/test-support/idempotent"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));
	}

	@Test
	void malformedIdempotencyKeyIsRejected() throws Exception {
		mvc.perform(post("/test-support/idempotent").header("Idempotency-Key", "short"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"));
		mvc.perform(post("/test-support/idempotent").header("Idempotency-Key", "has spaces in it 1234567890"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"));
	}

	@Test
	void validIdempotencyKeyReachesController() throws Exception {
		mvc.perform(post("/test-support/idempotent").header("Idempotency-Key", "3f2b8c1e-aaaa-4bbb-8ccc-1234567890ab"))
			.andExpect(status().isOk())
			.andExpect(content().string("3f2b8c1e-aaaa-4bbb-8ccc-1234567890ab"));
	}

	// ---- OpenAPI ----

	@Test
	void openApiDocumentIsPublished() throws Exception {
		mvc.perform(get("/v3/api-docs"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.info.title").value("Storefront API"));
	}
}
