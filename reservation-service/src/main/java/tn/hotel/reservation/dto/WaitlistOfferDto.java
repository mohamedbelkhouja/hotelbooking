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
public class WaitlistOfferDto {
    private UUID id;
    private UUID entryId;
    private String roomId;
    private LocalDate checkIn;
    private LocalDate checkOut;
    private Double basePricePerNight;
    private Double pricePerNight;
    private Double totalPrice;
    private PricingDto pricing;
    private String status;
    private LocalDateTime expiresAt;
    private Long secondsRemaining;
    private LocalDateTime createdAt;
    private LocalDateTime respondedAt;
    private String acceptUrl;
    private String declineUrl;
}
