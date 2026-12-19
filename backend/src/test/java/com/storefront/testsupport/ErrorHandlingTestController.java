package com.storefront.testsupport;

import jakarta.validation.constraints.Min;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Test-only endpoints that trigger each kind of failure the global handler must translate. */
@RestController
@RequestMapping("/test-support/errors")
@Validated
class ErrorHandlingTestController {

	private final JdbcClient jdbc;

	ErrorHandlingTestController(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Class-level @Validated makes a broken @Min throw ConstraintViolationException. */
	@GetMapping("/constraint")
	String constraint(@RequestParam @Min(1) int n) {
		return "ok " + n;
	}

	/** Inserts the same unique value twice, as two racing requests would. */
	@PostMapping("/integrity")
	void integrity() {
		jdbc.sql("DELETE FROM brand WHERE name = 'integrity-test'").update();
		jdbc.sql("INSERT INTO brand (name) VALUES ('integrity-test')").update();
		jdbc.sql("INSERT INTO brand (name) VALUES ('integrity-test')").update();
	}

	@GetMapping("/not-implemented")
	void notImplemented() {
		throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED);
	}

	@GetMapping("/unusual-status")
	void unusualStatus() {
		throw new ResponseStatusException(HttpStatusCode.valueOf(499), "client went away");
	}
}
