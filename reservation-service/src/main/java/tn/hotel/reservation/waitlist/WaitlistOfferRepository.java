package tn.hotel.reservation.waitlist;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WaitlistOfferRepository extends JpaRepository<WaitlistOfferEntity, UUID> {

    /** Verrou exclusif : acceptation, refus et expiration ne peuvent pas se chevaucher. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM WaitlistOfferEntity o WHERE o.id = :id")
    Optional<WaitlistOfferEntity> findByIdForUpdate(@Param("id") UUID id);

    @Query("SELECT o.id FROM WaitlistOfferEntity o WHERE o.status = 'ENVOYEE' AND o.expiresAt < :now")
    List<UUID> findExpiredIds(@Param("now") LocalDateTime now);

    Optional<WaitlistOfferEntity> findFirstByEntryIdOrderByCreatedAtDesc(UUID entryId);

    Optional<WaitlistOfferEntity> findFirstByEntryIdAndStatus(UUID entryId, String status);
}
