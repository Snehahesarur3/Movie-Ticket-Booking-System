package com.example.ticketing.hold;

import com.example.ticketing.booking.BookedSeatRepository;
import com.example.ticketing.catalog.Seat;
import com.example.ticketing.catalog.SeatRepository;
import com.example.ticketing.catalog.Show;
import com.example.ticketing.catalog.ShowRepository;
import com.example.ticketing.common.ConflictException;
import com.example.ticketing.common.NotFoundException;
import com.example.ticketing.common.SeatUnavailableException;
import com.example.ticketing.realtime.SeatEventPublisher;
import com.example.ticketing.realtime.SeatEventPublisher.Type;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Selecting and unselecting seats: validation, the Redis hold, and the live update to other viewers. */
@Service
public class SeatSelectionService {

    private final ShowRepository shows;
    private final SeatRepository seats;
    private final BookedSeatRepository bookedSeats;
    private final SeatHoldService holds;
    private final SeatEventPublisher events;
    private final int maxSeats;
    private final Map<Long, List<Long>> screenSeatCache = new ConcurrentHashMap<>();

    public SeatSelectionService(ShowRepository shows, SeatRepository seats, BookedSeatRepository bookedSeats,
                                SeatHoldService holds, SeatEventPublisher events,
                                @Value("${app.hold.max-seats-per-customer:6}") int maxSeats) {
        this.shows = shows;
        this.seats = seats;
        this.bookedSeats = bookedSeats;
        this.holds = holds;
        this.events = events;
        this.maxSeats = maxSeats;
    }

    public HoldResult hold(Long showId, String holderId, List<Long> requestedSeatIds) {
        Show show = openShow(showId);
        List<Long> seatIds = List.copyOf(new LinkedHashSet<>(requestedSeatIds));
        List<Long> screenSeatIds = screenSeatIds(show);
        if (!new HashSet<>(screenSeatIds).containsAll(seatIds)) {
            throw new IllegalArgumentException("Some seats don't belong to this show's screen");
        }

        Set<Long> booked = new HashSet<>(bookedSeats.findSeatIdsByShowId(showId));
        for (Long seatId : seatIds) {
            if (booked.contains(seatId)) {
                throw new SeatUnavailableException("Sorry, that seat has just been booked", seatId);
            }
        }

        long alreadyMine = holds.holders(showId, screenSeatIds).entrySet().stream()
                .filter(e -> e.getValue().equals(holderId) && !seatIds.contains(e.getKey()))
                .count();
        if (alreadyMine + seatIds.size() > maxSeats) {
            throw new ConflictException("You can select up to " + maxSeats + " seats");
        }

        SeatHoldService.HoldOutcome outcome = holds.hold(showId, holderId, seatIds);
        if (!outcome.success()) {
            throw new SeatUnavailableException("Sorry, someone else just picked that seat", outcome.conflictingSeatId());
        }

        // Close the race with checkout: a buyer releases their Redis hold only AFTER their booked_seats row
        // is committed. If that happened between our first DB check and our Redis hold, re-reading the DB
        // now is guaranteed to see the row, so we give the hold back instead of letting a sold seat be held.
        Set<Long> bookedNow = new HashSet<>(bookedSeats.findSeatIdsByShowId(showId));
        Long soldMeanwhile = seatIds.stream().filter(bookedNow::contains).findFirst().orElse(null);
        if (soldMeanwhile != null) {
            holds.release(showId, holderId, seatIds);
            if (alreadyMine == 0) {
                holds.endSession(showId, holderId);
            }
            throw new SeatUnavailableException("Sorry, that seat has just been booked", soldMeanwhile);
        }

        String tag = SeatHoldService.tagOf(holderId);
        events.publish(showId, Type.HELD, seatIds, tag);
        return new HoldResult(seatIds, outcome.expiresAt(), tag);
    }

    public void release(Long showId, String holderId, List<Long> seatIds) {
        Show show = shows.findById(showId).orElseThrow(() -> new NotFoundException("Show not found: " + showId));
        List<Long> mine = seatIds.stream().filter(id -> holds.isHeldBy(showId, id, holderId)).toList();
        holds.release(showId, holderId, mine);
        events.publish(showId, Type.RELEASED, mine, SeatHoldService.tagOf(holderId));

        boolean anyLeft = holds.holders(showId, screenSeatIds(show)).containsValue(holderId);
        if (!anyLeft) {
            holds.endSession(showId, holderId);     // next selection starts a fresh countdown
        }
    }

    private Show openShow(Long showId) {
        Show show = shows.findById(showId).orElseThrow(() -> new NotFoundException("Show not found: " + showId));
        if (!show.getStartsAt().isAfter(Instant.now())) {
            throw new ConflictException("This show has already started");
        }
        return show;
    }

    /** A screen's seat layout never changes while the app runs, so load it once per screen instead of on every click. */
    private List<Long> screenSeatIds(Show show) {
        return screenSeatCache.computeIfAbsent(show.getScreen().getId(),
                screenId -> seats.findByScreenIdOrderByRowLabelAscSeatNumberAsc(screenId)
                        .stream().map(Seat::getId).toList());
    }

    public record HoldResult(List<Long> seatIds, Instant expiresAt, String holderTag) {
    }

}
