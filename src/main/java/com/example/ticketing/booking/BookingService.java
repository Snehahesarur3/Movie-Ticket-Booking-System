package com.example.ticketing.booking;

import com.example.ticketing.booking.BookingDtos.BookingResponse;
import com.example.ticketing.booking.BookingDtos.CreateBookingRequest;
import com.example.ticketing.catalog.Seat;
import com.example.ticketing.catalog.SeatRepository;
import com.example.ticketing.catalog.Show;
import com.example.ticketing.catalog.ShowRepository;
import com.example.ticketing.common.ConflictException;
import com.example.ticketing.common.NotFoundException;
import com.example.ticketing.hold.SeatHoldService;
import com.example.ticketing.realtime.SeatEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Turns held seats into a booking. Two layers of protection against double-selling:
 *   1. Redis: you can only book seats that YOU currently hold.
 *   2. PostgreSQL: unique (show_id, seat_id) on booked_seats, so even if a hold expired at the
 *      worst possible moment, the second insert for a seat fails and that booking is rejected.
 */
@Service
public class BookingService {

    private static final String REF_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";   // no 0/O/1/I confusion
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ShowRepository shows;
    private final SeatRepository seats;
    private final BookingRepository bookings;
    private final BookedSeatRepository bookedSeats;
    private final SeatHoldService holds;
    private final SeatEventPublisher events;
    private final TransactionTemplate tx;

    public BookingService(ShowRepository shows, SeatRepository seats, BookingRepository bookings,
                          BookedSeatRepository bookedSeats, SeatHoldService holds,
                          SeatEventPublisher events, TransactionTemplate tx) {
        this.shows = shows;
        this.seats = seats;
        this.bookings = bookings;
        this.bookedSeats = bookedSeats;
        this.holds = holds;
        this.events = events;
        this.tx = tx;
    }

    public BookingResponse book(CreateBookingRequest req) {
        Show show = shows.findWithDetails(req.showId())
                .orElseThrow(() -> new NotFoundException("Show not found: " + req.showId()));
        if (!show.getStartsAt().isAfter(Instant.now())) {
            throw new ConflictException("This show has already started");
        }

        List<Long> seatIds = List.copyOf(new LinkedHashSet<>(req.seatIds()));
        List<Seat> chosen = seats.findAllById(seatIds);
        if (chosen.size() != seatIds.size()
                || chosen.stream().anyMatch(s -> !s.getScreenId().equals(show.getScreen().getId()))) {
            throw new IllegalArgumentException("Some seats don't belong to this show");
        }

        // Layer 1: every seat must still be held by this buyer
        Map<Long, String> holders = holds.holders(show.getId(), seatIds);
        boolean allMine = seatIds.stream().allMatch(id -> req.holderId().equals(holders.get(id)));
        if (!allMine) {
            throw new ConflictException("Your seat hold has expired. Please select your seats again.");
        }

        BigDecimal total = chosen.stream().map(show::priceFor).reduce(BigDecimal.ZERO, BigDecimal::add);
        Booking saved;
        try {
            // Layer 2: the unique constraint on booked_seats is the final word
            saved = tx.execute(status -> {
                Booking booking = bookings.save(new Booking(newReference(), show.getId(), req.customerName().trim(),
                        req.customerEmail().trim().toLowerCase(Locale.ROOT), seatIds.size(), total));
                seatIds.forEach(id -> bookedSeats.save(new BookedSeat(booking.getId(), show.getId(), id)));
                bookedSeats.flush();
                return booking;
            });
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("One of these seats was just sold. Please choose different seats.");
        }

        holds.release(show.getId(), req.holderId(), seatIds);
        holds.endSession(show.getId(), req.holderId());
        events.publish(show.getId(), SeatEventPublisher.Type.BOOKED, seatIds, null);
        return toResponse(saved, show, chosen);
    }

    @Transactional(readOnly = true)
    public BookingResponse get(String reference) {
        Booking booking = bookings.findByReference(reference.toUpperCase(Locale.ROOT))
                .orElseThrow(() -> new NotFoundException("Booking not found: " + reference));
        Show show = shows.findWithDetails(booking.getShowId()).orElseThrow();
        List<Long> seatIds = bookedSeats.findByBookingId(booking.getId()).stream().map(BookedSeat::getSeatId).toList();
        return toResponse(booking, show, seats.findAllById(seatIds));
    }

    private static BookingResponse toResponse(Booking b, Show show, List<Seat> seatList) {
        Map<Long, Seat> byId = seatList.stream().collect(Collectors.toMap(Seat::getId, Function.identity()));
        List<String> labels = byId.values().stream()
                .sorted(Comparator.comparing(Seat::getRowLabel).thenComparingInt(Seat::getSeatNumber))
                .map(Seat::label).toList();
        return new BookingResponse(b.getReference(), b.getStatus(), show.getId(), show.getMovie().getTitle(),
                show.getScreen().getTheatreName(), show.getScreen().getScreenName(), show.getStartsAt(),
                labels, b.getTotalAmount(), b.getCustomerName(), b.getCustomerEmail(), b.getCreatedAt());
    }

    private static String newReference() {
        StringBuilder sb = new StringBuilder("MT");
        for (int i = 0; i < 8; i++) {
            sb.append(REF_CHARS.charAt(RANDOM.nextInt(REF_CHARS.length())));
        }
        return sb.toString();
    }
}
