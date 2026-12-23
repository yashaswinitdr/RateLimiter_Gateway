package com.ratelimit.demo;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.ratelimit.demo.security.Role;
import com.ratelimit.demo.security.TokenService;

/** Nothing listens on port 1, so the gateway cannot connect. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "gateway.products-url=http://localhost:1")
class BackendDownTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TokenService tokenService;

    @Test
    void anUnreachableBackendGives502() {
        given().port(port).auth().oauth2(tokenService.createToken("client-" + UUID.randomUUID(), Role.USER))
        .when().get("/api/products")
        .then().statusCode(502)
                .body("error", equalTo("The service is not available"));
    }
}
