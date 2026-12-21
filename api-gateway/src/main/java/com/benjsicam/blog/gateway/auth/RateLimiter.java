package com.benjsicam.blog.gateway.auth;

import com.benjsicam.blog.gateway.http.ApiError;
import com.benjsicam.blog.gateway.http.ErrorCode;
import com.benjsicam.blog.gateway.http.ErrorMessages;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Fixed-window rate limits, counted in Redis, so that every replica of the gateway shares them. A request over a limit
 * is answered TOO_MANY_REQUESTS, with a Retry-After header of the seconds left in the window.
 */
@Component
public class RateLimiter {

    /** A hit of a limit for a key. */
    public record Hit(RateLimit limit, String subject) {}

    // The first hit of a window starts its expiry. Returns the count and the time left in the
    // window.
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> HIT =
            RedisScript.of(
                    """
                    local count = redis.call('INCR', KEYS[1])
                    if count == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
                    return { count, redis.call('PTTL', KEYS[1]) }
                    """,
                    List.class);

    // Counts a hit against every key (ARGV: the limit and window of each key, in turn), but only if
    // none of them is
    // used up yet: all or nothing, at once. Returns 0, or the time left in the window of a key that
    // was used up.
    private static final RedisScript<Long> RESERVE =
            RedisScript.of(
                    """
                    for i = 1, #KEYS do
                      if tonumber(redis.call('GET', KEYS[i]) or '0') >= tonumber(ARGV[2 * i - 1]) then
                        return math.max(1, redis.call('PTTL', KEYS[i]))
                      end
                    end
                    for i = 1, #KEYS do
                      if redis.call('INCR', KEYS[i]) == 1 then redis.call('PEXPIRE', KEYS[i], ARGV[2 * i]) end
                    end
                    return 0
                    """,
                    Long.class);

    // Takes one hit back from every key that still counts one
    private static final RedisScript<Long> RELEASE =
            RedisScript.of(
                    """
                    for i = 1, #KEYS do
                      if tonumber(redis.call('GET', KEYS[i]) or '0') > 0 then redis.call('DECR', KEYS[i]) end
                    end
                    return 0
                    """,
                    Long.class);

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    private final StringRedisTemplate redis;

    public RateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /**
     * The key of an account by its email, known or not: a hash, so that neither Redis nor the logs keep the email, and
     * the same for every spelling of it.
     */
    public static String accountKey(String email) {
        try {
            byte[] hash =
                    MessageDigest.getInstance("SHA-256")
                            .digest(
                                    email.trim()
                                            .toLowerCase(Locale.ROOT)
                                            .getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Counts a hit of each limit, and refuses the request if any of them is over its limit. */
    public void consume(Hit... hits) {
        long retryAfter = 0;
        for (Hit hit : hits) {
            RateLimit limit = hit.limit();
            List<?> result =
                    redis.execute(
                            HIT, List.of(key(hit)), String.valueOf(limit.window().toMillis()));
            long count = ((Number) result.get(0)).longValue();
            long ttl = ((Number) result.get(1)).longValue();
            if (count > limit.limit()) {
                // The key is a client address, a hashed email or an account id, which tells nothing
                // more than the name
                log.atWarn()
                        .addKeyValue("rateLimit", limit.key())
                        .addKeyValue("limit", limit.limit())
                        .addKeyValue("windowMs", limit.window().toMillis())
                        .log("Rate limit exceeded");
                retryAfter = Math.max(retryAfter, seconds(ttl));
            }
        }
        if (retryAfter > 0) {
            throw tooManyRequests(retryAfter);
        }
    }

    /**
     * Counts a hit of each limit, but only if none of them is used up: all or nothing, at once, so that parallel
     * requests cannot all pass a limit that none of them has reached yet.
     */
    public void reserve(Hit... hits) {
        List<String> keys = new ArrayList<>();
        List<String> limits = new ArrayList<>();
        for (Hit hit : hits) {
            keys.add(key(hit));
            limits.add(String.valueOf(hit.limit().limit()));
            limits.add(String.valueOf(hit.limit().window().toMillis()));
        }
        Long ttl = redis.execute(RESERVE, keys, limits.toArray());
        if (ttl == null || ttl <= 0) {
            return;
        }
        log.atWarn()
                .addKeyValue(
                        "rateLimits", List.of(hits).stream().map(hit -> hit.limit().key()).toList())
                .log("Rate limit exceeded");
        throw tooManyRequests(seconds(ttl));
    }

    /** Takes back a hit of each limit that {@link #reserve} counted. */
    public void release(Hit... hits) {
        redis.execute(RELEASE, List.of(hits).stream().map(RateLimiter::key).toList());
    }

    /** Forgets the hits of a limit for a key. */
    public void reset(Hit hit) {
        redis.delete(key(hit));
    }

    private static long seconds(long ttlMillis) {
        return Math.max(1, (ttlMillis + 999) / 1000);
    }

    private static ApiError tooManyRequests(long retryAfter) {
        return new ApiError(
                ErrorCode.TOO_MANY_REQUESTS,
                ErrorMessages.TOO_MANY_ATTEMPTS,
                Map.of("Retry-After", String.valueOf(retryAfter)));
    }

    private static String key(Hit hit) {
        return RedisKeys.rateLimit(hit.limit().key(), hit.subject());
    }
}
