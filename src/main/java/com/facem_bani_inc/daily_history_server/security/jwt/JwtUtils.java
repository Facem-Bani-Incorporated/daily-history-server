package com.facem_bani_inc.daily_history_server.security.jwt;

import com.facem_bani_inc.daily_history_server.security.service.UserDetailsImpl;
import io.jsonwebtoken.*;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.security.Key;
import java.util.Date;

@Component
public class JwtUtils {

    private static final Logger logger = LoggerFactory.getLogger(JwtUtils.class);

    static final long RENEW_AFTER_MS = 24L * 60 * 60 * 1000;

    @Value("${server.jwtSecret}")
    private String jwtSecret;

    @Value("${server.jwtExpirationMs}")
    private long jwtExpirationMs;

    private Key signingKey;
    private JwtParser jwtParser;

    @PostConstruct
    private void init() {
        this.signingKey = Keys.hmacShaKeyFor(Decoders.BASE64.decode(jwtSecret));
        this.jwtParser = Jwts.parserBuilder().setSigningKey(signingKey).build();
    }

    public String generateJwtToken(Authentication authentication) {
        UserDetailsImpl userPrincipal = (UserDetailsImpl) authentication.getPrincipal();
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .setSubject(userPrincipal.getUsername())
                .setIssuedAt(new Date(now))
                .setExpiration(new Date(now + jwtExpirationMs))
                .signWith(signingKey, SignatureAlgorithm.HS256)
                .compact();
    }

    public String getUserNameFromJwtToken(String token) {
        return jwtParser.parseClaimsJws(token).getBody().getSubject();
    }

    /**
     * Whether a (already validated) token is old enough to be swapped for a fresh one.
     * Sessions slide: any visit at least a day after the token was issued earns a new
     * one, so only a user who stays away for the whole lifetime has to sign in again.
     */
    public boolean shouldRenew(String token) {
        Date issuedAt = jwtParser.parseClaimsJws(token).getBody().getIssuedAt();
        return issuedAt != null && System.currentTimeMillis() - issuedAt.getTime() >= RENEW_AFTER_MS;
    }

    public boolean validateJwtToken(String authToken) {
        try {
            jwtParser.parse(authToken);
            return true;
        } catch (MalformedJwtException e) {
            logger.error("Invalid JWT token: {}", e.getMessage());
        } catch (ExpiredJwtException e) {
            logger.error("JWT token is expired: {}", e.getMessage());
        } catch (UnsupportedJwtException e) {
            logger.error("JWT token is unsupported: {}", e.getMessage());
        } catch (IllegalArgumentException e) {
            logger.error("JWT claims string is empty: {}", e.getMessage());
        }
        return false;
    }
}
