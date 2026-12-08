package tn.hotel.reservation.waitlist;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface WaitlistEntryRepository extends JpaRepository<WaitlistEntryEntity, UUID> {

    /** Inscriptions en attente dont la période chevauche [from, to[. */
    @Query("""
        SELECT e FROM WaitlistEntryEntity e
        WHERE e.status = 'EN_ATTENTE' AND e.checkIn < :to AND e.checkOut > :from
    """)
    List<WaitlistEntryEntity> findWaitingOverlapping(@Param("from") LocalDate from, @Param("to") LocalDate to);

    List<WaitlistEntryEntity> findByStatusIn(Collection<String> statuses);

    List<WaitlistEntryEntity> findByClientIdOrderByCreatedAtDesc(UUID clientId);

    /** Requête explicite : en nom dérivé, « CheckIn » serait lu comme la propriété « check » + opérateur In. */
    @Query("""
        SELECT COUNT(e) > 0 FROM WaitlistEntryEntity e
        WHERE e.clientId = :clientId AND e.checkIn = :checkIn AND e.checkOut = :checkOut
          AND e.status IN :statuses
    """)
    boolean existsActiveForStay(@Param("clientId") UUID clientId, @Param("checkIn") LocalDate checkIn,
                                @Param("checkOut") LocalDate checkOut, @Param("statuses") Collection<String> statuses);
}
