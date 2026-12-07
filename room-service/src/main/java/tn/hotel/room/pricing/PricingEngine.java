package tn.hotel.room.pricing;

import tn.hotel.room.pricing.PricingModel.Adjustment;
import tn.hotel.room.pricing.PricingModel.PricingInput;
import tn.hotel.room.pricing.PricingModel.Quote;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Algorithme de tarification dynamique, transparent et configurable.
 *
 * <ol>
 *   <li>Chaque facteur produit un ajustement en % du tarif catalogue, avec sa raison.</li>
 *   <li>Les ajustements sont additionnés (somme brute).</li>
 *   <li>La somme est bornée par les garde-fous (min / max) : pas de variation excessive.</li>
 *   <li>Prix ajusté = tarif catalogue x (1 + total / 100), arrondi au centime.</li>
 * </ol>
 * Facteurs : occupation de l'hôtel, demande sur la catégorie, saison, période de forte demande,
 * nuits de week-end (période de réservation) et délai avant l'arrivée.
 * Les facteurs liés aux dates sont pondérés par la part des nuits concernées.
 * Le moteur est déterministe : mêmes entrées, même prix.
 */
public class PricingEngine {

    private final PricingProperties props;

    public PricingEngine(PricingProperties props) {
        this.props = props;
    }

    public Quote quote(PricingInput in) {
        if (in.checkIn() == null || in.checkOut() == null || !in.checkOut().isAfter(in.checkIn())) {
            throw new IllegalArgumentException("checkOut must be strictly after checkIn");
        }
        if (in.basePricePerNight() == null || in.basePricePerNight().signum() <= 0) {
            throw new IllegalArgumentException("basePricePerNight must be positive");
        }

        long nights = ChronoUnit.DAYS.between(in.checkIn(), in.checkOut());
        List<Adjustment> adjustments = new ArrayList<>();

        occupancy(in, adjustments);
        categoryDemand(in, adjustments);
        datePeriods(in, nights, props.getSeasons(), "SAISON", adjustments);
        datePeriods(in, nights, props.getPeakPeriods(), "FORTE_DEMANDE", adjustments);
        weekend(in, nights, adjustments);
        leadTime(in, adjustments);

        double raw = round2(adjustments.stream().mapToDouble(Adjustment::percent).sum());
        PricingProperties.Guardrails g = props.getGuardrails();
        double total = Math.max(g.getMinTotalAdjustmentPercent(), Math.min(g.getMaxTotalAdjustmentPercent(), raw));
        boolean capped = Double.compare(total, raw) != 0;
        if (capped) {
            adjustments.add(new Adjustment("GARDE_FOU",
                    String.format(Locale.FRANCE, "Variation limitée à %s %% (somme brute %s %%) pour éviter les écarts excessifs",
                            signed(total), signed(raw)),
                    round2(total - raw)));
        }

        BigDecimal base = in.basePricePerNight().setScale(2, RoundingMode.HALF_UP);
        BigDecimal adjusted = base
                .multiply(BigDecimal.valueOf(100 + total))
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);

