package com.example.ticketing.booking;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One sold seat. The table's unique (show_id, seat_id) constraint makes double-selling impossible. */
@Entity
@Table(name = "booked_seats")
public class BookedSeat {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "booking_id", nullable = false)
    private Long bookingId;

    @Column(name = "show_id", nullable = false)
    private Long showId;

    @Column(name = "seat_id", nullable = false)
    private Long seatId;

    protected BookedSeat() {
        // for JPA
    }

    public BookedSeat(Long bookingId, Long showId, Long seatId) {
        this.bookingId = bookingId;
        this.showId = showId;
        this.seatId = seatId;
    }

    public Long getBookingId() { return bookingId; }
    public Long getShowId() { return showId; }
    public Long getSeatId() { return seatId; }
}
