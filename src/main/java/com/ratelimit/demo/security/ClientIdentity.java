package com.ratelimit.demo.security;

import org.springframework.security.oauth2.jwt.Jwt;

/** Who is calling. Both values come from the signed token, so the caller cannot change them. */
public record ClientIdentity(String name, Role role) {

    public static ClientIdentity from(Jwt token) {
        return new ClientIdentity(
                token.getSubject(),
                Role.valueOf(token.getClaimAsString(TokenService.ROLE_CLAIM)));
    }
}
