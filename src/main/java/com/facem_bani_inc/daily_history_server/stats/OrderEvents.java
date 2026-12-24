package com.facem_bani_inc.daily_history_server.stats;

import com.facem_bani_inc.daily_history_server.model.dto.RevenueCatWebhookPayload.RevenueCatEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Copies every real order from RevenueCat's webhook into PostHog as {@code store_order}, the moment
 * it happens. RevenueCat stays the source of truth; this only feeds the statistics page, so a
 * failure here is logged and forgotten.
 */
@Slf4j
@Component
public class OrderEvents {

    /** What both stores take from a small developer; used only when RevenueCat does not say. */
    private static final double USUAL_COMMISSION = 0.15;

    private final StatsProperties properties;
    private final ObjectMapper mapper;
    private final RestClient client;

    public OrderEvents(StatsProperties properties, ObjectMapper mapper, RestClient.Builder builder) {
        this.properties = properties;
        this.mapper = mapper;
        JdkClientHttpRequestFactory http = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        http.setReadTimeout(Duration.ofSeconds(5));
        this.client = builder.requestFactory(http).build();
    }

    public void send(RevenueCatEvent event) {
        String kind = kind(event);
        if (kind == null || !properties.captureEnabled()) {
            return;
        }
        try {
            client.post()
                    .uri(properties.captureUrl() + "/i/v0/e/")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(mapper.writeValueAsString(body(event, kind)))
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            log.warn("Order event {} was not copied to the statistics: {}", event.type(), e.getClass().getSimpleName());
        }
    }

    /** What happened, in the statistics page's words, or null when it is not a real order. */
    static String kind(RevenueCatEvent event) {
        if (event.type() == null || event.appUserId() == null || "SANDBOX".equals(event.environment())) {
            return null;
        }
        return switch (event.type()) {
            case "INITIAL_PURCHASE", "NON_RENEWING_PURCHASE" -> "new";
            case "RENEWAL" -> "renewal";
            case "CANCELLATION" -> "CUSTOMER_SUPPORT".equals(event.cancelReason()) ? "refund" : "cancel";
            case "EXPIRATION" -> "expired";
            default -> null;
        };
    }

    private Map<String, Object> body(RevenueCatEvent event, String kind) {
        double price = event.price() == null ? 0 : Math.abs(event.price());
        double usd = switch (kind) {
            case "new", "renewal" -> price;
            case "refund" -> -price;
            default -> 0;
        };
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("kind", kind);
        details.put("store", store(event.store()));
        details.put("product", product(event.productId()));
        details.put("country", event.countryCode() == null ? "" : event.countryCode());
        details.put("usd", usd);
        // Both are shares of the price the customer paid, so what is left is usd - tax - fee.
        details.put("tax", usd * share(event.taxPercentage(), 0));
        details.put("fee", usd * share(event.commissionPercentage(), USUAL_COMMISSION));
        // Without this PostHog would file the buyer under the server's own country.
        details.put("$geoip_disable", true);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("api_key", properties.projectToken());
        body.put("event", "store_order");
        body.put("distinct_id", event.appUserId());
        if (event.eventTimestampMs() != null) {
            body.put("timestamp", Instant.ofEpochMilli(event.eventTimestampMs()).toString());
        }
        String id = uuid(event.id());
        if (id != null) {
            body.put("uuid", id); // RevenueCat repeats a webhook it is unsure about; PostHog keeps one.
        }
        body.put("properties", details);
        return body;
    }

    private static double share(Double given, double otherwise) {
        return given == null || given < 0 || given > 1 ? otherwise : given;
    }

    private static String store(String store) {
        if (store == null) return "";
        return switch (store) {
            case "PLAY_STORE" -> "android";
            case "APP_STORE", "MAC_APP_STORE" -> "ios";
            default -> store.toLowerCase();
        };
    }

    private static String product(String id) {
        String name = id == null ? "" : id.toLowerCase();
        if (name.contains("life")) return "Lifetime";
        if (name.contains("year") || name.contains("annual")) return "Yearly";
        if (name.contains("month")) return "Monthly";
        return id == null ? "" : id;
    }

    private static String uuid(String id) {
        try {
            return id == null ? null : UUID.fromString(id).toString();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
