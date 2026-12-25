package com.ratelimit.demo.config;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

import com.ratelimit.demo.security.Role;

/** Reads the rate-limiter.limits section of application.yml, one entry per role. */
@ConfigurationProperties("rate-limiter")
public record RateLimitProperties(Map<Role, Limit> limits) {

    public RateLimitProperties {
        for (Role role : Role.values()) {
            if (limits == null || !limits.containsKey(role)) {
                throw new IllegalArgumentException("No rate limit configured for role " + role);
            }
        }
    }

    public record Limit(int capacity, int refillTokens, int refillPeriodSeconds) {

        public Limit {
            if (capacity < 1 || refillTokens < 1 || refillPeriodSeconds < 1) {
                throw new IllegalArgumentException("rate-limiter settings must all be 1 or more");
            }
        }
    }
}
