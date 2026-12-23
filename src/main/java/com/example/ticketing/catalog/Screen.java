package com.example.ticketing.catalog;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "screens")
public class Screen {

    @Id
    private Long id;

    @Column(name = "theatre_name")
    private String theatreName;

    @Column(name = "screen_name")
    private String screenName;

    private String city;

    protected Screen() {
        // for JPA
    }

    public Long getId() { return id; }
    public String getTheatreName() { return theatreName; }
    public String getScreenName() { return screenName; }
    public String getCity() { return city; }
}
