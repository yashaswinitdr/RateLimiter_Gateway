package com.ratelimit.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import com.ratelimit.demo.security.Role;
import com.ratelimit.demo.security.TokenService;

/**
 * Sends many requests for one client at the same moment and counts how many get through.
 * It only uses the HTTP endpoint, so the same test works for any limiter implementation.
 */
@SpringBootTest(properties = "rate-limiter.limits.user.refill-period-seconds=3600") // no refill during the test
@AutoConfigureMockMvc
class RateLimiterConcurrencyTest {

    private static final int LIMIT = 10;
    private static final int THREADS = 50;
    private static final int ROUNDS = 20;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Test
    void concurrentRequestsNeverExceedTheLimit() throws Exception {
        List<Integer> allowedPerRound = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            for (int round = 0; round < ROUNDS; round++) {
                allowedPerRound.add(countAllowed(pool, "race-" + UUID.randomUUID()));
            }
        } finally {
            pool.shutdownNow();
        }

        System.out.println("Allowed per round (limit " + LIMIT + ", " + THREADS
                + " simultaneous requests): " + allowedPerRound);
        assertThat(allowedPerRound).containsOnly(LIMIT);
    }

    private int countAllowed(ExecutorService pool, String clientId) throws Exception {
        String token = tokenService.createToken(clientId, Role.USER);
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> statuses = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            statuses.add(pool.submit(() -> {
                ready.countDown();
                start.await(); // hold every thread here, then release them together
                return mockMvc.perform(get("/api/test").header("Authorization", "Bearer " + token))
                        .andReturn().getResponse().getStatus();
            }));
        }
        ready.await();
        start.countDown();

        int allowed = 0;
        for (Future<Integer> status : statuses) {
            int code = status.get();
            assertThat(code).isIn(200, 429);
            if (code == 200) {
                allowed++;
            }
        }
        return allowed;
    }
}
