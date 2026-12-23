package com.example.ticketing.common;

/** Someone else holds or has booked this seat. Carries the seat id so the UI can highlight it. */
public class SeatUnavailableException extends RuntimeException {

    private final Long seatId;

    public SeatUnavailableException(String message, Long seatId) {
        super(message);
        this.seatId = seatId;
    }

    public Long getSeatId() {
        return seatId;
    }
}
