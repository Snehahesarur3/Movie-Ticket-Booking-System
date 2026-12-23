package com.example.ticketing.catalog;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "shows")
public class Show {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "movie_id")
    private Movie movie;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "screen_id")
    private Screen screen;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "regular_price", nullable = false)
    private BigDecimal regularPrice;

    @Column(name = "premium_price", nullable = false)
    private BigDecimal premiumPrice;

    protected Show() {
        // for JPA
    }

    public Show(Movie movie, Screen screen, Instant startsAt, BigDecimal regularPrice, BigDecimal premiumPrice) {
        this.movie = movie;
        this.screen = screen;
        this.startsAt = startsAt;
        this.regularPrice = regularPrice;
        this.premiumPrice = premiumPrice;
    }

    public BigDecimal priceFor(Seat seat) {
        return seat.getType() == Seat.Type.PREMIUM ? premiumPrice : regularPrice;
    }

    public Long getId() { return id; }
    public Movie getMovie() { return movie; }
    public Screen getScreen() { return screen; }
    public Instant getStartsAt() { return startsAt; }
    public BigDecimal getRegularPrice() { return regularPrice; }
    public BigDecimal getPremiumPrice() { return premiumPrice; }
}
