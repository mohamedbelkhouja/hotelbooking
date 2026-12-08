package tn.hotel.room.pricing;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.List;

/**
 * Paramètres de la tarification dynamique (section « pricing » de application.yml).
 * Les valeurs par défaut ci-dessous sont celles utilisées si la configuration ne les surcharge pas.
 * Tous les ajustements sont exprimés en pourcentage du tarif catalogue et sont ADDITIONNÉS,
 * puis bornés par les garde-fous : le calcul reste lisible et vérifiable à la main.
 */
@Data
@ConfigurationProperties(prefix = "pricing")
public class PricingProperties {

    private Occupancy occupancy = new Occupancy();
    private CategoryDemand categoryDemand = new CategoryDemand();
    private Weekend weekend = new Weekend();
    private LeadTime leadTime = new LeadTime();
    private List<DatePeriod> seasons = new ArrayList<>(List.of(
            new DatePeriod("Haute saison (été)", "07-01", "08-31", 10),
            new DatePeriod("Basse saison", "11-01", "12-19", -5),
            new DatePeriod("Basse saison", "01-06", "03-15", -5)
    ));
    private List<DatePeriod> peakPeriods = new ArrayList<>(List.of(
            new DatePeriod("Fêtes de fin d'année", "12-20", "01-05", 8)
    ));
    private Guardrails guardrails = new Guardrails();

    /** Taux d'occupation de l'hôtel sur la période demandée. */
    @Data
    public static class Occupancy {
        /** En dessous : occupation faible. */
        private double lowThreshold = 0.40;
        /** À partir de : occupation élevée. Entre les deux : prix normal. */
        private double highThreshold = 0.75;
        private double lowAdjustmentPercent = -10;
        private double highAdjustmentPercent = 15;
    }

    /** Demande sur la catégorie de chambre (taux d'occupation de la catégorie). */
    @Data
    public static class CategoryDemand {
        private double highThreshold = 0.70;
        private double highAdjustmentPercent = 5;
    }

    /** Période de réservation : nuits de week-end (pondéré par leur part dans le séjour). */
    @Data
    public static class Weekend {
        private double adjustmentPercent = 5;
        private List<DayOfWeek> nights = new ArrayList<>(List.of(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY));
    }

    /** Nombre de jours restants avant l'arrivée. */
    @Data
    public static class LeadTime {
        /** Réservation anticipée : à partir de N jours avant l'arrivée. */
        private int earlyBirdDays = 60;
        private double earlyBirdAdjustmentPercent = -5;
        /** Dernière minute : au plus N jours avant l'arrivée. */
        private int lastMinuteDays = 3;
        private double lastMinuteAdjustmentPercent = 5;
    }

    /** Garde-fous : évitent les variations excessives. */
    @Data
    public static class Guardrails {
        private double minTotalAdjustmentPercent = -20;
        private double maxTotalAdjustmentPercent = 25;
    }

    /**
     * Période récurrente chaque année, bornes incluses, au format MM-dd.
     * Une période peut chevaucher le changement d'année (ex. 12-20 -> 01-05).
     */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DatePeriod {
        private String name;
        private String start;
        private String end;
        private double adjustmentPercent;
    }
}
