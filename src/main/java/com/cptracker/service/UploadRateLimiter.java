package com.cptracker.service;

import com.cptracker.config.TrackerProperties;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-IP sliding-window rate limiter applied to file uploads (not progress checks).
 */
@Service
public class UploadRateLimiter {

    private final int maxRequests;
    private final int windowSeconds;
    private final Map<String, Deque<Instant>> hitsByIp = new ConcurrentHashMap<>();

    public UploadRateLimiter(TrackerProperties properties) {
        this.maxRequests = properties.getUploadRateLimit();
        this.windowSeconds = properties.getUploadRateWindowSeconds();
    }

    /**
     * Checks whether the given client IP may upload now, recording the attempt if allowed.
     */
    public synchronized RateLimitResult tryAcquire(String clientIp) {
        Instant now = Instant.now();
        Instant cutoff = now.minusSeconds(windowSeconds);

        pruneStaleKeys(cutoff);

        Deque<Instant> timestamps = hitsByIp.computeIfAbsent(clientIp, ignored -> new ArrayDeque<>());
        while (!timestamps.isEmpty() && !timestamps.peekFirst().isAfter(cutoff)) {
            timestamps.pollFirst();
        }

        if (timestamps.size() >= maxRequests) {
            Instant oldest = timestamps.peekFirst();
            long waitSeconds = Math.max(1L, Duration.between(now, oldest.plusSeconds(windowSeconds)).toSeconds() + 1);
            return new RateLimitResult(false, waitSeconds);
        }

        timestamps.addLast(now);
        return new RateLimitResult(true, 0);
    }

    /**
     * Clears tracked upload timestamps (used in tests).
     */
    public synchronized void reset() {
        hitsByIp.clear();
    }

    private void pruneStaleKeys(Instant cutoff) {
        Iterator<Map.Entry<String, Deque<Instant>>> it = hitsByIp.entrySet().iterator();
        while (it.hasNext()) {
            Deque<Instant> dq = it.next().getValue();
            if (dq.isEmpty() || !dq.peekLast().isAfter(cutoff)) {
                it.remove();
            }
        }
    }

    public record RateLimitResult(boolean allowed, long retryAfterSeconds) {
    }
}
