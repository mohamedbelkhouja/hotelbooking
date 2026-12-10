package tn.hotel.room.pricing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Types de données de la tarification dynamique (indépendants de Spring et de la base). */
public final class PricingModel {

    private PricingModel() {
    }

    /**
     * Entrées du calcul.
     *
     * @param hotelOccupancyRate    nuits-chambres bloquées / nuits-chambres totales sur la période (0..1)
     * @param categoryOccupancyRate même ratio restreint à la catégorie de la chambre (0..1)
     */
    public record PricingInput(
            BigDecimal basePricePerNight,
            String roomType,
            LocalDate checkIn,
            LocalDate checkOut,
            LocalDate today,
            double hotelOccupancyRate,
            double categoryOccupancyRate) {
    }

    /** Un ajustement appliqué, avec sa raison. */
    public record Adjustment(String code, String label, double percent) {
    }

    /** Résultat : prix initial, prix ajusté, raisons. */
    public record Quote(
            BigDecimal basePricePerNight,
            BigDecimal adjustedPricePerNight,
            double totalAdjustmentPercent,
            double rawAdjustmentPercent,
            boolean capped,
            List<Adjustment> adjustments) {
    }
}
