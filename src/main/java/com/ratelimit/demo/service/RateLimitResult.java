package com.ratelimit.demo.service;

/** The limiter's answer for one client, all taken from the same moment in Redis. */
public record RateLimitResult(
        boolean allowed,
        long remaining,
        long retryAfterSeconds,
        long resetInSeconds) {
}
