package tn.hotel.reservation.events;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Relais outbox -> Kafka (livraison « au moins une fois »).
 * Les événements sont envoyés dans l'ordre de création ; au premier échec on s'arrête
 * pour préserver l'ordre, et on réessaie au passage suivant. Un événement peut donc être
 * livré deux fois (ex. crash entre l'envoi et le marquage) : les consommateurs dédupliquent
 * grâce à l'eventId.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxRelay {

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;

    @Scheduled(fixedDelayString = "${outbox.relay-interval-ms:500}")
    public void relay() {
        List<OutboxEventEntity> pending = outboxEventRepository.findPending(PageRequest.of(0, 100));
        for (OutboxEventEntity event : pending) {
            try {
                kafkaTemplate.send(event.getTopic(), event.getEventKey(), event.getPayload()).get(5, TimeUnit.SECONDS);
                event.setPublishedAt(LocalDateTime.now());
                event.setAttempts(event.getAttempts() + 1);
                event.setLastError(null);
                outboxEventRepository.save(event);
                log.debug("Published {} {} to {}", event.getEventType(), event.getId(), event.getTopic());
            } catch (Exception e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                event.setAttempts(event.getAttempts() + 1);
                String msg = e.getCause() != null ? e.getCause().getMessage() : e.getMessage();
                event.setLastError(msg == null ? e.getClass().getSimpleName() : msg.substring(0, Math.min(500, msg.length())));
                outboxEventRepository.save(event);
                log.warn("Kafka unavailable, {} event(s) kept in outbox (retry later): {}", pending.size(), event.getLastError());
                return;
            }
        }
    }
}
