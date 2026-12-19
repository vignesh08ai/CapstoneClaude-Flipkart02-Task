package com.storefront.common.ratelimit;

import java.time.Clock;
import java.time.Duration;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(RateLimitProperties.class)
class RateLimitConfig {

	/** Stops one client from filling the sessions table by starting sessions in a loop. */
	@Bean
	FixedWindowRateLimiter sessionCreateLimiter(RateLimitProperties properties, Clock clock) {
		return new FixedWindowRateLimiter(properties.sessionCreatePerMinute(), Duration.ofMinutes(1), clock);
	}

	/** Stops one client from guessing coupon codes by trying them in a loop (decision D-33). */
	@Bean
	FixedWindowRateLimiter couponApplyLimiter(RateLimitProperties properties, Clock clock) {
		return new FixedWindowRateLimiter(properties.couponApplyPerMinute(), Duration.ofMinutes(1), clock);
	}

	/** Stops one client from placing orders in a loop, for example to drain stock or probe coupons (decision D-41). */
	@Bean
	FixedWindowRateLimiter orderPlaceLimiter(RateLimitProperties properties, Clock clock) {
		return new FixedWindowRateLimiter(properties.orderPlacePerMinute(), Duration.ofMinutes(1), clock);
	}
}
