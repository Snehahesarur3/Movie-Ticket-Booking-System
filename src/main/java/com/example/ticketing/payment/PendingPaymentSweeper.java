package com.example.ticketing.payment;

import com.example.ticketing.booking.BookingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * A booking can't wait for payment forever: its seats are blocked meanwhile.
 * After the timeout, the booking expires and the seats go back on sale. If PayGate authorizes the
 * payment after that, we simply never capture it, so the customer isn't charged.
 */
@Component
public class PendingPaymentSweeper {

    private static final Logger log = LoggerFactory.getLogger(PendingPaymentSweeper.class);

    private final BookingService bookings;
    private final Duration timeout;

    public PendingPaymentSweeper(BookingService bookings,
                                 @Value("${app.payment.pending-timeout-minutes:10}") long timeoutMinutes) {
        this.bookings = bookings;
        this.timeout = Duration.ofMinutes(timeoutMinutes);
    }

    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    public void expireStale() {
        int expired = bookings.expireStalePending(Instant.now().minus(timeout));
        if (expired > 0) {
            log.info("Expired {} unpaid bookings and released their seats", expired);
        }
    }
}
