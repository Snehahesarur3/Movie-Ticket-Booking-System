package com.example.ticketing.catalog;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "movies")
public class Movie {

    @Id
    private Long id;

    private String title;
    private String genre;
    private String language;

    @Column(name = "duration_min")
    private int durationMin;

    private String certificate;
    private String description;

    @Column(name = "accent_color")
    private String accentColor;

    protected Movie() {
        // for JPA
    }

    public Long getId() { return id; }
    public String getTitle() { return title; }
    public String getGenre() { return genre; }
    public String getLanguage() { return language; }
    public int getDurationMin() { return durationMin; }
    public String getCertificate() { return certificate; }
    public String getDescription() { return description; }
    public String getAccentColor() { return accentColor; }
}
