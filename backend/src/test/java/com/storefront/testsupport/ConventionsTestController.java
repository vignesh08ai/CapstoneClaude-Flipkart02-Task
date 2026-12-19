package com.storefront.testsupport;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.storefront.common.api.ApiException;
import com.storefront.common.idempotency.IdempotencyKey;

/** Test-only endpoints that exercise the shared API conventions. Not part of the application. */
@RestController
@RequestMapping("/test-support")
class ConventionsTestController {

	record Payload(@NotBlank String name, @Min(1) int quantity) {
	}

	@PostMapping("/validate")
	Payload validate(@Valid @RequestBody Payload payload) {
		return payload;
	}

	@GetMapping("/business-error")
	void businessError() {
		throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK", "Only 2 left");
	}

	@GetMapping("/boom")
	void boom() {
		throw new IllegalStateException("secret internal detail: jdbc:postgresql://db/internal");
	}

	@PostMapping("/idempotent")
	String idempotent(IdempotencyKey key) {
		return key.value();
	}
}
