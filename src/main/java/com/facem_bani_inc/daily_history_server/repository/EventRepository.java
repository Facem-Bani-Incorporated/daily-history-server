package com.facem_bani_inc.daily_history_server.repository;

import com.facem_bani_inc.daily_history_server.entity.Event;
import com.facem_bani_inc.daily_history_server.model.enums.ECategory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

@Repository
public interface EventRepository extends JpaRepository<Event, Long> {

    @Query("""
           SELECT COUNT(e) > 0 FROM Event e
           WHERE e.id = :eventId AND e.pro = false AND e.dailyContent.dateProcessed <= :today
           """)
    boolean isGuestVisible(Long eventId, LocalDate today);

    /** One row per picture of a story, or a single row when it has none. */
    interface Card {
        Long getId();

        String getTitle();

        String getImage();
    }

    @Query("""
           SELECT e.id AS id, e.titleTranslations.ro AS title, picture AS image
           FROM Event e LEFT JOIN e.gallery picture WHERE e.id IN :ids
           """)
    List<Card> findCards(Collection<Long> ids);

    /** What a story is about and where it stood among its day's free ones: 0 for the one that opened it, -1 for PRO. */
    interface Topic {
        Long getId();

        ECategory getCategory();

        String getTitle();

        Long getPlace();
    }

    @Query("""
           SELECT e.id AS id, e.category AS category, e.titleTranslations.ro AS title,
                  CASE WHEN e.pro = true THEN -1L ELSE
                      (SELECT COUNT(o.id) FROM Event o
                       WHERE o.dailyContent = e.dailyContent AND o.pro = false AND o.impactScore > e.impactScore)
                  END AS place
           FROM Event e WHERE e.id IN :ids
           """)
    List<Topic> findTopics(Collection<Long> ids);
}
