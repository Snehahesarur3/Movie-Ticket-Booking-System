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

@Entity
@Table(name = "bookings")
public class Booking {

    /** Phase 1 confirms immediately. Phase 2 adds PENDING_PAYMENT, paid through the Payment Gateway. */
    public enum Status { CONFIRMED, CANCELLED }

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
    private Status status = Status.CONFIRMED;

    @Column(name = "seat_count", nullable = false)
    private int seatCount;

    @Column(name = "total_amount", nullable = false)
    private BigDecimal totalAmount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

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

    public Long getId() { return id; }
    public String getReference() { return reference; }
    public Long getShowId() { return showId; }
    public String getCustomerName() { return customerName; }
    public String getCustomerEmail() { return customerEmail; }
    public Status getStatus() { return status; }
    public int getSeatCount() { return seatCount; }
    public BigDecimal getTotalAmount() { return totalAmount; }
    public Instant getCreatedAt() { return createdAt; }
}
