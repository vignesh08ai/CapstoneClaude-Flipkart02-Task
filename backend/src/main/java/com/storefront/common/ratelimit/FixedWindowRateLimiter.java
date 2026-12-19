package com.storefront.common.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Allows each key (for example a client address) a fixed number of calls per time window.
 *
 * <p>State is in memory on one server, which is enough to stop a single client flooding an endpoint.
 * With several instances each keeps its own count, so the effective limit is the configured limit
 * times the number of instances.
 */
public final class FixedWindowRateLimiter {

	/** Outcome of one attempt. {@code retryAfterSeconds} is only meaningful when not allowed. */
	public record Decision(boolean allowed, long retryAfterSeconds) {
	}

	private record Counter(long window, int count) {
	}

	/** Above this many tracked keys, counters from finished windows are removed. */
	private static final int PURGE_THRESHOLD = 10_000;

	private final int limit;
	private final long windowMillis;
	private final Clock clock;
	private final ConcurrentHashMap<String, Counter> counters = new ConcurrentHashMap<>();

	public FixedWindowRateLimiter(int limit, Duration window, Clock clock) {
		if (limit < 1) {
			throw new IllegalArgumentException("limit must be at least 1");
		}
		if (window.toMillis() < 1) {
			throw new IllegalArgumentException("window must be at least 1 millisecond");
		}
		this.limit = limit;
		this.windowMillis = window.toMillis();
		this.clock = clock;
	}

	public Decision tryAcquire(String key) {
		long now = clock.millis();
		long currentWindow = now / windowMillis;
		if (counters.size() > PURGE_THRESHOLD) {
			counters.values().removeIf(counter -> counter.window() < currentWindow);
		}

		Counter updated = counters.merge(key, new Counter(currentWindow, 1),
				(existing, fresh) -> existing.window() == currentWindow
						? new Counter(currentWindow, existing.count() + 1)
						: fresh);

		if (updated.count() <= limit) {
			return new Decision(true, 0);
		}
		long millisLeft = (currentWindow + 1) * windowMillis - now;
		return new Decision(false, Math.max(1, (millisLeft + 999) / 1000));
	}

	/** Number of keys currently tracked. For tests and monitoring. */
	public int trackedKeys() {
		return counters.size();
	}
}
