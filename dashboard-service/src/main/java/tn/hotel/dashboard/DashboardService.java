package tn.hotel.dashboard;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Construit l'instantané du dashboard à partir des données réelles et le pousse aux navigateurs (SSE).
 * Chaque événement Kafka déclenche un recalcul (regroupé sur 300 ms). Si une source ne répond pas,
 * la dernière valeur réelle connue est conservée et l'erreur est signalée : aucune donnée inventée.
 */
@Slf4j
@Service
public class DashboardService {

    private final RoomOccupancyClient roomClient;
    private final ReservationApiClient reservationClient;
    private final int horizonDays;
    private final int recentLimit;
    private final int eventsKept;
    private final long debounceMs;

    private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();
    private final Deque<Map<String, Object>> events = new ArrayDeque<>();
    private final ScheduledExecutorService debouncer = Executors.newSingleThreadScheduledExecutor();
    private final AtomicBoolean refreshScheduled = new AtomicBoolean(false);

    private volatile Map<String, Object> occupancy;
    private volatile List<Map<String, Object>> recentReservations;
    private volatile List<Map<String, Object>> waitlist;
    private volatile Map<String, Object> invoices;
    private volatile Map<String, Object> snapshot = Map.of();

    public DashboardService(RoomOccupancyClient roomClient, ReservationApiClient reservationClient,
                            @Value("${dashboard.horizon-days}") int horizonDays,
                            @Value("${dashboard.recent-limit}") int recentLimit,
                            @Value("${dashboard.events-kept}") int eventsKept,
                            @Value("${dashboard.refresh-debounce-ms}") long debounceMs) {
        this.roomClient = roomClient;
        this.reservationClient = reservationClient;
        this.horizonDays = horizonDays;
        this.recentLimit = recentLimit;
        this.eventsKept = eventsKept;
        this.debounceMs = debounceMs;
    }

    /** Appelé pour chaque événement métier Kafka. */
    public void onBusinessEvent(JsonNode event) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("eventId", event.path("eventId").asText());
        e.put("eventType", event.path("eventType").asText());
        e.put("occurredAt", event.path("occurredAt").asText());
        e.put("roomId", event.path("roomId").asText(null));
        e.put("reservationId", event.path("reservationId").asText(null));
        e.put("summary", EventSummary.of(event));
        synchronized (events) {
            if (events.stream().anyMatch(x -> x.get("eventId").equals(e.get("eventId")))) {
                return; // doublon Kafka
            }
            events.addFirst(e);
            List<Map<String, Object>> sorted = new ArrayList<>(events);
            sorted.sort(Comparator.comparing((Map<String, Object> x) -> String.valueOf(x.get("occurredAt"))).reversed());
            events.clear();
            sorted.stream().limit(eventsKept).forEach(events::addLast);
        }
        scheduleRefresh();
    }

    public void scheduleRefresh() {
        if (refreshScheduled.compareAndSet(false, true)) {
            debouncer.schedule(() -> {
                refreshScheduled.set(false);
                refresh();
            }, debounceMs, TimeUnit.MILLISECONDS);
        }
    }

    @Scheduled(initialDelay = 2000, fixedDelayString = "${dashboard.periodic-refresh-ms}")
    public void periodicRefresh() {
        refresh();
    }

    public synchronized void refresh() {
        List<String> errors = new ArrayList<>();
        try {
            occupancy = roomClient.occupancy(horizonDays);
        } catch (Exception e) {
            errors.add("room-service indisponible : occupation non actualisée (" + e.getMessage() + ")");
        }
        try {
            recentReservations = reservationClient.recentReservations(recentLimit);
        } catch (Exception e) {
            errors.add("reservation-service indisponible : réservations non actualisées (" + e.getMessage() + ")");
        }
        try {
            waitlist = reservationClient.activeWaitlist();
            invoices = reservationClient.pendingInvoices();
        } catch (Exception e) {
            errors.add("reservation-service indisponible : liste d'attente / factures non actualisées");
        }

        Map<String, Object> s = new LinkedHashMap<>();
        s.put("generatedAt", OffsetDateTime.now().toString());
        s.put("occupancy", occupancy);
        s.put("recentReservations", recentReservations);
        s.put("waitlist", waitlistSummary());
        s.put("invoices", invoices == null ? null : Map.of(
                "pendingCount", invoices.getOrDefault("pendingCount", 0),
                "circuitBreakerState", invoices.getOrDefault("circuitBreakerState", "?")));
        synchronized (events) {
            s.put("events", new ArrayList<>(events));
        }
        s.put("errors", errors);
        snapshot = s;
        broadcast(s);
    }

    private Map<String, Object> waitlistSummary() {
        if (waitlist == null) {
            return null;
        }
        long offers = waitlist.stream().filter(w -> "PROPOSITION_ENVOYEE".equals(w.get("status"))).count();
        return Map.of("waiting", waitlist.size() - offers, "offersPending", offers);
    }

    public Map<String, Object> snapshot() {
        return snapshot;
    }

    public SseEmitter subscribe() {
        SseEmitter emitter = new SseEmitter(0L);
        emitters.add(emitter);
        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> emitters.remove(emitter));
        emitter.onError(e -> emitters.remove(emitter));
        try {
            emitter.send(SseEmitter.event().name("snapshot").data(snapshot));
        } catch (IOException e) {
            emitters.remove(emitter);
        }
        return emitter;
    }

    private void broadcast(Map<String, Object> data) {
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("snapshot").data(data));
            } catch (Exception e) {
                emitters.remove(emitter);
            }
        }
    }
}
