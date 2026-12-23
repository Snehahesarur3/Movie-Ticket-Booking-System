package com.example.ticketing.catalog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

/**
 * Keeps the demo alive: makes sure every screen has shows for today and the next few days,
 * at fixed Indian show times. Runs on startup and once an hour, and never creates duplicates.
 */
@Component
public class ShowScheduler implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ShowScheduler.class);
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final List<LocalTime> SHOW_TIMES =
            List.of(LocalTime.of(10, 0), LocalTime.of(13, 30), LocalTime.of(17, 0), LocalTime.of(20, 30), LocalTime.of(23, 15));

    private final MovieRepository movies;
    private final ScreenRepository screens;
    private final ShowRepository shows;
    private final int daysAhead;

    public ShowScheduler(MovieRepository movies, ScreenRepository screens, ShowRepository shows,
                         @Value("${app.shows.days-ahead:3}") int daysAhead) {
        this.movies = movies;
        this.screens = screens;
        this.shows = shows;
        this.daysAhead = daysAhead;
    }

    @Override
    public void run(ApplicationArguments args) {
        ensureShows();
    }

    @Scheduled(cron = "0 5 * * * *")
    @Transactional
    public void ensureShows() {
        List<Movie> movieList = movies.findAll();
        List<Screen> screenList = screens.findAll();
        if (movieList.isEmpty() || screenList.isEmpty()) {
            return;
        }
        LocalDate today = LocalDate.now(INDIA);
        int created = 0;
        for (int day = 0; day < daysAhead; day++) {
            LocalDate date = today.plusDays(day);
            for (int s = 0; s < screenList.size(); s++) {
                Screen screen = screenList.get(s);
                for (int t = 0; t < SHOW_TIMES.size(); t++) {
                    var startsAt = date.atTime(SHOW_TIMES.get(t)).atZone(INDIA).toInstant();
                    if (shows.existsByScreenIdAndStartsAt(screen.getId(), startsAt)) {
                        continue;
                    }
                    // Rotate movies across screens and time slots so each movie gets several shows a day.
                    Movie movie = movieList.get((s * 2 + t + day) % movieList.size());
                    boolean evening = SHOW_TIMES.get(t).getHour() >= 17;
                    BigDecimal regular = evening ? new BigDecimal("250.00") : new BigDecimal("180.00");
                    BigDecimal premium = regular.add(new BigDecimal("150.00"));
                    shows.save(new Show(movie, screen, startsAt, regular, premium));
                    created++;
                }
            }
        }
        if (created > 0) {
            log.info("Created {} upcoming shows", created);
        }
    }
}
