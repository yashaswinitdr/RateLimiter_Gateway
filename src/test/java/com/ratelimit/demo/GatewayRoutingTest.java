package com.ratelimit.demo;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.ratelimit.demo.security.Role;
import com.ratelimit.demo.security.TokenService;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import io.restassured.specification.RequestSpecification;

/** Uses a small fake backend that records exactly what the gateway sends to it. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "rate-limiter.limits.user.capacity=3",
        "rate-limiter.limits.user.refill-period-seconds=3600",
        "spring.http.clients.read-timeout=1s"
})
class GatewayRoutingTest {

    private record Received(String method, String uri, Headers headers, String body) {
    }

    private static final List<Received> received = new CopyOnWriteArrayList<>();
    private static final HttpServer backend = startBackend();

    @DynamicPropertySource
    static void useTheFakeBackend(DynamicPropertyRegistry registry) {
        registry.add("gateway.products-url", () -> "http://localhost:" + backend.getAddress().getPort());
    }

    @LocalServerPort
    private int port;

    @Autowired
    private TokenService tokenService;

    private String client;

    @BeforeEach
    void setUp() {
        received.clear();
        client = "client-" + UUID.randomUUID();
    }

    @AfterAll
    static void stopBackend() {
        backend.stop(0);
    }

    @Test
    void forwardsTheRequestAndReturnsTheAnswer() {
        asClient().contentType("application/json").body("{\"name\":\"Desk\"}")
        .when().post("/api/products?dryRun=true")
        .then().statusCode(201)
                .header("X-RateLimit-Remaining", "2")
                .body("answer", equalTo("from the backend"));

        assertThat(received).hasSize(1);
        assertThat(received.get(0).method()).isEqualTo("POST");
        assertThat(received.get(0).uri()).isEqualTo("/products?dryRun=true");
        assertThat(received.get(0).body()).isEqualTo("{\"name\":\"Desk\"}");
    }

    @Test
    void limitedRequestsNeverReachTheBackend() {
        for (int i = 0; i < 3; i++) {
            asClient().when().get("/api/products/1").then().statusCode(201);
        }
        for (int i = 0; i < 4; i++) {
            asClient().when().get("/api/products/1").then().statusCode(429);
        }

        assertThat(received).hasSize(3);
    }

    @Test
    void requestsWithoutATokenNeverReachTheBackend() {
        given().port(port).when().get("/api/products").then().statusCode(401);

        assertThat(received).isEmpty();
    }

    @Test
    void theBackendGetsTheVerifiedIdentityAndNotTheToken() {
        asClient().header("X-User-Name", "someone-else").header("x-user-role", "ADMIN")
        .when().get("/api/products").then().statusCode(201);

        Headers headers = received.get(0).headers();
        assertThat(headers.get("X-User-Name")).containsExactly(client);
        assertThat(headers.get("X-User-Role")).containsExactly("USER");
        assertThat(headers.get("Authorization")).isNull();
    }

    @Test
    void writingThePathDifferentlyDoesNotAvoidTheLimit() {
        for (int i = 0; i < 3; i++) {
            asClient().when().get("/api/products").then().statusCode(201);
        }

        // %61 is another way to write the letter "a".
        asClient().urlEncodingEnabled(false).when().get("/%61pi/products").then().statusCode(429);
        assertThat(received).hasSize(3);
    }

    @Test
    void aSlowBackendGives504() {
        asClient().when().get("/api/products/slow").then().statusCode(504);
    }

    @Test
    void errorsFromTheBackendArePassedOn() {
        asClient().when().get("/api/products/missing").then().statusCode(404)
                .body("answer", equalTo("from the backend"));
    }

    private RequestSpecification asClient() {
        return given().port(port).auth().oauth2(tokenService.createToken(client, Role.USER));
    }

    private static HttpServer startBackend() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", GatewayRoutingTest::answer);
            server.setExecutor(Executors.newCachedThreadPool());
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void answer(HttpExchange exchange) throws IOException {
        String uri = exchange.getRequestURI().toString();
        received.add(new Received(exchange.getRequestMethod(), uri, exchange.getRequestHeaders(),
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
        if (uri.endsWith("/slow")) {
            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        byte[] body = "{\"answer\":\"from the backend\"}".getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        // 201 instead of the usual 200, to be sure the status really comes from the backend.
        exchange.sendResponseHeaders(uri.endsWith("/missing") ? 404 : 201, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }
}
