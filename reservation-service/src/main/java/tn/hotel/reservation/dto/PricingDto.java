package tn.hotel.reservation.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** Détail transparent du prix : prix initial, prix ajusté et raisons de l'ajustement. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PricingDto {
    private Double basePricePerNight;
    private Double adjustedPricePerNight;
    private Double totalAdjustmentPercent;
    private Double rawAdjustmentPercent;
    /** true si les garde-fous ont limité la variation. */
    private Boolean capped;
    private List<PriceAdjustmentDto> adjustments;
    private String computedAt;
}
