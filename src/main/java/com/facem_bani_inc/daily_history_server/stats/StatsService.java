package com.facem_bani_inc.daily_history_server.stats;

import com.facem_bani_inc.daily_history_server.repository.EventRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/**
 * Reads the {@code stats_*} endpoints saved in PostHog for the owners' private page.
 *
 * <p>The queries live in PostHog, so the page can change without a deploy, and the key held here
 * can run those endpoints and nothing else. Each answer is kept in memory for a short while, so
 * several open pages cost one query, and the last good answer is served when PostHog is down.
 */
@Slf4j
@Service
public class StatsService {

    /** Every set the page may ask for, with how old its answer may be. */
    private static final Map<String, Duration> SETS = Map.ofEntries(
            Map.entry("now", Duration.ofSeconds(50)),
            Map.entry("feed", Duration.ofSeconds(50)),
            Map.entry("orders", Duration.ofSeconds(50)),
            Map.entry("daily", Duration.ofMinutes(5)),
            Map.entry("new", Duration.ofMinutes(5)),
            Map.entry("site", Duration.ofMinutes(5)),
            Map.entry("sources", Duration.ofMinutes(30)),
            Map.entry("countries", Duration.ofMinutes(30)),
            Map.entry("stories", Duration.ofMinutes(30)),
            Map.entry("hours", Duration.ofMinutes(30)),
            Map.entry("versions", Duration.ofMinutes(30)),
            Map.entry("paywall", Duration.ofMinutes(30)),
            Map.entry("stores", Duration.ofMinutes(30))
    );

    /**
     * The app's own requests share the same 25 server threads, so this page may hold at most two of
     * them while PostHog thinks. Everyone else gets the last answer, or is asked to come back.
     */
    private static final int QUERIES_AT_ONCE = 2;

    private record Answer(String json, Instant at) {
    }

    private final StatsProperties properties;
    private final EventRepository events;
    private final ObjectMapper mapper;
    private final RestClient posthog;
    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final Semaphore slots = new Semaphore(QUERIES_AT_ONCE);

    public StatsService(StatsProperties properties, EventRepository events, ObjectMapper mapper,
                        RestClient.Builder builder) {
        this.properties = properties;
        this.events = events;
        this.mapper = mapper;
        JdkClientHttpRequestFactory http = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        http.setReadTimeout(Duration.ofSeconds(20));
        this.posthog = builder.requestFactory(http).build();
    }

    static boolean knows(String set) {
        return SETS.containsKey(set);
    }

    /**
     * The answer as JSON, {@code {"at": ISO time, "columns": [...], "results": [[...], ...]}},
     * or empty when there is none yet and the caller should try again in a moment.
     */
    public Optional<String> read(String set) {
        Answer kept = answers.get(set);
        if (kept != null && kept.at().plus(SETS.get(set)).isAfter(Instant.now())) {
            return Optional.of(kept.json());
        }
        Optional<String> last = Optional.ofNullable(kept).map(Answer::json);
        if (!slots.tryAcquire()) {
            return last;
        }
        try {
            Instant now = Instant.now();
            String json = fetch(set, now);
            answers.put(set, new Answer(json, now));
            return Optional.of(json);
        } catch (Exception e) {
            // Only the type: the message of a client error can quote the request.
            log.warn("Statistics set {} could not be refreshed: {}", set, e.getClass().getSimpleName());
            return last;
        } finally {
            slots.release();
        }
    }

    private String fetch(String set, Instant now) throws IOException {
        String body = posthog.post()
                .uri(properties.posthogUrl() + "/endpoints/stats_" + set + "/run")
                .header("Authorization", "Bearer " + properties.posthogKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"refresh\":\"force\"}")
                .retrieve()
                .body(String.class);
        JsonNode answer = mapper.readTree(body);
        if (!answer.path("results").isArray() || !answer.path("columns").isArray()) {
            throw new IOException("Unexpected answer");
        }
        // PostHog also sends back the SQL and other details the page has no use for.
        ArrayNode columns = (ArrayNode) answer.get("columns");
        ArrayNode rows = (ArrayNode) answer.get("results");
        if (set.equals("stories")) {
            addTitles(columns, rows);
        }
        ObjectNode out = mapper.createObjectNode();
        out.put("at", now.toString());
        out.set("columns", columns);
        out.set("results", rows);
        return mapper.writeValueAsString(out);
    }

    /** PostHog knows a story only by its id; its title is in our own database. */
    private void addTitles(ArrayNode columns, ArrayNode rows) {
        List<Long> ids = new ArrayList<>();
        for (JsonNode row : rows) {
            String id = row.path(0).asText();
            if (id.matches("\\d{1,18}")) {
                ids.add(Long.parseLong(id));
            }
        }
        Map<String, String> titles = new HashMap<>();
        if (!ids.isEmpty()) {
            for (EventRepository.Title title : events.findTitles(ids)) {
                titles.put(String.valueOf(title.getId()), title.getTitle());
            }
        }
        columns.add("title");
        for (JsonNode row : rows) {
            ((ArrayNode) row).add(titles.getOrDefault(row.path(0).asText(), ""));
        }
    }
}
