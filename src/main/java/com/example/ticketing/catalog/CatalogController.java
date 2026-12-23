package com.example.ticketing.catalog;

import com.example.ticketing.catalog.CatalogDtos.MovieWithShows;
import com.example.ticketing.catalog.CatalogDtos.ShowDetails;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
public class CatalogController {

    private final CatalogService catalog;

    public CatalogController(CatalogService catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/movies")
    public List<MovieWithShows> nowShowing() {
        return catalog.nowShowing();
    }

    @GetMapping("/shows/{showId}")
    public ShowDetails show(@PathVariable Long showId, @RequestParam(required = false) String holderId) {
        return catalog.showDetails(showId, holderId);
    }
}
