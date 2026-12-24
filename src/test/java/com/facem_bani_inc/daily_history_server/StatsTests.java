package com.facem_bani_inc.daily_history_server;

import com.facem_bani_inc.daily_history_server.model.dto.DailyContentDTO;
import com.facem_bani_inc.daily_history_server.model.dto.EventDTO;
import com.facem_bani_inc.daily_history_server.model.dto.TranslationDTO;
import com.facem_bani_inc.daily_history_server.model.enums.ECategory;
import com.facem_bani_inc.daily_history_server.service.DailyContentService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The owners' statistics page and the orders it shows, against a stand-in for PostHog. */
@SpringBootTest
@AutoConfigureMockMvc
class StatsTests {

    private static final String PASSWORD = "parolă de test 1";
    private static final Map<String, String> ANSWERS = new ConcurrentHashMap<>();
    private static final Queue<String> KEYS = new ConcurrentLinkedQueue<>();
    private static final Queue<String> CAPTURED = new ConcurrentLinkedQueue<>();
    private static final Queue<String> RAILWAY = new ConcurrentLinkedQueue<>();
    private static final Queue<String> KEPT = new ConcurrentLinkedQueue<>();
    private static final HttpServer POSTHOG = start();

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired DailyContentService content;

    private static HttpServer start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/project/endpoints/", exchange -> {
                KEYS.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
                String name = exchange.getRequestURI().getPath().split("/")[3];
                String body = ANSWERS.get(name);
                reply(exchange, body == null ? 500 : 200, body == null ? "{}" : body);
            });
            server.createContext("/i/v0/e/", exchange -> {
                CAPTURED.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                reply(exchange, 200, "{\"status\":1}");
            });
            server.createContext("/batch/", exchange -> {
                KEPT.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                reply(exchange, 200, "{\"status\":1}");
            });
            server.createContext("/railway", exchange -> {
                RAILWAY.add(exchange.getRequestHeaders().getFirst("Authorization") + " "
                        + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                reply(exchange, 200, ANSWERS.getOrDefault("railway", "{}"));
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        exchange.getRequestBody().readAllBytes();
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        String base = "http://127.0.0.1:" + POSTHOG.getAddress().getPort();
        registry.add("stats.password", () -> PASSWORD);
        registry.add("stats.posthog-key", () -> "phx_test");
        registry.add("stats.posthog-url", () -> base + "/project");
        registry.add("stats.capture-url", () -> base);
        registry.add("stats.project-token", () -> "phc_test");
        registry.add("stats.railway-token", () -> "rw_test");
        registry.add("stats.railway-project", () -> "project-1");
        registry.add("stats.railway-url", () -> base + "/railway");
    }

    @AfterAll
    static void stop() {
        POSTHOG.stop(0);
    }

    @BeforeEach
    void clean() {
        CAPTURED.clear();
        KEYS.clear();
        RAILWAY.clear();
    }

    private static MockHttpServletRequestBuilder ask(String set, String password, String address) {
        String code = Base64.getEncoder().encodeToString(password.getBytes(StandardCharsets.UTF_8));
        return get("/api/v1/stats/" + set).header("Authorization", "Stats " + code).header("X-Forwarded-For", address);
    }

    @Test
    void theRightPasswordOpensTheNumbersAndTheSqlStaysOut() throws Exception {
        ANSWERS.put("stats_now", "{\"columns\":[\"new_today\"],\"results\":[[7]],\"clickhouse\":\"SELECT secret\"}");
        String body = mvc.perform(ask("now", PASSWORD, "10.0.0.1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns[0]").value("new_today"))
                .andExpect(jsonPath("$.results[0][0]").value(7))
                .andExpect(jsonPath("$.at").exists())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("SELECT");
        assertThat(KEYS).containsExactly("Bearer phx_test");

        // A second visit within the minute costs no query.
        mvc.perform(ask("now", PASSWORD, "10.0.0.1")).andExpect(status().isOk());
        assertThat(KEYS).hasSize(1);
    }

    @Test
    void nothingOpensWithoutThePassword() throws Exception {
        mvc.perform(get("/api/v1/stats/now").header("X-Forwarded-For", "10.0.0.2")).andExpect(status().isUnauthorized());
        mvc.perform(ask("now", "altceva", "10.0.0.2")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/stats/now").header("Authorization", "Stats %%%").header("X-Forwarded-For", "10.0.0.2"))
                .andExpect(status().isUnauthorized());
        assertThat(KEYS).isEmpty();
    }

    @Test
    void guessingIsStoppedAfterEightWrongPasswords() throws Exception {
        for (int i = 0; i < 8; i++) {
            mvc.perform(ask("now", "greșit " + i, "10.0.0.3")).andExpect(status().isUnauthorized());
        }
        mvc.perform(ask("now", PASSWORD, "10.0.0.3")).andExpect(status().isTooManyRequests());
    }

    @Test
    void thePageOnTheSiteMayAskFromABrowser() throws Exception {
        mvc.perform(options("/api/v1/stats/now").header("Origin", "https://daily-history-app.com")
                        .header("Access-Control-Request-Method", "GET").header("Access-Control-Request-Headers", "authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://daily-history-app.com"));
        // The refusal has to be readable too, or the page could not say that the password is wrong.
        mvc.perform(ask("now", "altceva", "10.0.0.8").header("Origin", "https://daily-history-app.com"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://daily-history-app.com"));
    }

    @Test
    void onlyKnownSetsAreAskedFromPostHog() throws Exception {
        mvc.perform(ask("persons", PASSWORD, "10.0.0.4")).andExpect(status().isNotFound());
        assertThat(KEYS).isEmpty();
    }

    @Test
    void anOutageWithNoEarlierAnswerAsksThePageToTryAgain() throws Exception {
        mvc.perform(ask("hours", PASSWORD, "10.0.0.5")).andExpect(status().isServiceUnavailable());
    }

    @Test
    void storiesComeWithTheirRomanianTitleAndPicture() throws Exception {
        LocalDate day = LocalDate.of(2032, 12, 24);
        TranslationDTO title = new TranslationDTO("Silent Night", "Noaptea Sfântă", "Noche de Paz", "Stille Nacht", "Douce Nuit");
        content.upsertDailyContent(new DailyContentDTO(day, List.of(new EventDTO(null, ECategory.POLITICS_STATE, title, title,
                null, null, LocalDate.of(1818, 12, 24), 71.0, "https://en.wikipedia.org/wiki/Silent_Night", 1, false, "x",
                List.of("a.jpg", "b.jpg"), null, null, null, null))));
        long id = content.getDailyContentByDate(day).events().get(0).id();
        ANSWERS.put("stats_stories", "{\"columns\":[\"id\",\"readers\"],\"results\":[[\"" + id + "\",9],[\"x\",1]]}");

        mvc.perform(ask("stories", PASSWORD, "10.0.0.6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns[2]").value("title"))
                .andExpect(jsonPath("$.results[0][2]").value("Noaptea Sfântă"))
                .andExpect(jsonPath("$.results[0][3]").value(org.hamcrest.Matchers.endsWith(".jpg")))
                .andExpect(jsonPath("$.results[1][2]").value(""));

        ANSWERS.put("stats_people", "{\"columns\":[\"pl\",\"steps\"],\"results\":[[\"ios\",[[1,\"story_opened\",\"" + id
                + "\"],[2,\"tab_viewed\",\"" + id + "\"],[3,\"story_opened\",\"\"]]],[\"site\",[]]]}");
        mvc.perform(ask("people", PASSWORD, "10.0.0.6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0][1][0][2]").value("Noaptea Sfântă"))
                .andExpect(jsonPath("$.results[0][1][1][2]").value(String.valueOf(id)))
                .andExpect(jsonPath("$.results[0][1][2][2]").value(""));
    }

    @Test
    void topicsKnowTheirCategoryAndPlaceInTheDay() throws Exception {
        LocalDate day = LocalDate.of(2033, 1, 5);
        // The PRO story has the most impact, but people without PRO never meet it: it takes nobody's place.
        content.upsertDailyContent(new DailyContentDTO(day, List.of(story("Al doilea", ECategory.SPORT, 40.0, false),
                story("Pentru PRO", ECategory.EXPLORATION, 99.0, true), story("Primul", ECategory.WAR_CONFLICT, 90.0, false))));
        List<EventDTO> stories = content.getDailyContentByDate(day).events();
        String second = String.valueOf(stories.stream().filter(e -> e.titleTranslations().ro().equals("Al doilea")).findFirst().orElseThrow().id());
        String first = String.valueOf(stories.stream().filter(e -> e.titleTranslations().ro().equals("Primul")).findFirst().orElseThrow().id());
        String pro = String.valueOf(stories.stream().filter(EventDTO::isPro).findFirst().orElseThrow().id());
        ANSWERS.put("stats_topics", "{\"columns\":[\"id\",\"readers\"],\"results\":[[\"" + first + "\",9],[\"" + second + "\",2],[\"2020-01-01_x\",1],[\"" + pro + "\",3]]}");
        mvc.perform(ask("topics", PASSWORD, "10.0.0.9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns[2]").value("category"))
                .andExpect(jsonPath("$.results[0][2]").value("war_conflict"))
                .andExpect(jsonPath("$.results[0][3]").value(0))
                .andExpect(jsonPath("$.results[1][2]").value("sport"))
                .andExpect(jsonPath("$.results[1][3]").value(1))
                .andExpect(jsonPath("$.results[2][3]").value(-1))
                .andExpect(jsonPath("$.results[3][2]").value("exploration"))
                .andExpect(jsonPath("$.results[3][3]").value(-1));
    }

    private static EventDTO story(String title, ECategory category, double impact, boolean pro) {
        TranslationDTO t = new TranslationDTO(title, title, title, title, title);
        return new EventDTO(null, category, t, t, null, null, LocalDate.of(1900, 1, 5), impact, "https://example.com", 1,
                pro, "x", List.of(), null, null, null, null);
    }

    @Test
    void costsAddWhatRailwayChargesEachMonth() throws Exception {
        ANSWERS.put("stats_costs", "{\"columns\":[\"month\",\"kind\",\"usd\",\"how\"],\"results\":[[\"2026-11\",\"groq\",6.03,\"console\"]]}");
        ANSWERS.put("railway", """
                {"data":{"m2026_10":[],"m2026_11":[{"measurement":"MEMORY_USAGE_GB","value":21600},
                 {"measurement":"CPU_USAGE","value":2160},{"measurement":"NETWORK_TX_GB","value":10}]}}""");
        mvc.perform(ask("costs", PASSWORD, "10.0.0.10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results.length()").value(2))
                .andExpect(jsonPath("$.results[1][0]").value("2026-11"))
                .andExpect(jsonPath("$.results[1][1]").value("railway"))
                .andExpect(jsonPath("$.results[1][2]").value(6.5))
                .andExpect(jsonPath("$.results[1][3]").value("live"));
        assertThat(RAILWAY.peek()).startsWith("Bearer rw_test").contains("project-1").contains("m2026_06: usage(");

        // Railway forgets old months, so what it said is kept once a day.
        assertThat(KEPT).hasSize(1);
        JsonNode kept = mapper.readTree(KEPT.peek()).path("batch");
        assertThat(kept).hasSize(1);
        assertThat(kept.path(0).path("event").asText()).isEqualTo("server_cost");
        assertThat(kept.path(0).path("properties").path("month").asText()).isEqualTo("2026-11");
        assertThat(kept.path(0).path("properties").path("usd").asDouble()).isEqualTo(6.5);
    }

    @Test
    void aRealOrderIsCopiedTheMomentItHappens() throws Exception {
        webhook("""
                {"event":{"type":"NON_RENEWING_PURCHASE","id":"11111111-2222-3333-4444-555555555555","app_user_id":"1000001",
                 "environment":"PRODUCTION","store":"APP_STORE","product_id":"daily_history_lifetime","country_code":"FR",
                 "price":12.5,"tax_percentage":0.2,"commission_percentage":0.12,"event_timestamp_ms":1893456000000}}""");
        assertThat(CAPTURED).hasSize(1);
        JsonNode sent = mapper.readTree(CAPTURED.peek());
        assertThat(sent.path("event").asText()).isEqualTo("store_order");
        assertThat(sent.path("distinct_id").asText()).isEqualTo("1000001");
        assertThat(sent.path("uuid").asText()).isEqualTo("11111111-2222-3333-4444-555555555555");
        assertThat(sent.path("timestamp").asText()).isEqualTo("2030-01-01T00:00:00Z");
        JsonNode details = sent.path("properties");
        assertThat(details.path("kind").asText()).isEqualTo("new");
        assertThat(details.path("store").asText()).isEqualTo("ios");
        assertThat(details.path("product").asText()).isEqualTo("Lifetime");
        assertThat(details.path("country").asText()).isEqualTo("FR");
        assertThat(details.path("usd").asDouble()).isEqualTo(12.5);
        assertThat(details.path("tax").asDouble()).isCloseTo(2.5, within(0.001));
        assertThat(details.path("fee").asDouble()).isCloseTo(1.5, within(0.001));
    }

    @Test
    void aRefundCountsAgainstTheTotalAndTestOrdersAreIgnored() throws Exception {
        webhook("""
                {"event":{"type":"CANCELLATION","cancel_reason":"CUSTOMER_SUPPORT","app_user_id":"1000001","environment":"PRODUCTION",
                 "store":"PLAY_STORE","product_id":"monthly","price":3.49}}""");
        webhook("""
                {"event":{"type":"INITIAL_PURCHASE","app_user_id":"1000001","environment":"SANDBOX","store":"PLAY_STORE",
                 "product_id":"monthly","price":3.49}}""");
        assertThat(CAPTURED).hasSize(1);
        JsonNode details = mapper.readTree(CAPTURED.peek()).path("properties");
        assertThat(details.path("kind").asText()).isEqualTo("refund");
        assertThat(details.path("usd").asDouble()).isEqualTo(-3.49);
        assertThat(details.path("fee").asDouble()).isCloseTo(-0.5235, within(0.0001));
    }

    private void webhook(String body) throws Exception {
        mvc.perform(post("/api/v1/webhooks/revenuecat").header("Authorization", "test-webhook-header")
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
    }
}
