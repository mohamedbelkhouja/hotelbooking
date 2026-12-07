package tn.hotel.reservation.events;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tn.hotel.reservation.entity.ReservationEntity;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Publication d'événements métier via l'outbox transactionnelle :
 * l'événement est écrit en base dans la MÊME transaction que le changement métier,
 * puis {@link OutboxRelay} le publie sur Kafka. Si Kafka est indisponible, rien n'est perdu ;
 * si la transaction échoue, aucun événement fantôme n'est publié.
 */
@Component
@RequiredArgsConstructor
public class EventPublisher {

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID publish(String eventType, String key, Map<String, Object> data) {
        UUID eventId = UUID.randomUUID();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", eventId.toString());
        payload.put("eventType", eventType);
        payload.put("occurredAt", OffsetDateTime.now().toString());
        payload.put("source", "reservation-service");
        payload.putAll(data);
        try {
            outboxEventRepository.save(OutboxEventEntity.builder()
                    .id(eventId)
                    .topic(EventTypes.TOPIC)
                    .eventKey(key != null ? key : eventId.toString())
                    .eventType(eventType)
                    .payload(objectMapper.writeValueAsString(payload))
                    .createdAt(LocalDateTime.now())
                    .attempts(0)
                    .build());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize event " + eventType, e);
        }
        return eventId;
    }

    /** Données communes d'un événement de réservation. La clé Kafka est la chambre (ordre conservé par chambre). */
    public UUID publishReservation(String eventType, ReservationEntity r) {
        return publish(eventType, r.getRoomId(), reservationData(r));
    }

    public static Map<String, Object> reservationData(ReservationEntity r) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reservationId", r.getId().toString());
        data.put("clientId", r.getClientId().toString());
        data.put("roomId", r.getRoomId());
        data.put("checkIn", r.getCheckIn().toString());
        data.put("checkOut", r.getCheckOut().toString());
        data.put("status", r.getStatus());
        data.put("invoiceStatus", r.getInvoiceStatus());
        data.put("pricePerNight", r.getPricePerNight());
        data.put("totalPrice", r.getTotalPrice());
        return data;
    }
}
