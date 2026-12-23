package com.ratelimit.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.ratelimit.demo.security.Role;
import com.ratelimit.demo.security.TokenService;

/** Small bucket for quick tests: 3 tokens, and 1 token comes back every 2 seconds. */
@SpringBootTest(properties = {
        "rate-limiter.limits.user.capacity=3",
        "rate-limiter.limits.user.refill-tokens=1",
        "rate-limiter.limits.user.refill-period-seconds=2"
})
@AutoConfigureMockMvc
class TokenBucketTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RedisTemplate<String, String> redisTemplate;

    @Autowired
    private TokenService tokenService;

    private String client;

    @BeforeEach
    void useANewClient() {
        client = "client-" + UUID.randomUUID();
    }

    @Test
    void allowsRequestsUntilTheBucketIsEmptyThenReturns429() throws Exception {
        call(client).andExpect(status().isOk()).andExpect(jsonPath("$.remaining").value(2));
        call(client).andExpect(status().isOk()).andExpect(jsonPath("$.remaining").value(1));
        call(client).andExpect(status().isOk()).andExpect(jsonPath("$.remaining").value(0));
        call(client).andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.error").value("Rate limit exceeded"))
                .andExpect(jsonPath("$.remaining").value(0));
    }

    @Test
    void tokensComeBackOneAtATime() throws Exception {
        emptyBucket(client);

        Thread.sleep(2200); // enough time for one token, not two

        call(client).andExpect(status().isOk());
        call(client).andExpect(status().isTooManyRequests());
    }

    @Test
    void eachClientHasItsOwnBucket() throws Exception {
        emptyBucket(client);

        call("other-" + client).andExpect(status().isOk()).andExpect(jsonPath("$.remaining").value(2));
    }

    @Test
    void checkingStatusDoesNotUseAToken() throws Exception {
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(get("/api/status").header("Authorization", bearer(client)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.remaining").value(3));
        }
    }

    @Test
    void bucketKeyExpiresWhenTheBucketWouldBeFull() throws Exception {
        emptyBucket(client);

        Long ttlMs = redisTemplate.getExpire("token_bucket:" + client, TimeUnit.MILLISECONDS);

        assertThat(ttlMs).isBetween(1L, 6000L); // 3 tokens x 2 seconds
    }

    private void emptyBucket(String clientId) throws Exception {
        for (int i = 0; i < 3; i++) {
            call(clientId).andExpect(status().isOk());
        }
    }

    private ResultActions call(String clientId) throws Exception {
        return mockMvc.perform(get("/api/test").header("Authorization", bearer(clientId)));
    }

    private String bearer(String clientId) {
        return "Bearer " + tokenService.createToken(clientId, Role.USER);
    }
}
