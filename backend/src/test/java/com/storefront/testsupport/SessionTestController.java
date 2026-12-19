package com.storefront.testsupport;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.storefront.session.GuestSession;

/** Test-only endpoints standing in for the cart and orders, which will also take a GuestSession. */
@RestController
@RequestMapping("/test-support/session")
class SessionTestController {

	@GetMapping
	String read(GuestSession session) {
		return session.id().toString();
	}

	@PostMapping
	String create(GuestSession session) {
		return session.id().toString();
	}

	@PutMapping
	String replace(GuestSession session) {
		return session.id().toString();
	}

	@PatchMapping
	String patch(GuestSession session) {
		return session.id().toString();
	}

	@DeleteMapping
	String delete(GuestSession session) {
		return session.id().toString();
	}
}
