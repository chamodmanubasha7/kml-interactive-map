package com.kmlmap.auth;

import com.kmlmap.exception.ApiException;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Counts events per key (an email address or an IP address) in a sliding time window, in memory. Used to
 * slow down password guessing and email flooding. The counts are lost at restart, which only gives an
 * attacker a fresh start every restart.
 */
public final class RateLimiter {

    private static final int MAX_KEYS = 100_000;

    private final String name;
    private final int limit;
    private final Duration window;
    private final Clock clock;
    private final Map<String, Deque<Long>> events = new ConcurrentHashMap<>();

    public RateLimiter(String name, int limit, Duration window) {
        this(name, limit, window, Clock.systemUTC());
    }

    RateLimiter(String name, int limit, Duration window, Clock clock) {
        this.name = name;
        this.limit = limit;
        this.window = window;
        this.clock = clock;
    }

    /** Seconds until the key may try again, or 0 when it is not blocked. */
    public long secondsBlocked(String key) {
        Deque<Long> times = events.get(key);
        if (times == null) {
            return 0;
        }
        long now = clock.millis();
        synchronized (times) {
            prune(times, now);
            if (times.size() < limit) {
                return 0;
            }
            return Math.max(1, (times.peekFirst() + window.toMillis() - now + 999) / 1000);
        }
    }

    /** Throws 429 when the key is blocked. */
    public void check(String key) {
        long seconds = secondsBlocked(key);
        if (seconds > 0) {
            throw tooMany(seconds);
        }
    }

    public void record(String key) {
        long now = clock.millis();
        if (events.size() > MAX_KEYS) {
            events.entrySet().removeIf(e -> {
                synchronized (e.getValue()) {
                    prune(e.getValue(), now);
                    return e.getValue().isEmpty();
                }
            });
        }
        Deque<Long> times = events.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (times) {
            prune(times, now);
            times.addLast(now);
        }
    }

    /** Checks, then counts this attempt. */
    public void acquire(String key) {
        check(key);
        record(key);
    }

    public void reset(String key) {
        events.remove(key);
    }

    private void prune(Deque<Long> times, long now) {
        long oldest = now - window.toMillis();
        while (!times.isEmpty() && times.peekFirst() <= oldest) {
            times.pollFirst();
        }
    }

    private ApiException tooMany(long seconds) {
        long minutes = (seconds + 59) / 60;
        String wait = seconds < 90 ? seconds + " seconds" : minutes + " minutes";
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_REQUESTS",
                "Too many " + name + ". Try again in " + wait + ".", Map.of("retryAfterSeconds", seconds));
    }
}
