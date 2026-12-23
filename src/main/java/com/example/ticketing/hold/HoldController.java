package com.example.ticketing.hold;

import com.example.ticketing.hold.SeatSelectionService.HoldResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/shows/{showId}/holds")
public class HoldController {

    private final SeatSelectionService selection;

    public HoldController(SeatSelectionService selection) {
        this.selection = selection;
    }

    @PostMapping
    public HoldResult hold(@PathVariable Long showId, @Valid @RequestBody HoldRequest request) {
        return selection.hold(showId, request.holderId(), request.seatIds());
    }

    /** POST (not DELETE) so the browser can send it with keepalive when the page closes. */
    @PostMapping("/release")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void release(@PathVariable Long showId, @Valid @RequestBody HoldRequest request) {
        selection.release(showId, request.holderId(), request.seatIds());
    }

    /** holderId: a random id the browser generates per tab. Treat it like a secret. */
    public record HoldRequest(
            @NotNull @Pattern(regexp = "[A-Za-z0-9-]{16,64}", message = "invalid holder id") String holderId,
            @NotEmpty @Size(max = 10) List<@NotNull Long> seatIds) {
    }
}
