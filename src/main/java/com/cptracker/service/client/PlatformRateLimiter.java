package com.cptracker.service.client;

import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Shared, per-platform fair concurrency limiter with minimum request spacing and 429 cooldown.
 * <p>
 * Each platform owns its own instance so a rate limit or failure on one platform never slows
 * down or blocks another. The fair semaphore is NEVER held while sleeping for pacing or backoff.
 */
public class PlatformRateLimiter {

    private static final long MAX_COOLDOWN_MS = 60_000L;

    private final String platform;
    private final Semaphore semaphore;
    private final long minIntervalMs;
    private final long baseBackoffMs;
    private final int maxRetries;
    private final Object pacingLock = new Object();
    private long nextAllowedPacingMs = 0L;
    private final AtomicLong cooldownUntilMs = new AtomicLong(0L);

    public PlatformRateLimiter(
            String platform,
            int maxConcurrentRequests,
            long minIntervalMs,
            long baseBackoffMs,
            int maxRetries
    ) {
        this.platform = platform;
        this.semaphore = new Semaphore(Math.max(1, maxConcurrentRequests), true);
        this.minIntervalMs = Math.max(0L, minIntervalMs);
        this.baseBackoffMs = Math.max(100L, baseBackoffMs);
        this.maxRetries = Math.max(0, maxRetries);
    }

    public String getPlatform() {
        return platform;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public long getMinIntervalMs() {
        return minIntervalMs;
    }

    /**
     * Sleeps OUTSIDE the semaphore for any shared 429 cooldown and minimum request interval,
     * then acquires a fair semaphore permit for a single HTTP attempt.
     * Caller MUST invoke {@link #release()} in a finally block.
     */
    public void acquire() throws InterruptedException {
        while (true) {
            long now = System.currentTimeMillis();
            long cooldownRemaining = cooldownUntilMs.get() - now;
            if (cooldownRemaining > 0L) {
                Thread.sleep(cooldownRemaining);
                continue;
            }

            long waitMs = 0L;
            if (minIntervalMs > 0L) {
                synchronized (pacingLock) {
                    now = System.currentTimeMillis();
                    if (nextAllowedPacingMs > now) {
                        waitMs = nextAllowedPacingMs - now;
                        nextAllowedPacingMs += minIntervalMs;
                    } else {
                        nextAllowedPacingMs = now + minIntervalMs;
                    }
                }
            }
            if (waitMs > 0L) {
                Thread.sleep(waitMs);
            }

            semaphore.acquire();
            // Re-check cooldown after acquiring; if another thread hit 429 meanwhile, yield permit and wait.
            long postAcquireCooldown = cooldownUntilMs.get() - System.currentTimeMillis();
            if (postAcquireCooldown > 0L) {
                semaphore.release();
                Thread.sleep(postAcquireCooldown);
                continue;
            }
            return;
        }
    }

    /**
     * Releases the fair semaphore permit acquired by {@link #acquire()}.
     */
    public void release() {
        semaphore.release();
    }

    /**
     * Records a 429 / rate-limit signal and sets a shared exponential cooldown for this platform only.
     */
    public long recordRateLimit(int attempt) {
        long backoff = Math.min(MAX_COOLDOWN_MS, baseBackoffMs * (1L << Math.min(attempt, 5)));
        long until = System.currentTimeMillis() + backoff;
        cooldownUntilMs.accumulateAndGet(until, Math::max);
        return backoff;
    }

    /**
     * Sleeps for a transient retry backoff OUTSIDE the semaphore.
     */
    public void sleepRetryBackoff(int attempt) throws InterruptedException {
        if (attempt > 0) {
            long backoff = Math.min(MAX_COOLDOWN_MS, baseBackoffMs * attempt);
            Thread.sleep(backoff);
        }
    }

    public boolean isInCooldown() {
        return cooldownUntilMs.get() > System.currentTimeMillis();
    }
}
