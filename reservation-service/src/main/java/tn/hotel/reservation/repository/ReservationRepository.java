package tn.hotel.reservation.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Repository;
import tn.hotel.reservation.entity.ReservationEntity;

import java.util.List;
import java.util.UUID;

@Repository
public interface ReservationRepository extends JpaRepository<ReservationEntity, UUID> {
    List<ReservationEntity> findByClientId(UUID clientId);
    List<ReservationEntity> findByClientIdAndStatus(UUID clientId, String status);
    List<ReservationEntity> findByStatusAndInvoiceStatus(String status, String invoiceStatus);
    long countByClientIdAndStatus(UUID clientId, String status);

    /** Met à jour uniquement le statut de facture (n'écrase pas une annulation concurrente). */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ReservationEntity r SET r.invoiceStatus = :newStatus WHERE r.id = :id AND r.invoiceStatus = :expectedStatus")
    int updateInvoiceStatus(@Param("id") UUID id,
                            @Param("expectedStatus") String expectedStatus,
                            @Param("newStatus") String newStatus);
}
