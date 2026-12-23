package com.ratelimit.demo.controller;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ratelimit.demo.gateway.RateLimitFilter;
import com.ratelimit.demo.security.ClientIdentity;
import com.ratelimit.demo.service.RateLimitResult;
import com.ratelimit.demo.service.RateLimiterService;

import lombok.RequiredArgsConstructor;

/** Two endpoints the gateway answers itself, for trying out the limiter. */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class TestController {

    private final RateLimiterService rateLimiterService;

    /** RateLimitFilter has already taken the token by the time this runs. */
    @GetMapping("/test")
    public Map<String, Object> testEndpoint(
            @AuthenticationPrincipal Jwt token,
            @RequestAttribute(RateLimitFilter.RESULT_ATTRIBUTE) RateLimitResult result) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("message", "Request successful");
        response.putAll(describe(ClientIdentity.from(token), result));
        return response;
    }

    /** Does not take a token. */
    @GetMapping("/status")
    public Map<String, Object> checkStatus(@AuthenticationPrincipal Jwt token) {
        ClientIdentity client = ClientIdentity.from(token);
        return describe(client, rateLimiterService.getStatus(client.name(), client.role()));
    }

    private static Map<String, Object> describe(ClientIdentity client, RateLimitResult result) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("clientId", client.name());
        body.put("role", client.role());
        body.put("remaining", result.remaining());
        body.put("resetIn", result.resetInSeconds() + " seconds");
        body.put("timestamp", LocalDateTime.now().toString());
        return body;
    }
}
