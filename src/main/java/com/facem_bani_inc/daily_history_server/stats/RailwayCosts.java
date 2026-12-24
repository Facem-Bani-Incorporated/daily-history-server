package com.facem_bani_inc.daily_history_server.stats;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the app's servers cost each month, from Railway's own meter. Railway counts what was used;
 * the money is that times its public prices, the way its dashboard works the bill out.
 */
@Slf4j
@Component
class RailwayCosts {

    private static final ZoneId ZONE = ZoneId.of("Europe/Bucharest");
    private static final YearMonth LAUNCH = YearMonth.of(2026, 6);

    /** Dollars per GB or vCPU held for one minute, and per GB sent out: docs.railway.com/pricing/plans */
    private static final double MINUTES_IN_MONTH = 43_200;
    private static final Map<String, Double> PRICES = Map.of(
            "MEMORY_USAGE_GB", 10 / MINUTES_IN_MONTH,
            "CPU_USAGE", 20 / MINUTES_IN_MONTH,
            "NETWORK_TX_GB", 0.05,
            "DISK_USAGE_GB", 0.15 / MINUTES_IN_MONTH,
            "BACKUP_USAGE_GB", 0.15 / MINUTES_IN_MONTH);

    private final StatsProperties properties;
    private final ObjectMapper mapper;
    private final RestClient client;
    private volatile LocalDate kept;

    RailwayCosts(StatsProperties properties, ObjectMapper mapper, RestClient.Builder builder) {
        this.properties = properties;
        this.mapper = mapper;
        JdkClientHttpRequestFactory http = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        http.setReadTimeout(Duration.ofSeconds(15));
        this.client = builder.requestFactory(http).build();
    }

    /** Dollars by month since the app came out, this month up to now; empty when Railway does not say. */
    Map<String, Double> months(Instant now) {
        if (!properties.railwayEnabled()) {
            return Map.of();
        }
        try {
            String body = client.post()
                    .uri(properties.railwayUrl())
                    .header("Authorization", "Bearer " + properties.railwayToken())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(mapper.writeValueAsString(Map.of(
                            "query", query(now), "variables", Map.of("project", properties.railwayProject()))))
                    .retrieve()
                    .body(String.class);
            JsonNode answer = mapper.readTree(body);
            if (!answer.path("data").isObject() || answer.path("errors").size() > 0) {
                throw new IOException(answer.path("errors").path(0).path("message").asText("Unexpected answer"));
            }
            Map<String, Double> months = new LinkedHashMap<>();
            answer.path("data").fields().forEachRemaining(month -> {
                double usd = 0;
                for (JsonNode used : month.getValue()) {
                    usd += used.path("value").asDouble() * PRICES.getOrDefault(used.path("measurement").asText(), 0.0);
                }
                if (usd > 0) {
                    months.put(month.getKey().substring(1).replace('_', '-'), Math.round(usd * 100) / 100.0);
                }
            });
            keep(months, now);
            return months;
        } catch (Exception e) {
            log.warn("Railway did not say what the servers cost: {}",
                    e instanceof IOException ? e.getMessage() : e.getClass().getSimpleName());
            return Map.of();
        }
    }

    /**
     * Railway forgets what was used after about three months. Once a day what it said is kept in
     * PostHog as {@code server_cost}, so the statistics page can still show the older months.
     */
    private void keep(Map<String, Double> months, Instant now) {
        LocalDate day = LocalDate.ofInstant(now, ZONE);
        if (day.equals(kept) || months.isEmpty() || !properties.captureEnabled()) {
            return;
        }
        kept = day;
        List<Map<String, Object>> batch = months.entrySet().stream().map(month -> Map.<String, Object>of(
                "event", "server_cost",
                "distinct_id", "server",
                "properties", Map.of("month", month.getKey(), "usd", month.getValue(),
                        "$process_person_profile", false, "$geoip_disable", true))).toList();
        try {
            client.post()
                    .uri(properties.captureUrl() + "/batch/")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(mapper.writeValueAsString(Map.of("api_key", properties.projectToken(), "batch", batch)))
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            log.warn("The server's monthly costs were not kept: {}", e.getClass().getSimpleName());
        }
    }

    /** One question with a part for every month, named like {@code m2026_12}. */
    private static String query(Instant now) {
        StringBuilder query = new StringBuilder("query($project: String!) {");
        for (YearMonth month = LAUNCH; !month.isAfter(YearMonth.from(now.atZone(ZONE))); month = month.plusMonths(1)) {
            Instant end = month.plusMonths(1).atDay(1).atStartOfDay(ZONE).toInstant();
            query.append(" m").append(month.toString().replace('-', '_'))
                    .append(": usage(projectId: $project, measurements: [")
                    .append(String.join(", ", PRICES.keySet()))
                    .append("], startDate: \"").append(month.atDay(1).atStartOfDay(ZONE).toInstant())
                    .append("\", endDate: \"").append(end.isAfter(now) ? now : end)
                    .append("\") { measurement value }");
        }
        return query.append(" }").toString();
    }
}
