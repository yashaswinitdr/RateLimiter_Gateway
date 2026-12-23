package com.ratelimit.demo.gateway;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import com.ratelimit.demo.security.ClientIdentity;
import com.ratelimit.demo.service.RateLimitResult;
import com.ratelimit.demo.service.RateLimiterService;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.json.JsonMapper;

/**
 * Takes one token for every logged-in request before it reaches a controller or a backend.
 * SecurityConfig places it after the login check, so the identity can be trusted.
 */
@RequiredArgsConstructor
public class RateLimitFilter extends OncePerRequestFilter {

    /** The controller reads the result from here. */
    public static final String RESULT_ATTRIBUTE = "rateLimitResult";
    public static final String REMAINING_HEADER = "X-RateLimit-Remaining";

    // Everything is limited except this one path. That is safer than listing what to limit,
    // because a route someone forgets to list would have no limit.
    private static final RequestMatcher FREE_OF_CHARGE =
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/api/status");

    private final RateLimiterService rateLimiterService;
    private final JsonMapper jsonMapper;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwt) || FREE_OF_CHARGE.matches(request)) {
            chain.doFilter(request, response);
            return;
        }

        ClientIdentity client = ClientIdentity.from(jwt.getToken());
        RateLimitResult result = rateLimiterService.tryConsume(client.name(), client.role());
        response.setHeader(REMAINING_HEADER, String.valueOf(result.remaining()));

        if (result.allowed()) {
            request.setAttribute(RESULT_ATTRIBUTE, result);
            chain.doFilter(request, response);
        } else {
            reject(response, client, result);
        }
    }

    private void reject(HttpServletResponse response, ClientIdentity client, RateLimitResult result)
            throws IOException {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("error", "Rate limit exceeded");
        error.put("message", "Too many requests. Please try again later.");
        error.put("clientId", client.name());
        error.put("role", client.role());
        error.put("remaining", result.remaining());
        error.put("retryAfter", result.retryAfterSeconds() + " seconds");
        error.put("resetIn", result.resetInSeconds() + " seconds");
        error.put("timestamp", LocalDateTime.now().toString());

        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(result.retryAfterSeconds()));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(jsonMapper.writeValueAsString(error));
    }
}
