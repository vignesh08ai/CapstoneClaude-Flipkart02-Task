package com.storefront.session;

import java.time.Instant;
import java.util.UUID;

/**
 * The visitor behind the current request. Controllers that need one declare a parameter of this
 * type; the request is rejected before the controller runs if there is no valid session, or, for
 * state-changing methods, if the CSRF token is missing or wrong.
 */
public record GuestSession(UUID id, String csrfToken, Instant expiresAt) {
}
