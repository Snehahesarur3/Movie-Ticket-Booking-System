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
import com.example.ticketing.payment.PaymentGatewayClient;
import com.example.ticketing.payment.PaymentGatewayClient.GatewayPayment;
import com.example.ticketing.payment.PaymentGatewayClient.PaymentGatewayUnavailableException;
import com.example.ticketing.payment.PaymentGatewayClient.PaymentRejectedException;
import com.example.ticketing.realtime.SeatEventPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Checkout, step by step:
 *   1. The buyer must still HOLD every seat in Redis (layer 1).
 *   2. Insert the booking (PENDING_PAYMENT) and its booked_seats rows. The unique (show_id, seat_id)
 *      constraint is the final guard against double-selling (layer 2). Redis holds are then released:
 *      the database now owns the seats.
 *   3. Ask PayGate to take the payment (outside any DB transaction).
 *        AUTHORIZED -> capture -> CONFIRMED
 *        FAILED     -> PAYMENT_FAILED, seats released
 *        PENDING    -> wait: PayGate's signed webhook (or the expiry job) decides later
 * Every state change locks the booking row, so checkout, webhooks and the expiry job can't race.
 */
@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);
    private static final String REF_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";   // no 0/O/1/I confusion
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ShowRepository shows;
    private final SeatRepository seats;
    private final BookingRepository bookings;
    private final BookedSeatRepository bookedSeats;
    private final SeatHoldService holds;
    private final SeatEventPublisher events;
    private final PaymentGatewayClient gateway;
    private final TransactionTemplate tx;

    public BookingService(ShowRepository shows, SeatRepository seats, BookingRepository bookings,
                          BookedSeatRepository bookedSeats, SeatHoldService holds, SeatEventPublisher events,
                          PaymentGatewayClient gateway, TransactionTemplate tx) {
        this.shows = shows;
        this.seats = seats;
        this.bookings = bookings;
        this.bookedSeats = bookedSeats;
        this.holds = holds;
        this.events = events;
        this.gateway = gateway;
        this.tx = tx;
    }

    // ------------------------------------------------------------------ checkout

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
        if (!seatIds.stream().allMatch(id -> req.holderId().equals(holders.get(id)))) {
            throw new ConflictException("Your seat hold has expired. Please select your seats again.");
        }

        BigDecimal total = chosen.stream().map(show::priceFor).reduce(BigDecimal.ZERO, BigDecimal::add);
        Booking booking;
        try {
            // Layer 2: the unique constraint on booked_seats is the final word
            booking = tx.execute(status -> {
                Booking b = bookings.save(new Booking(newReference(), show.getId(), req.customerName().trim(),
                        req.customerEmail().trim().toLowerCase(Locale.ROOT), seatIds.size(), total));
                seatIds.forEach(id -> bookedSeats.save(new BookedSeat(b.getId(), show.getId(), id)));
                bookedSeats.flush();
                return b;
            });
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("One of these seats was just sold. Please choose different seats.");
        }

        // The database owns the seats now. Viewers keep seeing them as "being booked" until payment settles.
        holds.release(show.getId(), req.holderId(), seatIds);
        holds.endSession(show.getId(), req.holderId());

        takePayment(booking, total, req.paymentToken());
        return get(booking.getReference());
    }

    private void takePayment(Booking booking, BigDecimal total, String paymentToken) {
        GatewayPayment payment;
        try {
            payment = gateway.createPayment(booking.getReference(), toPaise(total), paymentToken);
        } catch (PaymentRejectedException | PaymentGatewayUnavailableException e) {
            fail(booking.getId(), e.getMessage());
            return;
        }
        update(booking.getId(), b -> b.recordPayment(payment.id(), payment.status()));

        switch (payment.status()) {
            case "AUTHORIZED" -> captureAndConfirm(booking.getId(), payment.id());
            case "CAPTURED" -> confirm(booking.getId(), "CAPTURED");
            case "FAILED" -> fail(booking.getId(), payment.failureReason() == null
                    ? "The payment was declined" : "Payment declined: " + payment.failureReason());
            default -> log.info("Booking {} is waiting for payment {} ({})",
                    booking.getReference(), payment.id(), payment.status());   // PENDING: webhook will decide
        }
    }

    // ------------------------------------------------------------------ webhook events from PayGate

    public void onPaymentAuthorized(UUID paymentId) {
        Booking booking = byPayment(paymentId);
        if (!booking.isPending()) {
            // e.g. it already expired: we never capture, so the authorization simply lapses and no money moves
            log.info("Ignoring authorization for booking {} in state {}", booking.getReference(), booking.getStatus());
            return;
        }
        if (!captureAndConfirm(booking.getId(), paymentId)) {
            // Make the webhook fail so PayGate retries it later, instead of losing the capture.
            throw new PaymentGatewayUnavailableException();
        }
    }

    public void onPaymentCaptured(UUID paymentId) {
        confirm(byPayment(paymentId).getId(), "CAPTURED");
    }

    public void onPaymentFailed(UUID paymentId) {
        fail(byPayment(paymentId).getId(), "The payment was declined by the bank");
    }

    // ------------------------------------------------------------------ expiry

    /** Bookings stuck in PENDING_PAYMENT too long give their seats back. */
    public int expireStalePending(Instant createdBefore) {
        int expired = 0;
        for (Booking b : bookings.findTop50ByStatusAndCreatedAtBefore(Booking.Status.PENDING_PAYMENT, createdBefore)) {
            List<Long> released = tx.execute(status -> {
                Booking locked = bookings.lockById(b.getId()).orElseThrow();
                if (!locked.isPending()) {
                    return List.<Long>of();
                }
                locked.expire();
                return releaseSeats(locked);
            });
            if (released != null && !released.isEmpty()) {
                events.publish(b.getShowId(), SeatEventPublisher.Type.RELEASED, released, null);
                expired++;
            }
        }
        return expired;
    }

    // ------------------------------------------------------------------ state changes (each locks the row)

    /** @return false if PayGate couldn't be reached (the booking stays PENDING_PAYMENT) */
    private boolean captureAndConfirm(Long bookingId, UUID paymentId) {
        try {
            GatewayPayment captured = gateway.capture(paymentId);
            if ("CAPTURED".equals(captured.status())) {
                confirm(bookingId, captured.status());
            }
            return true;
        } catch (PaymentGatewayUnavailableException e) {
            // Stay PENDING: PayGate's webhook retries will bring us back here, or the booking expires.
            log.warn("Capture postponed for booking {}: {}", bookingId, e.getMessage());
            return false;
        } catch (PaymentRejectedException e) {
            fail(bookingId, e.getMessage());
            return true;
        }
    }

    private void confirm(Long bookingId, String paymentStatus) {
        List<Long> seatIds = tx.execute(status -> {
            Booking b = bookings.lockById(bookingId).orElseThrow();
            if (!b.isPending()) {
                return List.<Long>of();                         // already confirmed (or too late): no-op
            }
            b.confirm(paymentStatus);
            return bookedSeats.findByBookingId(b.getId()).stream().map(BookedSeat::getSeatId).toList();
        });
        if (seatIds != null && !seatIds.isEmpty()) {
            Booking b = bookings.findById(bookingId).orElseThrow();
            events.publish(b.getShowId(), SeatEventPublisher.Type.BOOKED, seatIds, null);
            log.info("Booking {} confirmed", b.getReference());
        }
    }

    private void fail(Long bookingId, String reason) {
        List<Long> released = tx.execute(status -> {
            Booking b = bookings.lockById(bookingId).orElseThrow();
            if (!b.isPending()) {
                return List.<Long>of();
            }
            b.fail(reason);
            return releaseSeats(b);
        });
        if (released != null && !released.isEmpty()) {
            Booking b = bookings.findById(bookingId).orElseThrow();
            events.publish(b.getShowId(), SeatEventPublisher.Type.RELEASED, released, null);
            log.info("Booking {} failed: {}", b.getReference(), reason);
        }
    }

    private void update(Long bookingId, Consumer<Booking> change) {
        tx.executeWithoutResult(status -> bookings.lockById(bookingId).ifPresent(b -> {
            if (b.isPending()) {
                change.accept(b);
            }
        }));
    }

    /** Must run inside a transaction. */
    private List<Long> releaseSeats(Booking b) {
        List<Long> seatIds = bookedSeats.findByBookingId(b.getId()).stream().map(BookedSeat::getSeatId).toList();
        bookedSeats.deleteByBookingId(b.getId());
        return seatIds;
    }

    private Booking byPayment(UUID paymentId) {
        return bookings.findByPaymentId(paymentId)
                .orElseThrow(() -> new NotFoundException("No booking for payment " + paymentId));
    }

    // ------------------------------------------------------------------ queries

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
        return new BookingResponse(b.getReference(), b.getStatus(), b.getFailureReason(), b.getPaymentStatus(),
                show.getId(), show.getMovie().getTitle(), show.getMovie().getAccentColor(), show.getMovie().getCertificate(),
                show.getMovie().getLanguage(), show.getScreen().getTheatreName(), show.getScreen().getScreenName(),
                show.getStartsAt(), labels, b.getSeatCount(), b.getTotalAmount(), b.getCustomerName(),
                b.getCustomerEmail(), b.getCreatedAt());
    }

    private static long toPaise(BigDecimal rupees) {
        return rupees.movePointRight(2).longValueExact();
    }

    private static String newReference() {
        StringBuilder sb = new StringBuilder("MT");
        for (int i = 0; i < 8; i++) {
            sb.append(REF_CHARS.charAt(RANDOM.nextInt(REF_CHARS.length())));
        }
        return sb.toString();
    }
}
