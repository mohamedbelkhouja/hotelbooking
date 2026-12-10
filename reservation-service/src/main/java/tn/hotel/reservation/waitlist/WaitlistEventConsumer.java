package tn.hotel.reservation.waitlist;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tn.hotel.reservation.events.EventTypes;
import tn.hotel.reservation.events.ProcessedEventRepository;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Détecte via Kafka les libérations de chambre (annulation, proposition refusée / expirée / annulée)
 * et propose la chambre au premier client compatible de la liste d'attente.
 *
 * <p>Doublons d'événements : chaque eventId est marqué dans processed_events dans la même transaction
 * que le traitement. Un événement relivré (outbox « au moins une fois », rééquilibrage Kafka...) est
 * donc ignoré ; si le traitement échoue, la marque est annulée et l'événement sera retraité.</p>
 */
@Slf4j
@Component
public class WaitlistEventConsumer {

    static final String CONSUMER = "waitlist";

    private final WaitlistService waitlistService;
    private final ProcessedEventRepository processedEventRepository;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public WaitlistEventConsumer(WaitlistService waitlistService,
                                 ProcessedEventRepository processedEventRepository,
                                 ObjectMapper objectMapper,
                                 PlatformTransactionManager transactionManager) {
        this.waitlistService = waitlistService;
        this.processedEventRepository = processedEventRepository;
        this.objectMapper = objectMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @KafkaListener(topics = EventTypes.TOPIC, groupId = "${waitlist.consumer-group:reservation-waitlist}")
    public void onEvent(String payload) throws Exception {
        JsonNode event = objectMapper.readTree(payload);
        String eventType = event.path("eventType").asText();
        if (!EventTypes.ROOM_FREED.contains(eventType)) {
            return;
        }
        UUID eventId = UUID.fromString(event.path("eventId").asText());
        String roomId = event.path("roomId").asText();
        LocalDate checkIn = LocalDate.parse(event.path("checkIn").asText());
        LocalDate checkOut = LocalDate.parse(event.path("checkOut").asText());

        transactionTemplate.executeWithoutResult(tx -> {
            if (processedEventRepository.markProcessed(CONSUMER + ":" + eventId) == 0) {
                log.info("Duplicate Kafka event {} ({}) ignored", eventId, eventType);
                return;
            }
            log.info("Kafka {} received: room {} freed {} -> {}, searching the waitlist", eventType, roomId, checkIn, checkOut);
            waitlistService.offerFreedSlot(roomId, checkIn, checkOut, eventId);
        });
    }
}
