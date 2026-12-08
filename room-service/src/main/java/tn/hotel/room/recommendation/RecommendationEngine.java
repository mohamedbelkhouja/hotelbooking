package tn.hotel.room.recommendation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Moteur de recommandation : score pondéré et explicable.
 *
 * <p>Chaque critère renseigné donne une note entre 0 et 1, multipliée par son poids.
 * Score = 100 x (somme des points) / (somme des poids des critères renseignés).
 * Un critère non renseigné (ex. pas de vue préférée) n'est pas compté : il ne pénalise ni ne favorise.
 * La disponibilité et une capacité insuffisante sont des filtres éliminatoires.
 * En cas d'égalité, la chambre la moins chère passe devant.</p>
 */
public class RecommendationEngine {

    public static final String BUDGET = "BUDGET";
    public static final String CAPACITE = "CAPACITE";
    public static final String VUE = "VUE";
    public static final String ETAGE = "ETAGE";
    public static final String EQUIPEMENTS = "EQUIPEMENTS";
    public static final String HISTORIQUE = "HISTORIQUE";
    public static final String DISPONIBILITE = "DISPONIBILITE";

    private final RecommendationProperties props;

    public RecommendationEngine(RecommendationProperties props) {
        this.props = props;
    }

    /** Chambre candidate (déjà disponible sur la période), avec son prix ajusté. */
    public record Candidate(String id, String number, String type, int capacity, String view, int floor,
                            Set<String> amenities, double adjustedPricePerNight) {
    }

    /** Préférences exprimées par le client ; null / vide = non renseigné. */
    public record Preferences(Integer guests, Double budgetPerNight, String view, Integer floor,
                              Set<String> requiredAmenities, String roomType) {
    }

    /** Séjours précédents du client (chambres déjà occupées). */
    public record History(List<Candidate> pastRooms) {
        public static History empty() {
            return new History(List.of());
        }

        public boolean isEmpty() {
            return pastRooms == null || pastRooms.isEmpty();
        }
    }

    public record CriterionScore(String criterion, double weight, double points, boolean applicable,
                                 String explanation) {
    }

    public record Recommendation(Candidate room, int score, String summary, List<CriterionScore> details) {
    }

    public List<Recommendation> recommend(List<Candidate> available, Preferences prefs, History history, int limit) {
        int max = limit > 0 ? Math.min(limit, props.getMaxLimit()) : props.getDefaultLimit();
        return available.stream()
                .filter(c -> prefs.roomType() == null || prefs.roomType().isBlank()
                        || c.type().equalsIgnoreCase(prefs.roomType()))
                .filter(c -> prefs.guests() == null || prefs.guests() <= 0 || c.capacity() >= prefs.guests())
                .map(c -> score(c, prefs, history))
                .sorted(Comparator.comparingInt(Recommendation::score).reversed()
                        .thenComparingDouble(r -> r.room().adjustedPricePerNight()))
                .limit(max)
                .toList();
    }

    Recommendation score(Candidate c, Preferences p, History h) {
        RecommendationProperties.Weights w = props.getWeights();
        List<CriterionScore> details = new ArrayList<>();
        details.add(budget(c, p, w.getBudget()));
        details.add(capacity(c, p, w.getCapacity()));
        details.add(view(c, p, w.getView()));
        details.add(floor(c, p, w.getFloor()));
        details.add(amenities(c, p, w.getAmenities()));
        details.add(history(c, h, w.getHistory()));
        details.add(new CriterionScore(DISPONIBILITE, 0, 0, false,
                "Disponible sur toute la période (filtre éliminatoire)"));

        double applicableWeight = details.stream().filter(CriterionScore::applicable).mapToDouble(CriterionScore::weight).sum();
        double points = details.stream().filter(CriterionScore::applicable).mapToDouble(CriterionScore::points).sum();
        int score = applicableWeight == 0 ? 100 : (int) Math.round(100 * points / applicableWeight);

        return new Recommendation(c, score, summary(c, details, applicableWeight == 0), details);
    }

