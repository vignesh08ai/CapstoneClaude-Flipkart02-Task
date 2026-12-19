package com.storefront.common;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import com.storefront.testsupport.EmbeddedPostgresConfig;

/**
 * F5 and NFR-8: with default settings (what production runs) the API documentation is not published. This test
 * deliberately does NOT use @IntegrationTest, which switches the documentation on.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(EmbeddedPostgresConfig.class)
class ApiDocsDisabledIT {

	@Autowired
	MockMvc mvc;

	@Test
	void apiDocumentIsNotPublishedByDefault() throws Exception {
		mvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
		mvc.perform(get("/v3/api-docs.yaml")).andExpect(status().isNotFound());
	}

	@Test
	void swaggerUiIsNotPublishedByDefault() throws Exception {
		mvc.perform(get("/swagger-ui.html")).andExpect(status().isNotFound());
		mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isNotFound());
	}

	@Test
	void theApiItselfStillWorks() throws Exception {
		mvc.perform(get("/api/v1/session")).andExpect(status().isOk());
	}
}
