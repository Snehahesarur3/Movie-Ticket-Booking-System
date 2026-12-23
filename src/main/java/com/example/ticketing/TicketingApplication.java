package com.example.ticketing;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.TimeZone;

@SpringBootApplication
@EnableScheduling
public class TicketingApplication {

    public static void main(String[] args) {
        // Store and compute in UTC (Windows reports India as "Asia/Calcutta", which PostgreSQL 17 rejects).
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(TicketingApplication.class, args);
    }
}
