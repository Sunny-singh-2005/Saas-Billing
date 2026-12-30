package com.saas.common.security;

import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JwtTokensTest {
    private final AuthUser user = new AuthUser(UUID.randomUUID(), UUID.randomUUID(), "a@b.com", "ADMIN");

    @Test
    void roundTripKeepsTenant() {
        JwtTokens tokens = new JwtTokens("x".repeat(32), Duration.ofHours(1));
        assertEquals(user, tokens.parse(tokens.create(user)));
    }

    @Test
    void rejectsOtherKeyAndExpiredTokens() {
        JwtTokens tokens = new JwtTokens("x".repeat(32), Duration.ofHours(1));
        String foreign = new JwtTokens("y".repeat(32), Duration.ofHours(1)).create(user);
        String expired = new JwtTokens("x".repeat(32), Duration.ofSeconds(-60)).create(user);
        assertThrows(JwtException.class, () -> tokens.parse(foreign));
        assertThrows(JwtException.class, () -> tokens.parse(expired));
    }
}
