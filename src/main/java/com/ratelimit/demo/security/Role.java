package com.ratelimit.demo.security;

/** Each role has its own rate limit, set in application.yml. */
public enum Role {
    USER, ADMIN
}
