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
            Map.entry("now", Duration.ofSeconds(15)),
            Map.entry("people", Duration.ofSeconds(15)),
            Map.entry("orders", Duration.ofSeconds(15)),
            Map.entry("daily", Duration.ofMinutes(5)),
            Map.entry("new", Duration.ofMinutes(5)),
            Map.entry("site", Duration.ofMinutes(5)),
            Map.entry("sources", Duration.ofMinutes(30)),
            Map.entry("countries", Duration.ofMinutes(30)),
            Map.entry("stories", Duration.ofMinutes(30)),
            Map.entry("hours", Duration.ofMinutes(30)),
            Map.entry("mix", Duration.ofMinutes(30)),
            Map.entry("paywall", Duration.ofMinutes(30)),
            Map.entry("stores", Duration.ofMinutes(30)),
            Map.entry("insights", Duration.ofMinutes(30)),
            Map.entry("topics", Duration.ofMinutes(30)),
            Map.entry("costs", Duration.ofMinutes(10))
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
    private final RailwayCosts railway;
    private final ObjectMapper mapper;
    private final RestClient posthog;
    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final Semaphore slots = new Semaphore(QUERIES_AT_ONCE);

    public StatsService(StatsProperties properties, EventRepository events, RailwayCosts railway,
                        ObjectMapper mapper, RestClient.Builder builder) {
        this.properties = properties;
        this.events = events;
        this.railway = railway;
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
        switch (set) {
            case "stories" -> addCards(columns, rows);
            case "people" -> nameStories(columns, rows);
            case "topics" -> addTopics(columns, rows);
            case "costs" -> railway.months(now).forEach((month, usd) ->
                    rows.addArray().add(month).add("railway").add(usd).add("live"));
            default -> { }
        }
        ObjectNode out = mapper.createObjectNode();
        out.put("at", now.toString());
        out.set("columns", columns);
        out.set("results", rows);
        return mapper.writeValueAsString(out);
    }

    /** PostHog knows a story only by its id; its title and picture are in our own database. */
    private void addCards(ArrayNode columns, ArrayNode rows) {
        List<String> ids = new ArrayList<>();
        rows.forEach(row -> ids.add(row.path(0).asText()));
        Map<String, EventRepository.Card> cards = cards(ids);
        columns.add("title").add("image");
        for (JsonNode row : rows) {
            EventRepository.Card card = cards.get(row.path(0).asText());
            ((ArrayNode) row).add(card == null ? "" : card.getTitle())
                    .add(card == null || card.getImage() == null ? "" : card.getImage());
        }
    }

    private void addTopics(ArrayNode columns, ArrayNode rows) {
        List<String> ids = new ArrayList<>();
        rows.forEach(row -> ids.add(row.path(0).asText()));
        Map<String, EventRepository.Topic> topics = new HashMap<>();
        List<Long> known = numbers(ids);
        if (!known.isEmpty()) {
            events.findTopics(known).forEach(topic -> topics.put(String.valueOf(topic.getId()), topic));
        }
        columns.add("category").add("place").add("title");
        for (JsonNode row : rows) {
            EventRepository.Topic topic = topics.get(row.path(0).asText());
            ((ArrayNode) row).add(topic == null ? "" : topic.getCategory().name().toLowerCase())
                    .add(topic == null ? -1 : topic.getPlace())
                    .add(topic == null ? "" : topic.getTitle());
        }
    }

    /** Each step of a visit is {@code [time, event, detail]}; a story's detail becomes its title. */
    private void nameStories(ArrayNode columns, ArrayNode rows) {
        int at = -1;
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).asText().equals("steps")) {
                at = i;
            }
        }
        List<ArrayNode> steps = new ArrayList<>();
        for (JsonNode row : rows) {
            for (JsonNode step : row.path(at)) {
                if (step instanceof ArrayNode one && one.path(1).asText().startsWith("story_")) {
                    steps.add(one);
                }
            }
        }
        Map<String, EventRepository.Card> cards = cards(steps.stream().map(step -> step.path(2).asText()).toList());
        for (ArrayNode step : steps) {
            EventRepository.Card card = cards.get(step.path(2).asText());
            if (card != null) {
                step.set(2, mapper.getNodeFactory().textNode(card.getTitle()));
            }
        }
    }

    private Map<String, EventRepository.Card> cards(List<String> ids) {
        List<Long> known = numbers(ids);
        Map<String, EventRepository.Card> cards = new HashMap<>();
        if (!known.isEmpty()) {
            events.findCards(known).forEach(card -> cards.putIfAbsent(String.valueOf(card.getId()), card));
        }
        return cards;
    }

    private static List<Long> numbers(List<String> ids) {
        return ids.stream().filter(id -> id.matches("\\d{1,18}")).distinct().map(Long::parseLong).toList();
    }
}
