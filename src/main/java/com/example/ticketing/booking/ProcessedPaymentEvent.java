package com.example.ticketing.booking;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** Remembers webhook events already handled (PayGate may deliver the same event more than once). */
@Entity
@Table(name = "processed_payment_events")
public class ProcessedPaymentEvent {

    @Id
    @Column(name = "event_id")
    private String eventId;

    @Column(name = "event_type", nullable = false)
    private String eventType;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt = Instant.now();

    protected ProcessedPaymentEvent() {
        // for JPA
    }

    public ProcessedPaymentEvent(String eventId, String eventType) {
        this.eventId = eventId;
        this.eventType = eventType;
    }

    public String getEventId() { return eventId; }
}
