package com.example.ticketing.catalog;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ShowRepository extends JpaRepository<Show, Long> {

    boolean existsByScreenIdAndStartsAt(Long screenId, Instant startsAt);

    @Query("""
            select s from Show s join fetch s.movie join fetch s.screen
            where s.startsAt between :from and :to
            order by s.startsAt""")
    List<Show> findUpcoming(@Param("from") Instant from, @Param("to") Instant to);

    @Query("select s from Show s join fetch s.movie join fetch s.screen where s.id = :id")
    Optional<Show> findWithDetails(@Param("id") Long id);
}
