package tn.hotel.reservation.invoicing;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public interface InvoiceRequestRepository extends JpaRepository<InvoiceRequestEntity, UUID> {

    @Query("SELECT r FROM InvoiceRequestEntity r WHERE r.status = 'EN_ATTENTE' AND r.nextAttemptAt <= :now ORDER BY r.nextAttemptAt")
    List<InvoiceRequestEntity> findDue(@Param("now") LocalDateTime now, Pageable pageable);

    List<InvoiceRequestEntity> findByStatusOrderByCreatedAtAsc(String status);

    /**
     * Réserve la demande pour une tentative (bail) : une seule tentative à la fois par demande,
     * même si la confirmation et la tâche de reprise s'exécutent en même temps.
     */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        UPDATE InvoiceRequestEntity r SET r.nextAttemptAt = :leaseUntil
        WHERE r.reservationId = :id AND r.status = 'EN_ATTENTE' AND r.nextAttemptAt <= :now
    """)
    int claim(@Param("id") UUID id, @Param("now") LocalDateTime now, @Param("leaseUntil") LocalDateTime leaseUntil);
}
