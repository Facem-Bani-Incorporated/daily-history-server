package com.facem_bani_inc.daily_history_server;

import com.facem_bani_inc.daily_history_server.entity.Role;
import com.facem_bani_inc.daily_history_server.entity.User;
import com.facem_bani_inc.daily_history_server.model.dto.DailyContentDTO;
import com.facem_bani_inc.daily_history_server.model.dto.EventDTO;
import com.facem_bani_inc.daily_history_server.model.dto.TranslationDTO;
import com.facem_bani_inc.daily_history_server.model.dto.quiz.QuizOptionInputDTO;
import com.facem_bani_inc.daily_history_server.model.dto.quiz.QuizQuestionInputDTO;
import com.facem_bani_inc.daily_history_server.model.enums.EAuthProvider;
import com.facem_bani_inc.daily_history_server.model.enums.ECategory;
import com.facem_bani_inc.daily_history_server.model.enums.ERole;
import com.facem_bani_inc.daily_history_server.repository.RoleRepository;
import com.facem_bani_inc.daily_history_server.repository.UserQuizAttemptRepository;
import com.facem_bani_inc.daily_history_server.repository.UserRepository;
import com.facem_bani_inc.daily_history_server.service.DailyContentService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class SessionRenewalAndGuestQuizTests {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired UserQuizAttemptRepository attempts;
    @Autowired DailyContentService content;
    @Value("${server.jwtSecret}") String secret;

    @BeforeEach
    void user() {
        if (users.existsByUsername("reader")) return;
        Role role = roles.findByName(ERole.USER).orElseGet(() -> {
            Role r = new Role();
            r.setName(ERole.USER);
            return roles.save(r);
        });
        User u = new User("reader", "reader@example.com", "x");
        u.setAuthProvider(EAuthProvider.LOCAL);
        u.setRoles(Set.of(role));
        users.save(u);
    }

    private String token(Duration age, Duration lifetime) {
        long issued = System.currentTimeMillis() - age.toMillis();
        return Jwts.builder().setSubject("reader").setIssuedAt(new Date(issued))
                .setExpiration(new Date(issued + lifetime.toMillis()))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(secret)), SignatureAlgorithm.HS256).compact();
    }

    @Test
    void aTokenOlderThanADayIsRenewedAndTheNewOneWorks() throws Exception {
        String renewed = mvc.perform(get("/api/v1/users/me")
                        .header("Authorization", "Bearer " + token(Duration.ofDays(20), Duration.ofDays(30))))
                .andExpect(status().isOk()).andExpect(header().exists("X-Auth-Token"))
                .andReturn().getResponse().getHeader("X-Auth-Token");
        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + renewed))
                .andExpect(status().isOk()).andExpect(header().doesNotExist("X-Auth-Token"));
    }

    @Test
    void anExpiredTokenIsStillRefusedAndNeverRenewed() throws Exception {
        mvc.perform(get("/api/v1/users/me")
                        .header("Authorization", "Bearer " + token(Duration.ofDays(31), Duration.ofDays(30))))
                .andExpect(status().isUnauthorized()).andExpect(header().doesNotExist("X-Auth-Token"));
    }

    private long publish(LocalDate date, boolean pro) {
        TranslationDTO t = new TranslationDTO("t", "t", "t", "t", "t");
        content.upsertDailyContent(new DailyContentDTO(date, List.of(new EventDTO(null, ECategory.values()[0], t, t,
                null, null, date, 9.0, "https://example.com", 1, pro, null, List.of(), Map.of("en", List.of(question())),
                null, null, null))));
        return content.getDailyContentByDate(date).events().get(0).id();
    }

    private static QuizQuestionInputDTO question() {
        return new QuizQuestionInputDTO("q1", "Which?",
                List.of(new QuizOptionInputDTO("a", "A"), new QuizOptionInputDTO("b", "B")), "a", "Because.");
    }

    private static final String ANSWER = """
            {"language":"en","answers":[{"questionKey":"q1","selectedOptionId":"a"},{"questionKey":"q1","selectedOptionId":"a"}]}""";

    @Test
    void aGuestCanPlayAFreePublishedQuizWithoutAnythingBeingStored() throws Exception {
        long id = publish(LocalDate.now().minusDays(1), false);
        mvc.perform(get("/api/v1/quizzes/guest/event/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.questions[0].questionKey").value("q1"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("correctOptionId"))));
        mvc.perform(post("/api/v1/quizzes/guest/event/" + id + "/submit").contentType(MediaType.APPLICATION_JSON).content(ANSWER))
                .andExpect(status().isOk()).andExpect(jsonPath("$.correctAnswers").value(1))
                .andExpect(jsonPath("$.perfectScore").value(true));
        assertThat(attempts.count()).isZero();
    }

    @Test
    void proAndUnpublishedQuizzesStayHiddenFromGuests() throws Exception {
        mvc.perform(get("/api/v1/quizzes/guest/event/" + publish(LocalDate.now().minusDays(2), true))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/quizzes/guest/event/" + publish(LocalDate.now().plusDays(1), false))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/quizzes/event/1")).andExpect(status().isUnauthorized());
    }
}
