package com.storefront.session;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code storefront.session.*}.
 *
 * @param ttl how long a session lives without a visit (30 days, NFR-8a)
 * @param touchInterval a visit extends the session at most this often, so reading a page does not write to the database every time
 * @param secureCookie send the cookie over HTTPS only; set false only for local development over plain HTTP
 */
@ConfigurationProperties(prefix = "storefront.session")
public record SessionProperties(
		@DefaultValue("30d") Duration ttl,
		@DefaultValue("1h") Duration touchInterval,
		@DefaultValue("true") boolean secureCookie) {

	/** "__Host-" makes browsers reject the cookie unless it is Secure, host-only and path "/". */
	public String cookieName() {
		return secureCookie ? "__Host-sid" : "sid";
	}
}