        return new Quote(base, adjusted, round2(total), raw, capped, List.copyOf(adjustments));
    }

    private void occupancy(PricingInput in, List<Adjustment> out) {
        PricingProperties.Occupancy o = props.getOccupancy();
        double rate = in.hotelOccupancyRate();
        String pct = percentOf(rate);
        if (rate < o.getLowThreshold()) {
            out.add(new Adjustment("OCCUPATION_FAIBLE",
                    "Occupation faible de l'hôtel sur la période (" + pct + ", seuil < " + percentOf(o.getLowThreshold()) + ")",
                    o.getLowAdjustmentPercent()));
        } else if (rate >= o.getHighThreshold()) {
            out.add(new Adjustment("OCCUPATION_ELEVEE",
                    "Occupation élevée de l'hôtel sur la période (" + pct + ", seuil ≥ " + percentOf(o.getHighThreshold()) + ")",
                    o.getHighAdjustmentPercent()));
        } else {
            // Toujours affiché : c'est le facteur principal, même quand il n'ajuste pas le prix
            out.add(new Adjustment("OCCUPATION_MOYENNE",
                    "Occupation moyenne de l'hôtel sur la période (" + pct + ") : prix normal", 0));
        }
    }

    private void categoryDemand(PricingInput in, List<Adjustment> out) {
        PricingProperties.CategoryDemand c = props.getCategoryDemand();
        if (in.categoryOccupancyRate() >= c.getHighThreshold()) {
            out.add(new Adjustment("DEMANDE_CATEGORIE",
                    "Forte demande sur la catégorie " + in.roomType() + " (" + percentOf(in.categoryOccupancyRate())
                            + " déjà réservée sur la période)",
                    c.getHighAdjustmentPercent()));
        }
    }

    /** Saisons ou périodes de forte demande : ajustement pondéré par le nombre de nuits concernées. */
    private void datePeriods(PricingInput in, long nights, List<PricingProperties.DatePeriod> periods,
                             String codePrefix, List<Adjustment> out) {
        if (periods == null || periods.isEmpty()) {
            return;
        }
        // nom de période -> [nombre de nuits, ajustement]
        Map<String, double[]> byName = new LinkedHashMap<>();
        for (LocalDate night = in.checkIn(); night.isBefore(in.checkOut()); night = night.plusDays(1)) {
            for (PricingProperties.DatePeriod p : periods) {
                if (contains(p, night)) {
                    byName.computeIfAbsent(p.getName(), k -> new double[]{0, p.getAdjustmentPercent()})[0]++;
                    break; // une seule période par nuit et par liste
                }
            }
        }
        byName.forEach((name, v) -> {
            double weighted = round2(v[1] * v[0] / nights);
            if (weighted != 0) {
                String code = codePrefix + "_" + normalize(name);
                out.add(new Adjustment(code,
                        String.format(Locale.FRANCE, "%s : %d/%d nuit(s) à %s %%", name, (int) v[0], nights, signed(v[1])),
                        weighted));
            }
        });
    }

    private void weekend(PricingInput in, long nights, List<Adjustment> out) {
        PricingProperties.Weekend w = props.getWeekend();
        long weekendNights = 0;
        for (LocalDate night = in.checkIn(); night.isBefore(in.checkOut()); night = night.plusDays(1)) {
            if (w.getNights().contains(night.getDayOfWeek())) {
                weekendNights++;
            }
        }
        double weighted = round2(w.getAdjustmentPercent() * weekendNights / nights);
        if (weekendNights > 0 && weighted != 0) {
            out.add(new Adjustment("WEEKEND",
                    String.format(Locale.FRANCE, "Nuits de week-end : %d/%d nuit(s) à %s %%", weekendNights, nights,
                            signed(w.getAdjustmentPercent())),
                    weighted));
        }
    }

    private void leadTime(PricingInput in, List<Adjustment> out) {
        PricingProperties.LeadTime l = props.getLeadTime();
        long days = ChronoUnit.DAYS.between(in.today(), in.checkIn());
        if (days >= l.getEarlyBirdDays()) {
            out.add(new Adjustment("RESERVATION_ANTICIPEE",
                    "Réservation anticipée : arrivée dans " + days + " jours (≥ " + l.getEarlyBirdDays() + ")",
                    l.getEarlyBirdAdjustmentPercent()));
        } else if (days >= 0 && days <= l.getLastMinuteDays()) {
            out.add(new Adjustment("DERNIERE_MINUTE",
                    "Réservation de dernière minute : arrivée dans " + days + " jour(s) (≤ " + l.getLastMinuteDays() + ")",
                    l.getLastMinuteAdjustmentPercent()));
        }
    }

    static boolean contains(PricingProperties.DatePeriod p, LocalDate date) {
        MonthDay d = MonthDay.from(date);
        MonthDay start = MonthDay.parse("--" + p.getStart());
        MonthDay end = MonthDay.parse("--" + p.getEnd());
        if (!start.isAfter(end)) {
            return !d.isBefore(start) && !d.isAfter(end);
        }
        // période à cheval sur deux années (ex. 12-20 -> 01-05)
        return !d.isBefore(start) || !d.isAfter(end);
    }

    private static String normalize(String name) {
        return java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replaceAll("[^A-Za-z0-9]+", "_")
                .replaceAll("^_|_$", "")
                .toUpperCase(Locale.ROOT);
    }

    private static String percentOf(double rate) {
        return Math.round(rate * 100) + " %";
    }

    private static String signed(double v) {
        String s = (v == Math.rint(v)) ? String.valueOf((long) v) : String.format(Locale.FRANCE, "%.2f", v);
        return v > 0 ? "+" + s : s;
    }

    static double round2(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