    private CriterionScore budget(Candidate c, Preferences p, double weight) {
        if (p.budgetPerNight() == null || p.budgetPerNight() <= 0) {
            return notSpecified(BUDGET, weight, "Budget non renseigné");
        }
        double price = c.adjustedPricePerNight();
        double budget = p.budgetPerNight();
        if (price <= budget) {
            return new CriterionScore(BUDGET, weight, weight, true,
                    String.format(Locale.FRANCE, "Dans le budget : %.2f €/nuit ≤ %.2f €", price, budget));
        }
        double overPercent = (price - budget) / budget * 100;
        double s = Math.max(0, 1 - overPercent / props.getBudgetTolerancePercent());
        return new CriterionScore(BUDGET, weight, round(weight * s), true,
                String.format(Locale.FRANCE, "Dépasse le budget de %.0f %% (%.2f € pour %.2f €)", overPercent, price, budget));
    }

    private CriterionScore capacity(Candidate c, Preferences p, double weight) {
        if (p.guests() == null || p.guests() <= 0) {
            return notSpecified(CAPACITE, weight, "Nombre de personnes non renseigné (capacité " + c.capacity() + ")");
        }
        int extra = c.capacity() - p.guests();
        if (extra == 0) {
            return new CriterionScore(CAPACITE, weight, weight, true,
                    "Capacité idéale : " + c.capacity() + " personne(s) pour " + p.guests());
        }
        double s = extra == 1 ? 0.85 : 0.6;
        return new CriterionScore(CAPACITE, weight, round(weight * s), true,
                "Capacité de " + c.capacity() + " pour " + p.guests() + " personne(s) : "
                        + (extra == 1 ? "une place en plus" : "chambre surdimensionnée"));
    }

    private CriterionScore view(Candidate c, Preferences p, double weight) {
        if (p.view() == null || p.view().isBlank()) {
            return notSpecified(VUE, weight, "Vue non renseignée (vue " + label(c.view()) + ")");
        }
        boolean match = c.view().equalsIgnoreCase(p.view());
        return new CriterionScore(VUE, weight, match ? weight : 0, true,
                match ? "Vue " + label(c.view()) + " comme demandé"
                        : "Vue " + label(c.view()) + " au lieu de " + label(p.view()));
    }

    private CriterionScore floor(Candidate c, Preferences p, double weight) {
        if (p.floor() == null || p.floor() <= 0) {
            return notSpecified(ETAGE, weight, "Étage non renseigné (étage " + c.floor() + ")");
        }
        int diff = Math.abs(c.floor() - p.floor());
        double s = Math.max(0, 1 - 0.35 * diff);
        return new CriterionScore(ETAGE, weight, round(weight * s), true,
                diff == 0 ? "Étage " + c.floor() + " comme demandé"
                        : "Étage " + c.floor() + " (" + diff + " niveau(x) d'écart avec l'étage " + p.floor() + ")");
    }

