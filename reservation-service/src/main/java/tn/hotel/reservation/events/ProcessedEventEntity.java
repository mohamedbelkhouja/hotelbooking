package tn.hotel.reservation.events;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** Trace des événements Kafka déjà traités par un consommateur (déduplication). */
@Entity
@Table(name = "processed_events")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class ProcessedEventEntity {

    @Id
    @Column(name = "event_key", length = 100)
    private String eventKey;

    @Column(name = "processed_at", nullable = false)
    private LocalDateTime processedAt;
}
