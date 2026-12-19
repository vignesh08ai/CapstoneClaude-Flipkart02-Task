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
}
