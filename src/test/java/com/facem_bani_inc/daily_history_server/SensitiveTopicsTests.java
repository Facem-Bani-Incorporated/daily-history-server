package com.facem_bani_inc.daily_history_server;

import com.facem_bani_inc.daily_history_server.model.dto.DailyContentDTO;
import com.facem_bani_inc.daily_history_server.model.dto.EventDTO;
import com.facem_bani_inc.daily_history_server.model.dto.TranslationDTO;
import com.facem_bani_inc.daily_history_server.model.enums.ECategory;
import com.facem_bani_inc.daily_history_server.service.DailyContentService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class SensitiveTopicsTests {

    @Autowired DailyContentService content;

    private static EventDTO event(String title, String url, double score) {
        TranslationDTO t = new TranslationDTO(title, title, title, title, title);
        return new EventDTO(null, ECategory.POLITICS_STATE, t, t, null, null, LocalDate.of(1865, 12, 24), score,
                url, 1, false, "x", List.of("a.jpg"), null, null, null, "{\"en\":{}}");
    }

    @Test
    void aHateGroupNeverOpensTheDayAndIsNeverAGame() {
        LocalDate day = LocalDate.of(2031, 12, 24);
        content.upsertDailyContent(new DailyContentDTO(day, List.of(
                event("Confederate Veterans Launch the Ku Klux Klan", "https://en.wikipedia.org/wiki/Ku Klux Klan", 83.1),
                event("Silent Night Debuts in Oberndorf", "https://en.wikipedia.org/wiki/Silent_Night", 71),
                event("Captain Cook Names Christmas Island", "https://en.wikipedia.org/wiki/Kiritimati", 60))));

        for (List<EventDTO> served : List.of(content.getGuestTopEvents(day),
                content.getDailyContentByDate(day).events(), content.getFullDailyContentByDate(day).events())) {
            assertThat(served).hasSize(3);
            assertThat(served.get(0).titleTranslations().en()).startsWith("Silent Night");
            assertThat(served.get(0).impactScore()).isEqualTo(71);
            assertThat(served.get(0).parallelUniverse()).isNotNull();
            assertThat(served.get(2).titleTranslations().en()).contains("Ku Klux Klan");
            assertThat(served.get(2).impactScore()).isZero();
            assertThat(served.get(2).parallelUniverse()).isNull();
        }
    }

    @Test
    void anAtrocityCanOpenTheDayButIsNeverAGame() {
        LocalDate day = LocalDate.of(2031, 1, 27);
        content.upsertDailyContent(new DailyContentDTO(day, List.of(
                event("Red Army Liberates Auschwitz", "https://en.wikipedia.org/wiki/Auschwitz", 95),
                event("Clan Campbell Meets at Inveraray", "https://en.wikipedia.org/wiki/Clan_Campbell", 40))));

        List<EventDTO> served = content.getGuestTopEvents(day);
        assertThat(served.get(0).titleTranslations().en()).contains("Auschwitz");
        assertThat(served.get(0).impactScore()).isEqualTo(95);
        assertThat(served.get(0).parallelUniverse()).isNull();
        assertThat(served.get(1).parallelUniverse()).isNotNull();
    }
}
