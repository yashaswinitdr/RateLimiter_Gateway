package com.ratelimit.demo.security;

import java.nio.charset.StandardCharsets;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.ratelimit.demo.gateway.RateLimitFilter;
import com.ratelimit.demo.service.RateLimiterService;

import jakarta.servlet.DispatcherType;
import tools.jackson.databind.json.JsonMapper;

@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http, RateLimiterService rateLimiterService, JsonMapper jsonMapper) throws Exception {
        return http
                // CSRF abuses cookies that browsers send by themselves. We use no cookies.
                .csrf(AbstractHttpConfigurer::disable)
                // Stateless: no server session, every request must bring its own token.
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests
                        // Without this, a real 500 error would be reported as a 401.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/login").permitAll()
                        .anyRequest().authenticated())
                // Reads "Authorization: Bearer <token>" and checks it with the JwtDecoder below.
                .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults()))
                // Requests without a valid token are rejected before they reach the limiter.
                .addFilterAfter(new RateLimitFilter(rateLimiterService, jsonMapper), AuthorizationFilter.class)
                .build();
    }

    @Bean
    SecretKey jwtKey(@Value("${auth.jwt-secret}") String secret) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalArgumentException("JWT_SECRET must be at least 32 characters");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey jwtKey) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(jwtKey));
    }

    /** Checks the signature (HS256 only), the expiry time and who issued the token. */
    @Bean
    JwtDecoder jwtDecoder(SecretKey jwtKey) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(jwtKey)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(TokenService.ISSUER));
        return decoder;
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /** Two demo accounts kept in memory. A real system would load users from a database. */
    @Bean
    UserDetailsService users(
            PasswordEncoder encoder,
            @Value("${auth.demo-user-password}") String userPassword,
            @Value("${auth.demo-admin-password}") String adminPassword) {
        return new InMemoryUserDetailsManager(
                account("demo-user", userPassword, Role.USER, encoder),
                account("demo-admin", adminPassword, Role.ADMIN, encoder));
    }

    @Bean
    AuthenticationManager authenticationManager(UserDetailsService users, PasswordEncoder encoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(encoder);
        return new ProviderManager(provider);
    }

    private static UserDetails account(String name, String password, Role role, PasswordEncoder encoder) {
        if (password.isBlank()) {
            throw new IllegalArgumentException("Set a password for " + name);
        }
        return User.withUsername(name).password(encoder.encode(password)).roles(role.name()).build();
    }
}
