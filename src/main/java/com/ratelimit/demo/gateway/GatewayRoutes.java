package com.ratelimit.demo.gateway;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.stripPrefix;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.web.servlet.function.RequestPredicates.path;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import com.ratelimit.demo.security.ClientIdentity;

/** Which paths are forwarded to which backend service. */
@Configuration
public class GatewayRoutes {

    static final String USER_HEADER = "X-User-Name";
    static final String ROLE_HEADER = "X-User-Role";

    @Bean
    RouterFunction<ServerResponse> productsRoute(@Value("${gateway.products-url}") String productsUrl) {
        return route("products")
                .route(path("/api/products").or(path("/api/products/**")), http())
                .before(uri(productsUrl))
                .before(stripPrefix(1)) // /api/products/1 becomes /products/1
                .before(GatewayRoutes::replaceTokenWithIdentity)
                .onError(ResourceAccessException.class, (error, request) -> backendFailed(error))
                .build();
    }

    /**
     * The backend gets the verified name and role, not the token itself. "set" overwrites
     * anything the caller sent under the same names, so nobody can pretend to be someone else.
     */
    private static ServerRequest replaceTokenWithIdentity(ServerRequest request) {
        JwtAuthenticationToken user = (JwtAuthenticationToken) request.principal().orElseThrow();
        ClientIdentity client = ClientIdentity.from(user.getToken());
        return ServerRequest.from(request)
                .headers(headers -> {
                    headers.remove(HttpHeaders.AUTHORIZATION);
                    headers.set(USER_HEADER, client.name());
                    headers.set(ROLE_HEADER, client.role().name());
                })
                .build();
    }

    private static ServerResponse backendFailed(Throwable error) {
        Throwable cause = error.getCause();
        boolean tooSlow = cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException;
        return ServerResponse
                .status(tooSlow ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.BAD_GATEWAY)
                .body(Map.of("error", tooSlow ? "The service took too long" : "The service is not available"));
    }
}
