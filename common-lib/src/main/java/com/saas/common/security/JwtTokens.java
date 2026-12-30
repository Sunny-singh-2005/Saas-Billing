package com.saas.common.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

public class JwtTokens {
    private final SecretKey key;
    private final Duration lifetime;

    public JwtTokens(String secret, Duration lifetime) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.lifetime = lifetime;
    }

    public String create(AuthUser user) {
        Instant now = Instant.now();
        return Jwts.builder()
                .setSubject(user.email())
                .claim("uid", user.userId().toString())
                .claim("tenantId", user.tenantId().toString())
                .claim("role", user.role())
                .setIssuedAt(Date.from(now))
                .setExpiration(Date.from(now.plus(lifetime)))
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }

    public AuthUser parse(String token) {
        Claims c = Jwts.parserBuilder().setSigningKey(key).build().parseClaimsJws(token).getBody();
        String uid = c.get("uid", String.class);
        String tenantId = c.get("tenantId", String.class);
        String role = c.get("role", String.class);
        if (c.getExpiration() == null || uid == null || tenantId == null || role == null) {
            throw new JwtException("Required claim missing");
        }
        return new AuthUser(UUID.fromString(uid), UUID.fromString(tenantId), c.getSubject(), role);
    }
}