    private CriterionScore amenities(Candidate c, Preferences p, double weight) {
        if (p.requiredAmenities() == null || p.requiredAmenities().isEmpty()) {
            return notSpecified(EQUIPEMENTS, weight, "Aucun équipement demandé");
        }
        Set<String> wanted = p.requiredAmenities().stream().map(a -> a.toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
        List<String> missing = wanted.stream().filter(a -> !c.amenities().contains(a)).sorted().toList();
        double s = (double) (wanted.size() - missing.size()) / wanted.size();
        String expl = missing.isEmpty()
                ? "Tous les équipements demandés : " + String.join(", ", wanted.stream().sorted().toList())
                : (wanted.size() - missing.size()) + "/" + wanted.size() + " équipements, manque : " + String.join(", ", missing);
        return new CriterionScore(EQUIPEMENTS, weight, round(weight * s), true, expl);
    }

    /**
     * Similarité avec les séjours précédents : type (50 %), vue (30 %), étage (20 %),
     * chaque part étant la fréquence observée dans l'historique.
     */
    private CriterionScore history(Candidate c, History h, double weight) {
        if (h == null || h.isEmpty()) {
            return notSpecified(HISTORIQUE, weight, "Pas d'historique de séjour");
        }
        List<Candidate> past = h.pastRooms();
        double n = past.size();
        double typeShare = past.stream().filter(r -> r.type().equalsIgnoreCase(c.type())).count() / n;
        double viewShare = past.stream().filter(r -> r.view().equalsIgnoreCase(c.view())).count() / n;
        double avgFloor = past.stream().mapToInt(Candidate::floor).average().orElse(c.floor());
        double floorCloseness = Math.max(0, 1 - 0.35 * Math.abs(c.floor() - avgFloor));
        double s = 0.5 * typeShare + 0.3 * viewShare + 0.2 * floorCloseness;

        List<String> parts = new ArrayList<>();
        if (typeShare > 0) {
            parts.add(String.format(Locale.FRANCE, "%s choisi(e) %d fois", c.type(), Math.round(typeShare * n)));
        }
        if (viewShare > 0) {
            parts.add(String.format(Locale.FRANCE, "vue %s %d fois", label(c.view()), Math.round(viewShare * n)));
        }
        String expl;
        if (parts.isEmpty()) {
            expl = "Différente de vos " + (int) n + " séjour(s) précédent(s)";
        } else if (s >= 0.5) {
            expl = "Proche de vos séjours précédents : " + String.join(", ", parts) + " sur " + (int) n;
        } else {
            // score faible : le texte ne doit pas présenter comme un atout une similitude partielle
            expl = (typeShare == 0
                    ? String.format(Locale.FRANCE, "Catégorie %s jamais choisie lors de vos %d séjour(s)", c.type(), (int) n)
                    : "Peu semblable à vos séjours précédents")
                    + " ; seule similitude : " + String.join(", ", parts) + " sur " + (int) n;
        }
        return new CriterionScore(HISTORIQUE, weight, round(weight * s), true, expl);
    }

    /** Profil déduit de l'historique (affiché avec les résultats). */
    public String profileSummary(History h) {
        if (h == null || h.isEmpty()) {
            return "Aucun séjour précédent : recommandation basée sur les préférences saisies.";
        }
        Function<Function<Candidate, String>, String> top = f -> h.pastRooms().stream()
                .collect(Collectors.groupingBy(f, Collectors.counting()))
                .entrySet().stream().max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey).orElse("?");
        return String.format(Locale.FRANCE, "%d séjour(s) précédent(s) : catégorie préférée %s, vue préférée %s",
                h.pastRooms().size(), top.apply(Candidate::type), label(top.apply(Candidate::view)));
    }

    private static String summary(Candidate c, List<CriterionScore> details, boolean noPreference) {
        if (noPreference) {
            return "Aucune préférence renseignée : chambres classées par prix ajusté ("
                    + String.format(Locale.FRANCE, "%.2f €/nuit", c.adjustedPricePerNight()) + ")";
        }
        List<String> strengths = details.stream()
                .filter(d -> d.applicable() && d.weight() > 0 && d.points() / d.weight() >= 0.8)
                .map(CriterionScore::explanation).toList();
        List<String> weaknesses = details.stream()
                .filter(d -> d.applicable() && d.weight() > 0 && d.points() / d.weight() < 0.5)
                .map(CriterionScore::explanation).toList();
        StringBuilder sb = new StringBuilder();
        sb.append(strengths.isEmpty() ? "Correspondance partielle" : "Recommandée : " + String.join(" ; ", strengths));
        if (!weaknesses.isEmpty()) {
            sb.append(". Points faibles : ").append(String.join(" ; ", weaknesses));
        }
        return sb.toString();
    }

    private static CriterionScore notSpecified(String criterion, double weight, String explanation) {
        return new CriterionScore(criterion, weight, 0, false, explanation + " : non pris en compte");
    }

    private static String label(String view) {
        return view == null ? "?" : view.toLowerCase(Locale.FRANCE);
    }

    private static double round(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
