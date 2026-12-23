package com.example.ticketing.catalog;

import com.example.ticketing.booking.BookedSeatRepository;
import com.example.ticketing.booking.Booking;
import com.example.ticketing.catalog.CatalogDtos.MovieWithShows;
import com.example.ticketing.catalog.CatalogDtos.RowView;
import com.example.ticketing.catalog.CatalogDtos.SeatStatus;
import com.example.ticketing.catalog.CatalogDtos.SeatView;
import com.example.ticketing.catalog.CatalogDtos.ShowDetails;
import com.example.ticketing.catalog.CatalogDtos.ShowSummary;
import com.example.ticketing.common.NotFoundException;
import com.example.ticketing.hold.SeatHoldService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class CatalogService {

    private final MovieRepository movies;
    private final ShowRepository shows;
    private final SeatRepository seats;
    private final BookedSeatRepository bookedSeats;
    private final SeatHoldService holds;
    private final int daysAhead;

    public CatalogService(MovieRepository movies, ShowRepository shows, SeatRepository seats,
                          BookedSeatRepository bookedSeats, SeatHoldService holds,
                          @Value("${app.shows.days-ahead:3}") int daysAhead) {
        this.movies = movies;
        this.shows = shows;
        this.seats = seats;
        this.bookedSeats = bookedSeats;
        this.holds = holds;
        this.daysAhead = daysAhead;
    }

    /** Movies that have at least one upcoming show, each with its show times. */
    @Transactional(readOnly = true)
    public List<MovieWithShows> nowShowing() {
        Instant now = Instant.now();
        Map<Long, List<ShowSummary>> byMovie = shows.findUpcoming(now, now.plus(Duration.ofDays(daysAhead + 1L)))
                .stream()
                .collect(Collectors.groupingBy(s -> s.getMovie().getId(), LinkedHashMap::new,
                        Collectors.mapping(ShowSummary::from, Collectors.toList())));

        return movies.findAll().stream()
                .sorted(Comparator.comparing(Movie::getId))
                .filter(m -> byMovie.containsKey(m.getId()))
                .map(m -> new MovieWithShows(m.getId(), m.getTitle(), m.getGenre(), m.getLanguage(),
                        m.getDurationMin(), m.getCertificate(), m.getDescription(), m.getAccentColor(),
                        byMovie.get(m.getId())))
                .toList();
    }

    /** Full seat map for one show, with each seat's live status (booked in DB, held in Redis, or free). */
    @Transactional(readOnly = true)
    public ShowDetails showDetails(Long showId, String holderId) {
        Show show = shows.findWithDetails(showId).orElseThrow(() -> new NotFoundException("Show not found: " + showId));
        List<Seat> seatList = seats.findByScreenIdOrderByRowLabelAscSeatNumberAsc(show.getScreen().getId());
        // Seats in booked_seats are either paid (sold) or waiting for payment (shown as "being booked")
        Map<Long, Booking.Status> occupied = new HashMap<>();
        bookedSeats.findOccupancy(showId).forEach(o -> occupied.put(o.getSeatId(), o.getStatus()));
        Map<Long, String> holders = holds.holders(showId, seatList.stream().map(Seat::getId).toList());

        Map<String, List<SeatView>> rows = new LinkedHashMap<>();
        int available = 0;
        boolean holdsAny = false;
        for (Seat seat : seatList) {
            String holder = holders.get(seat.getId());
            boolean mine = holderId != null && holderId.equals(holder);
            Booking.Status bookingStatus = occupied.get(seat.getId());
            SeatStatus status = bookingStatus == Booking.Status.CONFIRMED ? SeatStatus.BOOKED
                    : bookingStatus != null || holder != null ? SeatStatus.HELD
                    : SeatStatus.AVAILABLE;
            if (status == SeatStatus.AVAILABLE) {
                available++;
            }
            holdsAny |= mine;
            rows.computeIfAbsent(seat.getRowLabel(), k -> new ArrayList<>())
                    .add(new SeatView(seat.getId(), seat.label(), seat.getSeatNumber(), seat.getType(),
                            show.priceFor(seat), status, mine));
        }

        Instant myExpiry = holdsAny && holderId != null ? holds.sessionExpiry(showId, holderId).orElse(null) : null;
        Movie movie = show.getMovie();
        return new ShowDetails(show.getId(), movie.getId(), movie.getTitle(), movie.getCertificate(), movie.getLanguage(),
                movie.getDurationMin(), movie.getAccentColor(), show.getScreen().getTheatreName(),
                show.getScreen().getScreenName(), show.getStartsAt(), show.getRegularPrice(), show.getPremiumPrice(),
                rows.entrySet().stream().map(e -> new RowView(e.getKey(), e.getValue())).toList(),
                available, myExpiry, holderId == null ? null : SeatHoldService.tagOf(holderId));
    }
}
