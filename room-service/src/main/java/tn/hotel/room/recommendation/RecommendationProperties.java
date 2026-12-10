package tn.hotel.room.recommendation;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Poids du scoring de recommandation (section « recommendation » de application.yml). */
@Data
@ConfigurationProperties(prefix = "recommendation")
public class RecommendationProperties {

    private Weights weights = new Weights();
    /** Au-delà de ce dépassement du budget (en %), le critère budget vaut 0. */
    private double budgetTolerancePercent = 30;
    private int defaultLimit = 5;
    private int maxLimit = 20;

    @Data
    public static class Weights {
        private double budget = 30;
        private double capacity = 20;
        private double view = 15;
        private double floor = 10;
        private double amenities = 15;
        private double history = 10;
    }
}
