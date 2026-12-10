package tn.hotel.room.pricing;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tn.hotel.room.pricing.PricingModel.Adjustment;
import tn.hotel.room.pricing.PricingModel.PricingInput;
import tn.hotel.room.pricing.PricingModel.Quote;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests unitaires de l'algorithme de tarification dynamique (sans Spring ni base de données).
 * Période « neutre » utilisée par défaut : nuits du mardi 13 et mercredi 14 avril 2027
 * (hors saison, hors week-end), réservation 14 jours à l'avance.
 */
class PricingEngineTest {

    private static final BigDecimal BASE = new BigDecimal("100.00");
    private static final LocalDate NEUTRAL_IN = LocalDate.of(2027, 4, 13);   // mardi
    private static final LocalDate NEUTRAL_OUT = LocalDate.of(2027, 4, 15);  // 2 nuits
    private static final LocalDate TODAY = LocalDate.of(2027, 3, 30);        // J-14

    private final PricingEngine engine = new PricingEngine(new PricingProperties());

    private static PricingInput input(LocalDate in, LocalDate out, LocalDate today, double hotel, double category) {
        return new PricingInput(BASE, "DOUBLE", in, out, today, hotel, category);
    }

    private static double percent(Quote q, String codePrefix) {
        return q.adjustments().stream()
                .filter(a -> a.code().startsWith(codePrefix))
                .mapToDouble(Adjustment::percent).sum();
    }

    @Test
    @DisplayName("Occupation moyenne, période neutre : prix normal, raison affichée")
    void mediumOccupancyKeepsBasePrice() {
        Quote q = engine.quote(input(NEUTRAL_IN, NEUTRAL_OUT, TODAY, 0.50, 0.50));

        assertThat(q.adjustedPricePerNight()).isEqualByComparingTo("100.00");
        assertThat(q.basePricePerNight()).isEqualByComparingTo("100.00");
        assertThat(q.totalAdjustmentPercent()).isZero();
        assertThat(q.capped()).isFalse();
        assertThat(q.adjustments()).extracting(Adjustment::code).containsExactly("OCCUPATION_MOYENNE");
        assertThat(q.adjustments().get(0).label()).contains("50 %").contains("prix normal");
    }

    @Test
    @DisplayName("Occupation faible : réduction de 10 %")
    void lowOccupancyGivesDiscount() {
        Quote q = engine.quote(input(NEUTRAL_IN, NEUTRAL_OUT, TODAY, 0.20, 0.20));

        assertThat(q.adjustedPricePerNight()).isEqualByComparingTo("90.00");
        assertThat(percent(q, "OCCUPATION_FAIBLE")).isEqualTo(-10);
    }

    @Test
    @DisplayName("Occupation élevée : augmentation de 15 %")
    void highOccupancyGivesIncrease() {
        Quote q = engine.quote(input(NEUTRAL_IN, NEUTRAL_OUT, TODAY, 0.80, 0.50));

        assertThat(q.adjustedPricePerNight()).isEqualByComparingTo("115.00");
        assertThat(percent(q, "OCCUPATION_ELEVEE")).isEqualTo(15);
    }

    @Test
    @DisplayName("Les seuils d'occupation sont inclusifs côté « élevée »")
    void highThresholdIsInclusive() {
        Quote q = engine.quote(input(NEUTRAL_IN, NEUTRAL_OUT, TODAY, 0.75, 0.0));
        assertThat(percent(q, "OCCUPATION_ELEVEE")).isEqualTo(15);
    }

    @Test
    @DisplayName("Forte demande sur la catégorie : +5 %")
    void categoryDemand() {
        Quote q = engine.quote(input(NEUTRAL_IN, NEUTRAL_OUT, TODAY, 0.50, 0.80));

        assertThat(percent(q, "DEMANDE_CATEGORIE")).isEqualTo(5);
        assertThat(q.adjustedPricePerNight()).isEqualByComparingTo("105.00");
    }

    @Test
    @DisplayName("Saison pondérée par nuit : 1 nuit d'été sur 2 = +5 %")
    void seasonIsWeightedByNights() {
        LocalDate in = LocalDate.of(2027, 6, 30);   // mercredi 30 juin (hors saison) + jeudi 1er juillet (été)
        Quote q = engine.quote(input(in, in.plusDays(2), LocalDate.of(2027, 6, 1), 0.50, 0.0));

        assertThat(percent(q, "SAISON_")).isEqualTo(5);
        assertThat(q.adjustments()).anySatisfy(a -> assertThat(a.label()).contains("1/2 nuit"));
    }

