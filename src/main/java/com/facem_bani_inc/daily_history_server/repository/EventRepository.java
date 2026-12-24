package com.facem_bani_inc.daily_history_server.repository;

import com.facem_bani_inc.daily_history_server.entity.Event;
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

    interface Title {
        Long getId();

        String getTitle();
    }

    @Query("SELECT e.id AS id, e.titleTranslations.ro AS title FROM Event e WHERE e.id IN :ids")
    List<Title> findTitles(Collection<Long> ids);
}
