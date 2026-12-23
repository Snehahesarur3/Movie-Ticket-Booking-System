package com.example.ticketing.booking;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class BookingDtos {

    private BookingDtos() {
    }

    public record CreateBookingRequest(
            @NotNull Long showId,
            @NotNull @Pattern(regexp = "[A-Za-z0-9-]{16,64}", message = "invalid holder id") String holderId,
            @NotEmpty @Size(max = 10) List<@NotNull Long> seatIds,
            @NotBlank @Size(max = 120) String customerName,
            @NotBlank @Email @Size(max = 254) String customerEmail) {
    }

    public record BookingResponse(String reference, Booking.Status status, Long showId, String movieTitle,
                                  String theatreName, String screenName, Instant startsAt, List<String> seats,
                                  BigDecimal totalAmount, String customerName, String customerEmail,
                                  Instant bookedAt) {
    }
}
