package tn.hotel.dashboard;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Consomme les événements métier Kafka : chaque événement rafraîchit le dashboard. */
@Slf4j
@Component
@RequiredArgsConstructor
public class HotelEventsListener {

    private final DashboardService dashboardService;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "hotel.events", groupId = "dashboard-#{T(java.util.UUID).randomUUID()}")
    public void onEvent(String payload) {
        try {
            dashboardService.onBusinessEvent(objectMapper.readTree(payload));
        } catch (Exception e) {
            log.warn("Unreadable event ignored: {}", e.getMessage());
        }
    }
}
