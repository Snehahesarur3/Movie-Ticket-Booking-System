package com.example.ticketing.integration;

import com.example.ticketing.booking.BookedSeat;
import com.example.ticketing.booking.BookedSeatRepository;
import com.example.ticketing.booking.Booking;
import com.example.ticketing.booking.BookingDtos.BookingResponse;
import com.example.ticketing.booking.BookingDtos.CreateBookingRequest;
import com.example.ticketing.booking.BookingRepository;
import com.example.ticketing.booking.BookingService;
import com.example.ticketing.catalog.Seat;
import com.example.ticketing.catalog.SeatRepository;
import com.example.ticketing.catalog.Show;
import com.example.ticketing.catalog.ShowRepository;
import com.example.ticketing.common.SeatUnavailableException;
import com.example.ticketing.hold.SeatSelectionService;
import com.example.ticketing.payment.PaymentGatewayClient;
import com.example.ticketing.payment.PaymentGatewayClient.GatewayPayment;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Real PostgreSQL and Redis in Docker (Testcontainers); PayGate is mocked.
 * Run with:  mvn -Pintegration test     (Docker Desktop must be running)
 */
@SpringBootTest
@SuppressWarnings({"rawtypes", "resource"})
class BookingConcurrencyTest {

    static final GenericContainer POSTGRES = new GenericContainer("postgres:17")
            .withEnv("POSTGRES_DB", "ticketing")
            .withEnv("POSTGRES_USER", "ticketing")
            .withEnv("POSTGRES_PASSWORD", "ticketing")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

    static final GenericContainer REDIS = new GenericContainer("redis:7-alpine").withExposedPorts(6379);

    static {
        POSTGRES.start();
        REDIS.start();
    }

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/ticketing");
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @MockitoBean
    PaymentGatewayClient gateway;

    @Autowired SeatSelectionService selection;
    @Autowired BookingService bookingService;
    @Autowired ShowRepository shows;
    @Autowired SeatRepository seats;
    @Autowired BookingRepository bookings;
    @Autowired BookedSeatRepository bookedSeats;

    @Test
    void onlyOneOfFiftyBuyersCanHoldTheSameSeat() throws Exception {
        Show show = upcomingShow();
        Long seatId = seatOf(show, 0);

        int buyers = 50;
        ExecutorService pool = Executors.newFixedThreadPool(buyers);
        CountDownLatch startTogether = new CountDownLatch(1);
        AtomicInteger won = new AtomicInteger();
        AtomicInteger lost = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < buyers; i++) {
            String holder = holderId();
            futures.add(pool.submit(() -> {
                startTogether.await();
                try {
                    selection.hold(show.getId(), holder, List.of(seatId));
                    won.incrementAndGet();
                } catch (SeatUnavailableException e) {
                    lost.incrementAndGet();
                }
                return null;
            }));
        }
        startTogether.countDown();                       // all 50 click at the same moment
        for (Future<?> f : futures) {
            f.get(30, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(won.get()).isEqualTo(1);
        assertThat(lost.get()).isEqualTo(buyers - 1);
    }

    @Test
    void databaseNeverSellsTheSameSeatTwice() {
        Show show = upcomingShow();
        Long seatId = seatOf(show, 5);
        Booking first = bookings.save(new Booking("MTTESTAAA1", show.getId(), "A", "a@example.com", 1, BigDecimal.TEN));
        Booking second = bookings.save(new Booking("MTTESTAAA2", show.getId(), "B", "b@example.com", 1, BigDecimal.TEN));

        bookedSeats.saveAndFlush(new BookedSeat(first.getId(), show.getId(), seatId));
        assertThrows(DataIntegrityViolationException.class,
                () -> bookedSeats.saveAndFlush(new BookedSeat(second.getId(), show.getId(), seatId)));
    }

    @Test
    void successfulPaymentConfirmsTheBooking() {
        Show show = upcomingShow();
        Long seatId = seatOf(show, 10);
        UUID paymentId = UUID.randomUUID();
        when(gateway.createPayment(anyString(), anyLong(), anyString())).thenReturn(payment(paymentId, "AUTHORIZED"));
        when(gateway.capture(any())).thenReturn(payment(paymentId, "CAPTURED"));

        String holder = holderId();
        selection.hold(show.getId(), holder, List.of(seatId));
        BookingResponse booking = bookingService.book(request(show, holder, seatId, "tok_success"));

        assertThat(booking.status()).isEqualTo(Booking.Status.CONFIRMED);
        assertThat(bookedSeats.findSeatIdsByShowId(show.getId())).contains(seatId);
    }

    @Test
    void declinedPaymentReleasesTheSeats() {
        Show show = upcomingShow();
        Long seatId = seatOf(show, 15);
        when(gateway.createPayment(anyString(), anyLong(), anyString()))
                .thenReturn(payment(UUID.randomUUID(), "FAILED"));

        String holder = holderId();
        selection.hold(show.getId(), holder, List.of(seatId));
        BookingResponse booking = bookingService.book(request(show, holder, seatId, "tok_declined"));

        assertThat(booking.status()).isEqualTo(Booking.Status.PAYMENT_FAILED);
        assertThat(bookedSeats.findSeatIdsByShowId(show.getId())).doesNotContain(seatId);
    }

    // ---------------------------------------------------------------- helpers

    private Show upcomingShow() {
        Instant now = Instant.now();
        return shows.findUpcoming(now.plus(Duration.ofHours(1)), now.plus(Duration.ofDays(4))).get(0);
    }

    private Long seatOf(Show show, int index) {
        List<Seat> list = seats.findByScreenIdOrderByRowLabelAscSeatNumberAsc(show.getScreen().getId());
        return list.get(index).getId();
    }

    private static String holderId() {
        return UUID.randomUUID().toString();
    }

    private static CreateBookingRequest request(Show show, String holder, Long seatId, String token) {
        return new CreateBookingRequest(show.getId(), holder, List.of(seatId), "Test Buyer", "buyer@example.com", token);
    }

    private static GatewayPayment payment(UUID id, String status) {
        return new GatewayPayment(id, 25000, "INR", status, 0, 0, "ref", null,
                "FAILED".equals(status) ? "Insufficient funds" : null, Instant.now(), Instant.now());
    }
}
