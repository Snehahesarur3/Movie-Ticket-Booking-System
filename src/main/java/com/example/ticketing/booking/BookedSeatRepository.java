package com.example.ticketing.booking;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface BookedSeatRepository extends JpaRepository<BookedSeat, Long> {

    /** Every seat taken for this show, whether paid or still waiting for payment. */
    @Query("select b.seatId from BookedSeat b where b.showId = :showId")
    List<Long> findSeatIdsByShowId(@Param("showId") Long showId);

    /** Seat id plus whether its booking is confirmed or still being paid for. */
    @Query("""
            select b.seatId as seatId, bk.status as status
            from BookedSeat b, Booking bk
            where b.bookingId = bk.id and b.showId = :showId""")
    List<SeatOccupancy> findOccupancy(@Param("showId") Long showId);

    List<BookedSeat> findByBookingId(Long bookingId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from BookedSeat b where b.bookingId = :bookingId")
    int deleteByBookingId(@Param("bookingId") Long bookingId);

    interface SeatOccupancy {
        Long getSeatId();

        Booking.Status getStatus();
    }
}
