package com.facem_bani_inc.daily_history_server.stats;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The data behind the owners' private statistics page. The page sends the password with every
 * request as {@code Authorization: Stats base64(password)}, so there is no session to steal.
 */
@RestController
@RequestMapping("/api/v1/stats")
@RequiredArgsConstructor
public class StatsController {

    private static final String SCHEME = "Stats ";
    private static final int WRONG_PER_ADDRESS = 8;
    private static final int WRONG_IN_TOTAL = 60;

    private final StatsProperties properties;
    private final StatsService stats;

    /** Wrong passwords by address and in total, so guessing from many addresses stops as well. */
    private final Cache<String, AtomicInteger> wrong = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(Duration.ofMinutes(15))
            .build();

    @GetMapping("/{set}")
    public ResponseEntity<String> read(
            @PathVariable String set,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            HttpServletRequest request) {
        if (!properties.pageEnabled()) {
            return answer(HttpStatus.NOT_FOUND, "{}");
        }
        AtomicInteger here = wrong.get("ip:" + clientIp(request), k -> new AtomicInteger());
        AtomicInteger everywhere = wrong.get("all", k -> new AtomicInteger());
        if (here.get() >= WRONG_PER_ADDRESS || everywhere.get() >= WRONG_IN_TOTAL) {
            return answer(HttpStatus.TOO_MANY_REQUESTS, "{}");
        }
        if (!isPassword(authorization)) {
            here.incrementAndGet();
            everywhere.incrementAndGet();
            return answer(HttpStatus.UNAUTHORIZED, "{}");
        }
        if (!StatsService.knows(set)) {
            return answer(HttpStatus.NOT_FOUND, "{}");
        }
        return stats.read(set)
                .map(json -> answer(HttpStatus.OK, json))
                .orElseGet(() -> answer(HttpStatus.SERVICE_UNAVAILABLE, "{}"));
    }

    private static ResponseEntity<String> answer(HttpStatus status, String json) {
        return ResponseEntity.status(status)
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .body(json);
    }

    private boolean isPassword(String authorization) {
        if (authorization == null || !authorization.startsWith(SCHEME)) {
            return false;
        }
        try {
            byte[] given = Base64.getDecoder().decode(authorization.substring(SCHEME.length()).trim());
            byte[] expected = properties.password().getBytes(StandardCharsets.UTF_8);
            return MessageDigest.isEqual(sha256(given), sha256(expected));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static byte[] sha256(byte[] value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The proxy adds the real address last; anything before it can be made up by the caller. */
    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String[] hops = forwarded.split(",");
            return hops[hops.length - 1].trim();
        }
        return request.getRemoteAddr();
    }
}
