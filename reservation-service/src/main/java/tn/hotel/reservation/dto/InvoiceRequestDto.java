package tn.hotel.reservation.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.UUID;

/** État d'une demande de facturation (renvoyé tant que la facture n'est pas réellement émise). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InvoiceRequestDto {
    private UUID reservationId;
    private InvoiceStatus status;
    private Integer attempts;
    private String lastError;
    private LocalDateTime nextAttemptAt;
    private String invoiceId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private String message;
}
