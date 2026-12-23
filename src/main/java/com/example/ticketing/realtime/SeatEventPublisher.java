package com.example.ticketing.realtime;

import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Pushes seat changes to every browser viewing a show, on /topic/shows/{showId}.
 * Viewers update their seat map instantly instead of polling.
 */
@Component
public class SeatEventPublisher {

    public enum Type { HELD, RELEASED, BOOKED }

    /** holderTag is a one-way tag, so a viewer can recognise its own seats without seeing anyone's id. */
    public record SeatEvent(Type type, List<Long> seatIds, String holderTag) {
    }

    private final SimpMessagingTemplate messaging;

    public SeatEventPublisher(SimpMessagingTemplate messaging) {
        this.messaging = messaging;
    }

    public void publish(Long showId, Type type, List<Long> seatIds, String holderTag) {
        if (!seatIds.isEmpty()) {
            messaging.convertAndSend("/topic/shows/" + showId, new SeatEvent(type, seatIds, holderTag));
        }
    }
}
