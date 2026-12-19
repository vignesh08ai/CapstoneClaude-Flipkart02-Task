package com.storefront.common.config;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class TimeConfig {

	/** One clock for the application so time-dependent code (expiry, return windows) is testable. */
	@Bean
	Clock clock() {
		return Clock.systemUTC();
	}
}
