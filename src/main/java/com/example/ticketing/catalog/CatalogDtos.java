package com.example.ticketing.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class CatalogDtos {

    private CatalogDtos() {
    }

    public record MovieWithShows(Long id, String title, String genre, String language, int durationMin,
                                 String certificate, String description, String accentColor, List<ShowSummary> shows) {
    }

    public record ShowSummary(Long id, Instant startsAt, String theatreName, String screenName, BigDecimal fromPrice) {

        static ShowSummary from(Show s) {
            return new ShowSummary(s.getId(), s.getStartsAt(), s.getScreen().getTheatreName(),
                    s.getScreen().getScreenName(), s.getRegularPrice());
        }
    }

    public enum SeatStatus { AVAILABLE, HELD, BOOKED }

    public record SeatView(Long id, String label, int number, Seat.Type type, BigDecimal price,
                           SeatStatus status, boolean mine) {
    }

    public record RowView(String label, List<SeatView> seats) {
    }

    public record ShowDetails(Long showId, Long movieId, String movieTitle, String certificate, String language,
                              int durationMin, String accentColor, String theatreName, String screenName,
                              Instant startsAt, BigDecimal regularPrice, BigDecimal premiumPrice,
                              List<RowView> rows, int availableCount,
                              Instant myHoldExpiresAt, String myHolderTag) {
    }
}
