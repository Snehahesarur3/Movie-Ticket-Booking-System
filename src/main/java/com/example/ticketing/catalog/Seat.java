package com.example.ticketing.catalog;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "seats")
public class Seat {

    public enum Type { REGULAR, PREMIUM }

    @Id
    private Long id;

    @Column(name = "screen_id")
    private Long screenId;

    @Column(name = "row_label")
    private String rowLabel;

    @Column(name = "seat_number")
    private int seatNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "seat_type")
    private Type type;

    protected Seat() {
        // for JPA
    }

    public String label() {
        return rowLabel + seatNumber;
    }

    public Long getId() { return id; }
    public Long getScreenId() { return screenId; }
    public String getRowLabel() { return rowLabel; }
    public int getSeatNumber() { return seatNumber; }
    public Type getType() { return type; }
}
