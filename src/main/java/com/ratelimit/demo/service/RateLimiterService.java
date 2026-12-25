package com.ratelimit.demo.service;

import java.util.List;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import com.ratelimit.demo.config.RateLimitProperties;
import com.ratelimit.demo.config.RateLimitProperties.Limit;
import com.ratelimit.demo.security.Role;

import lombok.RequiredArgsConstructor;

/**
 * Token bucket limiter. Each client has a bucket of tokens in Redis, a request costs one token,
 * and tokens come back at a steady rate. The logic is in scripts/token_bucket.lua.
 */
@Service
@RequiredArgsConstructor
public class RateLimiterService {

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> TOKEN_BUCKET =
            RedisScript.of(new ClassPathResource("scripts/token_bucket.lua"), List.class);

    private final RedisTemplate<String, String> redisTemplate;
    private final RateLimitProperties properties;

    /** Takes one token if there is one. */
    public RateLimitResult tryConsume(String clientId, Role role) {
        return runScript(clientId, role, 1);
    }

    /** Looks at the bucket without taking a token. */
    public RateLimitResult getStatus(String clientId, Role role) {
        return runScript(clientId, role, 0);
    }

    private RateLimitResult runScript(String clientId, Role role, int tokensToTake) {
        Limit limit = properties.limits().get(role);
        // Not "rate_limit:", which the old counter used with a different Redis data type.
        List<?> reply = redisTemplate.execute(
                TOKEN_BUCKET,
                List.of("token_bucket:" + clientId),
                String.valueOf(limit.capacity()),
                String.valueOf(limit.refillTokens()),
                String.valueOf(limit.refillPeriodSeconds() * 1000L),
                String.valueOf(tokensToTake));

        return new RateLimitResult(
                asLong(reply.get(0)) == 1,
                asLong(reply.get(1)),
                roundUpToSeconds(asLong(reply.get(2))),
                roundUpToSeconds(asLong(reply.get(3))));
    }

    private static long asLong(Object value) {
        return ((Number) value).longValue();
    }

    private static long roundUpToSeconds(long ms) {
        return (ms + 999) / 1000;
    }
}
