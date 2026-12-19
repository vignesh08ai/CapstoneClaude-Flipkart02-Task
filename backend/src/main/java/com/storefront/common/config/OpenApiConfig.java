package com.storefront.common.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

	@Bean
	OpenAPI storefrontOpenApi() {
		return new OpenAPI().info(new Info().title("Storefront API")
			.version("v1")
			.description("Customer-facing e-commerce API. Errors use the ApiError body: code, message, "
					+ "correlationId, optional fieldErrors."));
	}
}
