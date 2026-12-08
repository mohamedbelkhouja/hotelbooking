package tn.hotel.dashboard;

import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

@RestController
@RequiredArgsConstructor
public class DashboardController {

    private final DashboardService dashboardService;

    /** Instantané courant (JSON). */
    @GetMapping("/api/snapshot")
    public Map<String, Object> snapshot() {
        return dashboardService.snapshot();
    }

    /** Flux temps réel : un événement SSE « snapshot » à chaque changement. */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream() {
        return dashboardService.subscribe();
    }
}
