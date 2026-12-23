package com.example.ticketing.hold;

import com.example.ticketing.booking.BookedSeatRepository;
import com.example.ticketing.realtime.SeatEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Redis deletes expired holds by itself, but nobody would be told. Every second this job
 * finds holds that have passed their expiry time and tells viewers those seats are free again.
 */
@Component
public class HoldExpirySweeper {

    private final StringRedisTemplate redis;
    private final BookedSeatRepository bookedSeats;
    private final SeatEventPublisher events;

    public HoldExpirySweeper(StringRedisTemplate redis, BookedSeatRepository bookedSeats, SeatEventPublisher events) {
        this.redis = redis;
        this.bookedSeats = bookedSeats;
        this.events = events;
    }

    @Scheduled(fixedDelay = 1000)
    public void sweep() {
        long now = System.currentTimeMillis();
        Set<String> expired = redis.opsForZSet().rangeByScore(SeatHoldService.EXPIRY_SET, 0, now);
        if (expired == null || expired.isEmpty()) {
            return;
        }

        Map<Long, List<Long>> freedByShow = new LinkedHashMap<>();
        for (String member : expired) {
            redis.opsForZSet().remove(SeatHoldService.EXPIRY_SET, member);
            String[] parts = member.split(":", 3);
            if (parts.length < 3) {
                continue;
            }
            long showId = Long.parseLong(parts[0]);
            long seatId = Long.parseLong(parts[1]);
            // Only announce it if the seat really is free now (not re-held by someone else).
            if (!Boolean.TRUE.equals(redis.hasKey(SeatHoldService.seatKey(showId, seatId)))) {
                freedByShow.computeIfAbsent(showId, k -> new ArrayList<>()).add(seatId);
            }
        }

        freedByShow.forEach((showId, seatIds) -> {
            Set<Long> booked = new HashSet<>(bookedSeats.findSeatIdsByShowId(showId));
            List<Long> free = seatIds.stream().filter(id -> !booked.contains(id)).toList();
            events.publish(showId, SeatEventPublisher.Type.RELEASED, free, null);
        });
    }
}
