package com.example.ticketing.booking;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "bookings")
public class Booking {

    /**
     * PENDING_PAYMENT ──> CONFIRMED
     *        │
     *        ├──────────> PAYMENT_FAILED   (card declined, gateway error)
     *        └──────────> EXPIRED          (no payment result in time)
     * Seats are reserved in booked_seats while PENDING_PAYMENT, and released on FAILED / EXPIRED.
     */
    public enum Status { PENDING_PAYMENT, CONFIRMED, PAYMENT_FAILED, EXPIRED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, updatable = false)
    private String reference;

    @Column(name = "show_id", nullable = false, updatable = false)
    private Long showId;

    @Column(name = "customer_name", nullable = false)
    private String customerName;

    @Column(name = "customer_email", nullable = false)
    private String customerEmail;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PENDING_PAYMENT;

    @Column(name = "seat_count", nullable = false)
    private int seatCount;

    @Column(name = "total_amount", nullable = false)
    private BigDecimal totalAmount;

    @Column(name = "payment_id")
    private UUID paymentId;

    @Column(name = "payment_status")
    private String paymentStatus;

    @Column(name = "failure_reason")
    private String failureReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected Booking() {
        // for JPA
    }

    public Booking(String reference, Long showId, String customerName, String customerEmail,
                   int seatCount, BigDecimal totalAmount) {
        this.reference = reference;
        this.showId = showId;
        this.customerName = customerName;
        this.customerEmail = customerEmail;
        this.seatCount = seatCount;
        this.totalAmount = totalAmount;
    }

    public boolean isPending() {
        return status == Status.PENDING_PAYMENT;
    }

    public void recordPayment(UUID paymentId, String paymentStatus) {
        this.paymentId = paymentId;
        this.paymentStatus = paymentStatus;
        touch();
    }

    public void confirm(String paymentStatus) {
        this.status = Status.CONFIRMED;
        this.paymentStatus = paymentStatus;
        this.failureReason = null;
        touch();
    }

    public void fail(String reason) {
        this.status = Status.PAYMENT_FAILED;
        this.failureReason = reason;
        touch();
    }

    public void expire() {
        this.status = Status.EXPIRED;
        this.failureReason = "Payment was not completed in time";
        touch();
    }

    private void touch() {
        this.updatedAt = Instant.now();
    }

    public Long getId() { return id; }
    public String getReference() { return reference; }
    public Long getShowId() { return showId; }
    public String getCustomerName() { return customerName; }
    public String getCustomerEmail() { return customerEmail; }
    public Status getStatus() { return status; }
    public int getSeatCount() { return seatCount; }
    public BigDecimal getTotalAmount() { return totalAmount; }
    public UUID getPaymentId() { return paymentId; }
    public String getPaymentStatus() { return paymentStatus; }
    public String getFailureReason() { return failureReason; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
