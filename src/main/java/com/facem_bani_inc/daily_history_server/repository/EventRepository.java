package com.facem_bani_inc.daily_history_server.repository;

import com.facem_bani_inc.daily_history_server.entity.Event;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;

@Repository
public interface EventRepository extends JpaRepository<Event, Long> {

    @Query("""
           SELECT COUNT(e) > 0 FROM Event e
           WHERE e.id = :eventId AND e.pro = false AND e.dailyContent.dateProcessed <= :today
           """)
    boolean isGuestVisible(Long eventId, LocalDate today);
}
