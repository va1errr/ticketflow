package com.ticketflow.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.ticketflow.user.Role;
import com.ticketflow.user.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class JwtService {
    private static final Logger log = LoggerFactory.getLogger(JwtService.class);
    private static final String ISSUER = "ticketflow";

    private final SecretKey key;
    private final Duration ttl;
    private final JwtParser parser;

    public JwtService(@Value("${ticketflow.jwt.secret}") String secret,
                      @Value("${ticketflow.jwt.ttl}") Duration ttl) {
        if (ttl.isNegative() || ttl.toSeconds() < 1) {
            throw new IllegalArgumentException("Срок JWT должен быть не меньше секунды");
        }
        this.key = signingKey(secret);
        this.ttl = ttl;
        this.parser = Jwts.parser().verifyWith(key).requireIssuer(ISSUER)
                .sig().clear().add(Jwts.SIG.HS256).and().build();
    }

    AuthResponse issue(User user) {
        Instant now = Instant.now();
        String token = Jwts.builder()
                .issuer(ISSUER)
                .subject(user.getId().toString())
                .claim("role", user.getRole().name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
        return new AuthResponse(token, "Bearer", ttl.toSeconds());
    }

    CurrentUser verify(String token) {
        Claims claims = parser.parseSignedClaims(token).getPayload();
        long id = Long.parseLong(claims.getSubject());
        String role = claims.get("role", String.class);
        if (id <= 0 || role == null || claims.getExpiration() == null) {
            throw new IllegalArgumentException("Некорректный JWT");
        }
        return new CurrentUser(id, Role.valueOf(role));
    }

    private static SecretKey signingKey(String secret) {
        if (secret.isBlank()) {
            log.info("Используется временный ключ JWT. Для общего ключа задайте TICKETFLOW_JWT_SECRET");
            return Jwts.SIG.HS256.key().build();
        }
        if (secret.length() != 64) {
            throw new IllegalArgumentException("TICKETFLOW_JWT_SECRET должен содержать 64 hex-символа");
        }
        return new SecretKeySpec(HexFormat.of().parseHex(secret), "HmacSHA256");
    }
}