    @Test
    @DisplayName("Nuits de week-end : vendredi + samedi = +5 %, jeudi + vendredi = +2,5 %")
    void weekendShare() {
        Quote fullWeekend = engine.quote(input(LocalDate.of(2027, 4, 16), LocalDate.of(2027, 4, 18), TODAY, 0.5, 0));
        Quote halfWeekend = engine.quote(input(LocalDate.of(2027, 4, 15), LocalDate.of(2027, 4, 17), TODAY, 0.5, 0));

        assertThat(percent(fullWeekend, "WEEKEND")).isEqualTo(5);
        assertThat(percent(halfWeekend, "WEEKEND")).isEqualTo(2.5);
        assertThat(halfWeekend.adjustedPricePerNight()).isEqualByComparingTo("102.50");
    }

    @Test
    @DisplayName("Délai avant l'arrivée : anticipée -5 %, dernière minute +5 %")
    void leadTime() {
        Quote early = engine.quote(input(NEUTRAL_IN, NEUTRAL_OUT, LocalDate.of(2027, 1, 1), 0.5, 0));
        Quote lastMinute = engine.quote(input(NEUTRAL_IN, NEUTRAL_OUT, LocalDate.of(2027, 4, 12), 0.5, 0));

        assertThat(percent(early, "RESERVATION_ANTICIPEE")).isEqualTo(-5);
        assertThat(percent(lastMinute, "DERNIERE_MINUTE")).isEqualTo(5);
    }

    @Test
    @DisplayName("Période de forte demande à cheval sur l'année (fêtes) : ajustement supplémentaire")
    void peakPeriodAcrossNewYear() {
        // nuits du jeudi 30 et vendredi 31 décembre 2027 : fêtes (+8) et 1 nuit de week-end sur 2 (+2,5)
        Quote q = engine.quote(input(LocalDate.of(2027, 12, 30), LocalDate.of(2028, 1, 1),
                LocalDate.of(2027, 12, 1), 0.5, 0));

        assertThat(percent(q, "FORTE_DEMANDE_")).isEqualTo(8);
        assertThat(percent(q, "WEEKEND")).isEqualTo(2.5);
        assertThat(q.totalAdjustmentPercent()).isEqualTo(10.5);
        assertThat(q.adjustedPricePerNight()).isEqualByComparingTo("110.50");
    }

    @Test
    @DisplayName("Garde-fou : la hausse cumulée est plafonnée à +25 %")
    void increaseIsCapped() {
        // occupation 15 + catégorie 5 + été 10 + week-end 5 + dernière minute 5 = 40 % brut
        LocalDate friday = LocalDate.of(2027, 7, 16);
        Quote q = engine.quote(input(friday, friday.plusDays(2), friday.minusDays(1), 0.90, 0.90));

        assertThat(q.rawAdjustmentPercent()).isEqualTo(40);
        assertThat(q.totalAdjustmentPercent()).isEqualTo(25);
        assertThat(q.capped()).isTrue();
        assertThat(q.adjustedPricePerNight()).isEqualByComparingTo("125.00");
        assertThat(q.adjustments()).anySatisfy(a -> {
            assertThat(a.code()).isEqualTo("GARDE_FOU");
            assertThat(a.percent()).isEqualTo(-15);
        });
        // la somme des lignes affichées redonne toujours le total appliqué
        assertThat(q.adjustments().stream().mapToDouble(Adjustment::percent).sum()).isEqualTo(25);
    }

    @Test
    @DisplayName("Garde-fou : la baisse cumulée est plancher (configurable)")
    void decreaseIsFloored() {
        PricingProperties props = new PricingProperties();
        props.getGuardrails().setMinTotalAdjustmentPercent(-15);
        // occupation faible -10 + basse saison -5 + anticipée -5 = -20 % brut
        LocalDate in = LocalDate.of(2027, 2, 9);
        Quote q = new PricingEngine(props).quote(input(in, in.plusDays(2), LocalDate.of(2026, 11, 1), 0.10, 0));

        assertThat(q.rawAdjustmentPercent()).isEqualTo(-20);
        assertThat(q.totalAdjustmentPercent()).isEqualTo(-15);
        assertThat(q.adjustedPricePerNight()).isEqualByComparingTo("85.00");
    }

    @Test
    @DisplayName("Paramètres configurables : le pourcentage d'occupation élevée est pris de la configuration")
    void configurable() {
        PricingProperties props = new PricingProperties();
        props.getOccupancy().setHighAdjustmentPercent(20);
        Quote q = new PricingEngine(props).quote(input(NEUTRAL_IN, NEUTRAL_OUT, TODAY, 0.80, 0));

        assertThat(q.adjustedPricePerNight()).isEqualByComparingTo("120.00");
    }

    @Test
    @DisplayName("Déterministe : mêmes entrées, même prix")
    void deterministic() {
        PricingInput in = input(NEUTRAL_IN, NEUTRAL_OUT, TODAY, 0.8, 0.8);
        assertThat(engine.quote(in)).isEqualTo(engine.quote(in));
    }

    @Test
    @DisplayName("Dates invalides refusées")
    void invalidDates() {
        assertThatThrownBy(() -> engine.quote(input(NEUTRAL_IN, NEUTRAL_IN, TODAY, 0.5, 0)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
