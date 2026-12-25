package com.ratelimit.demo.controller;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.ratelimit.demo.security.Role;
import com.ratelimit.demo.security.TokenService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class AuthController {

    private static final String ROLE_PREFIX = "ROLE_"; // Spring Security adds this to role names

    private final AuthenticationManager authenticationManager;
    private final TokenService tokenService;

    public record LoginRequest(String username, String password) {
    }

    @PostMapping("/auth/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest request) {
        Authentication user;
        try {
            user = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(request.username(), request.password()));
        } catch (AuthenticationException e) {
            // Same answer for a wrong name and a wrong password, so names cannot be guessed.
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Wrong username or password"));
        }

        return ResponseEntity.ok(Map.of(
                "token", tokenService.createToken(user.getName(), roleOf(user)),
                "expiresInSeconds", tokenService.lifetimeSeconds()));
    }

    private static Role roleOf(Authentication user) {
        return user.getAuthorities().stream()
                .map(authority -> authority.getAuthority())
                .filter(name -> name.startsWith(ROLE_PREFIX))
                .map(name -> Role.valueOf(name.substring(ROLE_PREFIX.length())))
                .findFirst()
                .orElseThrow();
    }
}
