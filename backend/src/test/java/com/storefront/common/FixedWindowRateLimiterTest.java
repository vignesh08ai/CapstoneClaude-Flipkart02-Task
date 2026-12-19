package com.storefront.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import com.storefront.common.ratelimit.FixedWindowRateLimiter;

class FixedWindowRateLimiterTest {

	/** A clock the test moves by hand. */
	static final class ManualClock extends Clock {

		private Instant now = Instant.parse("2026-12-19T10:00:00Z");

		void advance(Duration d) {
			now = now.plus(d);
		}

		@Override
		public ZoneOffset getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(java.time.ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}
	}

	private final ManualClock clock = new ManualClock();

	@Test
	void allowsUpToTheLimitThenBlocks() {
		FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(3, Duration.ofMinutes(1), clock);

		assertThat(limiter.tryAcquire("a").allowed()).isTrue();
		assertThat(limiter.tryAcquire("a").allowed()).isTrue();
		assertThat(limiter.tryAcquire("a").allowed()).isTrue();
		assertThat(limiter.tryAcquire("a").allowed()).isFalse();
		assertThat(limiter.tryAcquire("a").allowed()).isFalse();
	}

	@Test
	void eachKeyHasItsOwnAllowance() {
		FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(1, Duration.ofMinutes(1), clock);

		assertThat(limiter.tryAcquire("a").allowed()).isTrue();
		assertThat(limiter.tryAcquire("a").allowed()).isFalse();
		assertThat(limiter.tryAcquire("b").allowed()).isTrue();
	}

	@Test
	void theAllowanceComesBackWhenTheWindowEnds() {
		FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(1, Duration.ofMinutes(1), clock);
		assertThat(limiter.tryAcquire("a").allowed()).isTrue();
		assertThat(limiter.tryAcquire("a").allowed()).isFalse();

		clock.advance(Duration.ofMinutes(1));

		assertThat(limiter.tryAcquire("a").allowed()).isTrue();
	}

	@Test
	void blockedCallsTellHowLongToWait() {
		FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(1, Duration.ofMinutes(1), clock);
		limiter.tryAcquire("a");

		// the clock starts exactly on a minute boundary, so a full minute remains
		FixedWindowRateLimiter.Decision blocked = limiter.tryAcquire("a");
		assertThat(blocked.allowed()).isFalse();
		assertThat(blocked.retryAfterSeconds()).isEqualTo(60);

		clock.advance(Duration.ofSeconds(45));
		assertThat(limiter.tryAcquire("a").retryAfterSeconds()).isEqualTo(15);

		clock.advance(Duration.ofMillis(14_500));
		assertThat(limiter.tryAcquire("a").retryAfterSeconds()).as("never tells the client to wait zero seconds").isEqualTo(1);
	}

	@Test
	void aBlockedCallDoesNotExtendTheBlock() {
		FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(1, Duration.ofMinutes(1), clock);
		limiter.tryAcquire("a");
		for (int i = 0; i < 100; i++) {
			limiter.tryAcquire("a");
		}

		clock.advance(Duration.ofMinutes(1));
		assertThat(limiter.tryAcquire("a").allowed()).isTrue();
	}

	@Test
	void finishedWindowsAreForgottenWhenManyKeysAreTracked() {
		FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(5, Duration.ofMinutes(1), clock);
		for (int i = 0; i <= 10_000; i++) {
			limiter.tryAcquire("client-" + i);
		}
		assertThat(limiter.trackedKeys()).isEqualTo(10_001);

		clock.advance(Duration.ofMinutes(2));
		limiter.tryAcquire("someone-new");

		assertThat(limiter.trackedKeys()).as("old counters were purged").isEqualTo(1);
	}

	@Test
	void safeUnderConcurrentUse() throws Exception {
		FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(50, Duration.ofMinutes(1), clock);
		var pool = java.util.concurrent.Executors.newFixedThreadPool(8);
		var allowed = new java.util.concurrent.atomic.AtomicInteger();
		var tasks = new java.util.ArrayList<java.util.concurrent.Future<?>>();
		for (int i = 0; i < 400; i++) {
			tasks.add(pool.submit(() -> {
				if (limiter.tryAcquire("shared").allowed()) {
					allowed.incrementAndGet();
				}
			}));
		}
		for (var task : tasks) {
			task.get();
		}
		pool.shutdown();

		assertThat(allowed.get()).as("exactly the limit gets through, no more, no fewer").isEqualTo(50);
	}

	@Test
	void rejectsNonsenseSettings() {
		assertThatThrownBy(() -> new FixedWindowRateLimiter(0, Duration.ofMinutes(1), clock)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new FixedWindowRateLimiter(1, Duration.ZERO, clock)).isInstanceOf(IllegalArgumentException.class);
	}
}
