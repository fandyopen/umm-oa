package com.seal.oa.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

@Service
public class JwtService {

    private final SecretKey key;
    private final long ttlSeconds;
    private final AuthSessionEpoch sessionEpoch;
    private final com.seal.oa.system.SystemSettingsService settings;

    public JwtService(
            @Value("${app.jwt.secret}") String secret,
            @Value("${app.jwt.ttl-seconds}") long ttlSeconds,
            AuthSessionEpoch sessionEpoch,
            com.seal.oa.system.SystemSettingsService settings
    ) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.ttlSeconds = ttlSeconds;
        this.sessionEpoch = sessionEpoch;
        this.settings = settings;
    }

    public String createToken(Long userId, String username) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("username", username)
                .claim("sessionEpoch", sessionEpoch.current())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(settings.sessionTtlSeconds(ttlSeconds))))
                .signWith(key)
                .compact();
    }

    public AuthContext.CurrentUser parse(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
        Number tokenEpoch = claims.get("sessionEpoch", Number.class);
        long epoch = tokenEpoch == null ? 0 : tokenEpoch.longValue();
        if (epoch != sessionEpoch.current()) throw new IllegalArgumentException("Session invalidated");
        return new AuthContext.CurrentUser(
                Long.valueOf(claims.getSubject()),
                claims.get("username", String.class)
        );
    }
}

