package tn.hotel.reservation.events;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProcessedEventRepository extends JpaRepository<ProcessedEventEntity, String> {

    /**
     * Marque l'événement comme traité. Renvoie 0 s'il l'était déjà (doublon Kafka) :
     * l'insertion atomique ON CONFLICT DO NOTHING rend la vérification sûre même en concurrence.
     * À appeler dans la transaction du traitement : en cas d'échec, la marque est annulée et
     * l'événement sera retraité.
     */
    @Modifying
    @Query(value = "INSERT INTO processed_events (event_key, processed_at) VALUES (:key, now()) ON CONFLICT DO NOTHING",
            nativeQuery = true)
    int markProcessed(@Param("key") String eventKey);
}
