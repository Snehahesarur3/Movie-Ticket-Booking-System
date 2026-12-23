package com.example.ticketing.booking;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface BookedSeatRepository extends JpaRepository<BookedSeat, Long> {

    @Query("select b.seatId from BookedSeat b where b.showId = :showId")
    List<Long> findSeatIdsByShowId(@Param("showId") Long showId);

    List<BookedSeat> findByBookingId(Long bookingId);
}
