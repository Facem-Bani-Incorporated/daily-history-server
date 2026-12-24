package com.facem_bani_inc.daily_history_server;

import com.facem_bani_inc.daily_history_server.entity.Role;
import com.facem_bani_inc.daily_history_server.entity.User;
import com.facem_bani_inc.daily_history_server.model.enums.EAuthProvider;
import com.facem_bani_inc.daily_history_server.model.enums.ERole;
import com.facem_bani_inc.daily_history_server.repository.RoleRepository;
import com.facem_bani_inc.daily_history_server.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** What someone paid for lasts until it expires, unless the money went back. */
@SpringBootTest
@AutoConfigureMockMvc
class PaidTimeTests {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    private Long id;

    @BeforeEach
    void subscriber() {
        User user = users.findByUsername("subscriber").orElseGet(() -> {
            Role role = roles.findByName(ERole.USER).orElseGet(() -> {
                Role r = new Role();
                r.setName(ERole.USER);
                return roles.save(r);
            });
            User u = new User("subscriber", "subscriber@example.com", "x");
            u.setAuthProvider(EAuthProvider.LOCAL);
            u.setRoles(Set.of(role));
            return users.save(u);
        });
        id = user.getId();
    }

    private static final Long NEXT_MONTH = System.currentTimeMillis() + 30L * 24 * 3600 * 1000;

    /** Sends one event and tells whether the person has PRO on the server afterwards. */
    private boolean proAfter(String type, String reason, Long expires) throws Exception {
        String cancel = reason == null ? "" : ",\"cancel_reason\":\"" + reason + "\"";
        mvc.perform(post("/api/v1/webhooks/revenuecat").header("Authorization", "test-webhook-header")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"event\":{\"type\":\"" + type + "\",\"environment\":\"SANDBOX\",\"app_user_id\":\"" + id
                        + "\",\"expiration_at_ms\":" + expires + cancel + "}}"))
                .andExpect(status().isOk());
        return users.findById(id).orElseThrow().isPro();
    }

    @Test
    void turningOffRenewalKeepsTheMonthThatWasPaid() throws Exception {
        assertThat(proAfter("INITIAL_PURCHASE", null, NEXT_MONTH)).isTrue();
        assertThat(proAfter("CANCELLATION", "UNSUBSCRIBE", NEXT_MONTH)).isTrue();
        assertThat(proAfter("EXPIRATION", null, NEXT_MONTH)).isFalse();
    }

    @Test
    void aCancellationAfterTheEndDoesNotBringProBack() throws Exception {
        assertThat(proAfter("INITIAL_PURCHASE", null, NEXT_MONTH)).isTrue();
        assertThat(proAfter("EXPIRATION", "BILLING_ERROR", NEXT_MONTH)).isFalse();
        assertThat(proAfter("CANCELLATION", "UNSUBSCRIBE", NEXT_MONTH)).isFalse();
    }

    @Test
    void aRefundEndsItAtOnce() throws Exception {
        assertThat(proAfter("INITIAL_PURCHASE", null, NEXT_MONTH)).isTrue();
        assertThat(proAfter("CANCELLATION", "CUSTOMER_SUPPORT", NEXT_MONTH)).isFalse();
    }

    @Test
    void aCancelledLifetimePurchaseEndsWhateverTheReason() throws Exception {
        assertThat(proAfter("NON_RENEWING_PURCHASE", null, null)).isTrue();
        assertThat(proAfter("CANCELLATION", "DEVELOPER_INITIATED", null)).isFalse();
    }
}
