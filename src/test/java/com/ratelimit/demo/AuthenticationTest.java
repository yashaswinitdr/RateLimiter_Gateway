package com.ratelimit.demo;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.ratelimit.demo.security.Role;
import com.ratelimit.demo.security.TokenService;

@SpringBootTest(properties = {
        "rate-limiter.limits.user.capacity=2",
        "rate-limiter.limits.user.refill-period-seconds=3600",
        "rate-limiter.limits.admin.capacity=5",
        "rate-limiter.limits.admin.refill-period-seconds=3600"
})
@AutoConfigureMockMvc
class AuthenticationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private JwtEncoder appEncoder;

    @Test
    void loginGivesATokenThatWorks() throws Exception {
        checkLogin("demo-user", "test-user-password", "USER");
        checkLogin("demo-admin", "test-admin-password", "ADMIN");
    }

    @Test
    void badLoginsAreRejected() throws Exception {
        login("{\"username\":\"demo-user\",\"password\":\"wrong\"}").andExpect(status().isUnauthorized());
        login("{\"username\":\"nobody\",\"password\":\"wrong\"}").andExpect(status().isUnauthorized());
        login("{}").andExpect(status().isUnauthorized());
    }

    @Test
    void requestsWithoutATokenAreRejected() throws Exception {
        mockMvc.perform(get("/api/test")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/status")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/test").param("clientId", "alice")).andExpect(status().isUnauthorized());
    }

    @Test
    void changingTheRoleInsideATokenBreaksIt() throws Exception {
        String[] parts = tokenService.createToken(newClient(), Role.USER).split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        String forged = encode(payload.replace("USER", "ADMIN"));

        callStatus(parts[0] + "." + forged + "." + parts[2]).andExpect(status().isUnauthorized());
    }

    @Test
    void unsignedTokenIsRejected() throws Exception {
        String payload = tokenService.createToken(newClient(), Role.ADMIN).split("\\.")[1];

        callStatus(encode("{\"alg\":\"none\"}") + "." + payload + ".").andExpect(status().isUnauthorized());
    }

    @Test
    void tokenSignedWithAnotherKeyIsRejected() throws Exception {
        SecretKey otherKey = new SecretKeySpec("x".repeat(40).getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        JwtEncoder otherEncoder = new NimbusJwtEncoder(new ImmutableSecret<>(otherKey));

        callStatus(sign(otherEncoder, Instant.now().plusSeconds(600))).andExpect(status().isUnauthorized());
        // The same token signed with the app's own key is fine, so the key is what made it fail.
        callStatus(sign(appEncoder, Instant.now().plusSeconds(600))).andExpect(status().isOk());
    }

    @Test
    void expiredTokenIsRejected() throws Exception {
        // Spring accepts tokens up to 60 seconds late, in case two servers' clocks differ.
        callStatus(sign(appEncoder, Instant.now().minusSeconds(120))).andExpect(status().isUnauthorized());
    }

    @Test
    void adminsGetAHigherLimitThanUsers() throws Exception {
        expectAllowed(tokenService.createToken(newClient(), Role.USER), 2);
        expectAllowed(tokenService.createToken(newClient(), Role.ADMIN), 5);
    }

    @Test
    void neitherAClientIdParameterNorANewTokenGivesANewBucket() throws Exception {
        String client = newClient();
        expectAllowed(tokenService.createToken(client, Role.USER), 2);

        mockMvc.perform(get("/api/test").param("clientId", "someone-else")
                        .header("Authorization", "Bearer " + tokenService.createToken(client, Role.USER)))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.clientId").value(client));
    }

    private void checkLogin(String username, String password, String role) throws Exception {
        String body = login("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(body, "$.token");

        callStatus(token).andExpect(status().isOk())
                .andExpect(jsonPath("$.clientId").value(username))
                .andExpect(jsonPath("$.role").value(role));
    }

    private void expectAllowed(String token, int limit) throws Exception {
        for (int i = 0; i < limit; i++) {
            mockMvc.perform(get("/api/test").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(get("/api/test").header("Authorization", "Bearer " + token))
                .andExpect(status().isTooManyRequests());
    }

    private ResultActions login(String json) throws Exception {
        return mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions callStatus(String token) throws Exception {
        return mockMvc.perform(get("/api/status").header("Authorization", "Bearer " + token));
    }

    private static String sign(JwtEncoder encoder, Instant expiresAt) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(TokenService.ISSUER)
                .subject(newClient())
                .claim(TokenService.ROLE_CLAIM, "USER")
                .issuedAt(expiresAt.minusSeconds(900))
                .expiresAt(expiresAt)
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    private static String encode(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private static String newClient() {
        return "client-" + UUID.randomUUID();
    }
}
