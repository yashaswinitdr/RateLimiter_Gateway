package com.ratelimit.demo;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.ratelimit.demo.security.Role;
import com.ratelimit.demo.security.TokenService;

import io.restassured.builder.RequestSpecBuilder;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;

/** Black-box API tests: real HTTP calls to the app running on a free port. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "rate-limiter.limits.user.capacity=3",
        "rate-limiter.limits.user.refill-period-seconds=3600"
})
class ApiRestAssuredTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TokenService tokenService;

    private RequestSpecification api;

    @BeforeEach
    void setUp() {
        api = new RequestSpecBuilder().setBaseUri("http://localhost").setPort(port).build();
    }

    @Test
    void loginThenCallTheApi() {
        String token = given().spec(api).contentType(ContentType.JSON)
                .body("{\"username\":\"demo-user\",\"password\":\"test-user-password\"}")
        .when().post("/auth/login")
        .then().statusCode(200)
                .contentType(ContentType.JSON)
                .body("token", not(emptyString()))
                .body("expiresInSeconds", equalTo(900))
                .extract().path("token");

        given().spec(api).auth().oauth2(token)
        .when().get("/api/status")
        .then().statusCode(200)
                .body("clientId", equalTo("demo-user"))
                .body("role", equalTo("USER"));
    }

    @Test
    void wrongPasswordGivesNoToken() {
        given().spec(api).contentType(ContentType.JSON)
                .body("{\"username\":\"demo-user\",\"password\":\"wrong\"}")
        .when().post("/auth/login")
        .then().statusCode(401)
                .body("error", notNullValue())
                .body("token", equalTo(null));
    }

    @Test
    void brokenJsonIsABadRequestNotAServerError() {
        given().spec(api).contentType(ContentType.JSON).body("{not json")
        .when().post("/auth/login")
        .then().statusCode(400);
    }

    @Test
    void missingTokenTellsTheClientHowToAuthenticate() {
        given().spec(api)
        .when().get("/api/test")
        .then().statusCode(401)
                .header("WWW-Authenticate", containsString("Bearer"));
    }

    /** Boundary check: the last allowed request passes and the next one fails. */
    @Test
    void theRequestAfterTheLastTokenGets429() {
        String token = tokenService.createToken("client-" + UUID.randomUUID(), Role.USER);

        for (int remaining = 2; remaining >= 0; remaining--) {
            given().spec(api).auth().oauth2(token)
            .when().get("/api/test")
            .then().statusCode(200).body("remaining", equalTo(remaining));
        }

        given().spec(api).auth().oauth2(token)
        .when().get("/api/test")
        .then().statusCode(429)
                .header("Retry-After", matchesPattern("[1-9]\\d*"))
                .body("error", equalTo("Rate limit exceeded"))
                .body("remaining", equalTo(0));
    }
}
