package com.storefront.common.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code storefront.rate-limit.*}.
 *
 * @param sessionCreatePerMinute how many new guest sessions one client address may start per minute
 */
@ConfigurationProperties(prefix = "storefront.rate-limit")
public record RateLimitProperties(@DefaultValue("20") int sessionCreatePerMinute) {
}
