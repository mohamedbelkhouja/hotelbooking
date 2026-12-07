package tn.hotel.reservation.invoicing;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Demande de facturation, enregistrée à la confirmation AVANT tout appel SOAP :
 * elle ne peut pas être perdue, même si billing-service est en panne.
 */
@Entity
@Table(name = "invoice_requests")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class InvoiceRequestEntity {

    @Id
    @Column(name = "reservation_id")
    private UUID reservationId;

    @Column(name = "client_id", nullable = false)
    private UUID clientId;

    @Column(nullable = false)
    private int nights;

    @Column(name = "price_per_night", nullable = false, precision = 10, scale = 2)
    private BigDecimal pricePerNight;

    /** EN_ATTENTE (PENDING) tant que billing-service n'a pas réellement émis la facture, puis EMISE. */
    @Column(nullable = false, length = 20)
    private String status;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "next_attempt_at", nullable = false)
    private LocalDateTime nextAttemptAt;

    @Column(name = "invoice_id", length = 64)
    private String invoiceId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
