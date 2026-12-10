package tn.hotel.reservation.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WaitlistEntryDto {
    private UUID id;
    private UUID clientId;
    private String roomType;
    private Integer minCapacity;
    private LocalDate checkIn;
    private LocalDate checkOut;
    private String contactEmail;
    private String contactPhone;
    private String status;
    private String loyaltyTier;
    /** Rang de priorité parmi les inscriptions en attente (1 = prioritaire), null si plus en attente. */
    private Integer priorityRank;
    private String priorityRule;
    private LocalDateTime createdAt;
    private WaitlistOfferDto currentOffer;
}
