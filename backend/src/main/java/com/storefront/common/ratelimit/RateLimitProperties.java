package com.storefront.common.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code storefront.rate-limit.*}.
 *
 * @param sessionCreatePerMinute how many new guest sessions one client address may start per minute
 * @param couponApplyPerMinute how many times one client address may try to apply a coupon code per minute,
 *        whether or not the code is right, so codes cannot be guessed in bulk (decision D-33)
 * @param orderPlacePerMinute how many times one client address may try to place an order per minute, whether or
 *        not it succeeds (decision D-41)
 */
@ConfigurationProperties(prefix = "storefront.rate-limit")
public record RateLimitProperties(@DefaultValue("20") int sessionCreatePerMinute,
		@DefaultValue("10") int couponApplyPerMinute, @DefaultValue("10") int orderPlacePerMinute) {
}
