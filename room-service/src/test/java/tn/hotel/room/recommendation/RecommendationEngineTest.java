package tn.hotel.room.recommendation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tn.hotel.room.recommendation.RecommendationEngine.Candidate;
import tn.hotel.room.recommendation.RecommendationEngine.CriterionScore;
import tn.hotel.room.recommendation.RecommendationEngine.History;
import tn.hotel.room.recommendation.RecommendationEngine.Preferences;
import tn.hotel.room.recommendation.RecommendationEngine.Recommendation;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RecommendationEngineTest {

    private final RecommendationEngine engine = new RecommendationEngine(new RecommendationProperties());

    private static final Candidate SIMPLE_JARDIN = new Candidate("r-101", "101", "SIMPLE", 1, "JARDIN", 1,
            Set.of("WIFI", "CLIM"), 80);
    private static final Candidate DOUBLE_MER = new Candidate("r-201", "201", "DOUBLE", 2, "MER", 2,
            Set.of("WIFI", "CLIM", "TV", "BALCON"), 135);
    private static final Candidate DOUBLE_PISCINE = new Candidate("r-202", "202", "DOUBLE", 2, "PISCINE", 2,
            Set.of("WIFI", "CLIM", "TV", "MINIBAR"), 140);
    private static final Candidate SUITE_MER = new Candidate("r-301", "301", "SUITE", 4, "MER", 3,
            Set.of("WIFI", "CLIM", "TV", "BALCON", "MINIBAR", "JACUZZI"), 250);

    private static final List<Candidate> ALL = List.of(SIMPLE_JARDIN, DOUBLE_MER, DOUBLE_PISCINE, SUITE_MER);

    private static Preferences prefs(Integer guests, Double budget, String view, Integer floor, Set<String> amenities) {
        return new Preferences(guests, budget, view, floor, amenities, null);
    }

    private static CriterionScore detail(Recommendation r, String criterion) {
        return r.details().stream().filter(d -> d.criterion().equals(criterion)).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("Classement pondéré : la chambre qui coche tous les critères arrive en tête avec 100/100")
    void bestMatchFirst() {
        List<Recommendation> recs = engine.recommend(ALL,
                prefs(2, 150.0, "MER", 2, Set.of("BALCON", "TV")), History.empty(), 5);

        assertThat(recs.get(0).room().id()).isEqualTo("r-201");
        assertThat(recs.get(0).score()).isEqualTo(100);
        assertThat(recs).isSortedAccordingTo((a, b) -> Integer.compare(b.score(), a.score()));
        assertThat(recs.get(0).summary()).contains("Dans le budget").contains("Vue mer");
    }

    @Test
    @DisplayName("Capacité insuffisante : chambre éliminée")
    void capacityFilter() {
        List<Recommendation> recs = engine.recommend(ALL, prefs(3, null, null, null, Set.of()), History.empty(), 10);

        assertThat(recs).extracting(r -> r.room().id()).containsExactly("r-301");
    }

    @Test
    @DisplayName("Budget : dépassement de 15 % avec une tolérance de 30 % = moitié des points")
    void budgetPartialScore() {
        Candidate c = new Candidate("x", "x", "DOUBLE", 2, "MER", 2, Set.of(), 115);
        Recommendation r = engine.score(c, prefs(null, 100.0, null, null, Set.of()), History.empty());

        CriterionScore budget = detail(r, RecommendationEngine.BUDGET);
        assertThat(budget.points()).isEqualTo(15.0);   // 30 x 0,5
        assertThat(budget.explanation()).contains("Dépasse le budget de 15 %");
        assertThat(r.score()).isEqualTo(50);
    }

    @Test
    @DisplayName("Critères non renseignés : ni bonus ni pénalité (score renormalisé)")
    void onlySpecifiedCriteriaCount() {
        Recommendation mer = engine.score(DOUBLE_MER, prefs(null, null, "MER", null, Set.of()), History.empty());
        Recommendation piscine = engine.score(DOUBLE_PISCINE, prefs(null, null, "MER", null, Set.of()), History.empty());

        assertThat(mer.score()).isEqualTo(100);
        assertThat(piscine.score()).isZero();
        assertThat(detail(mer, RecommendationEngine.BUDGET).applicable()).isFalse();
        assertThat(detail(piscine, RecommendationEngine.VUE).explanation()).contains("piscine au lieu de mer");
    }

    @Test
    @DisplayName("Sans aucune préférence : toutes à 100, classées par prix croissant")
    void noPreferencesSortedByPrice() {
        List<Recommendation> recs = engine.recommend(ALL, prefs(null, null, null, null, Set.of()), History.empty(), 10);

        assertThat(recs).allSatisfy(r -> assertThat(r.score()).isEqualTo(100));
        assertThat(recs).extracting(r -> r.room().id()).containsExactly("r-101", "r-201", "r-202", "r-301");
    }

    @Test
    @DisplayName("Équipements : score proportionnel et équipements manquants expliqués")
    void amenities() {
        Recommendation r = engine.score(DOUBLE_PISCINE, prefs(null, null, null, null, Set.of("BALCON", "TV")), History.empty());

        CriterionScore a = detail(r, RecommendationEngine.EQUIPEMENTS);
        assertThat(a.points()).isEqualTo(7.5);
        assertThat(a.explanation()).contains("1/2").contains("BALCON");
    }

    @Test
    @DisplayName("Historique : les séjours précédents en suite vue mer favorisent la suite vue mer")
    void historyFavoursSimilarRooms() {
        History h = new History(List.of(SUITE_MER, SUITE_MER));
        List<Recommendation> recs = engine.recommend(ALL, prefs(2, null, null, null, Set.of()), h, 5);

        Recommendation suite = recs.stream().filter(r -> r.room().id().equals("r-301")).findFirst().orElseThrow();
        Recommendation piscine = recs.stream().filter(r -> r.room().id().equals("r-202")).findFirst().orElseThrow();
        assertThat(detail(suite, RecommendationEngine.HISTORIQUE).points())
                .isGreaterThan(detail(piscine, RecommendationEngine.HISTORIQUE).points());
        assertThat(detail(suite, RecommendationEngine.HISTORIQUE).explanation()).contains("SUITE choisi(e) 2 fois");
        assertThat(engine.profileSummary(h)).contains("SUITE").contains("mer");
    }

    @Test
    @DisplayName("Historique : une similitude partielle avec un score faible n'est pas présentée comme un atout")
    void partialHistoryMatchIsNotPresentedAsStrength() {
        History h = new History(List.of(SUITE_MER, SUITE_MER));
        Recommendation doubleMer = engine.recommend(ALL, prefs(2, null, null, null, Set.of()), h, 5).stream()
                .filter(r -> r.room().id().equals("r-201")).findFirst().orElseThrow();
        CriterionScore hist = detail(doubleMer, RecommendationEngine.HISTORIQUE);

        assertThat(hist.points() / hist.weight()).isLessThan(0.5);
        assertThat(hist.explanation()).startsWith("Catégorie DOUBLE jamais choisie").contains("vue mer 2 fois")
                .doesNotContain("Proche");
    }

    @Test
    @DisplayName("Chaque recommandation est explicable : un détail par critère, score borné 0..100")
    void explainable() {
        List<Recommendation> recs = engine.recommend(ALL, prefs(2, 120.0, "PISCINE", 1, Set.of("WIFI")), History.empty(), 3);

        assertThat(recs).hasSize(3);
        assertThat(recs).allSatisfy(r -> {
            assertThat(r.score()).isBetween(0, 100);
            assertThat(r.details()).extracting(CriterionScore::criterion).contains(
                    RecommendationEngine.BUDGET, RecommendationEngine.CAPACITE, RecommendationEngine.VUE,
                    RecommendationEngine.ETAGE, RecommendationEngine.EQUIPEMENTS, RecommendationEngine.HISTORIQUE,
                    RecommendationEngine.DISPONIBILITE);
            assertThat(r.details()).allSatisfy(d -> assertThat(d.explanation()).isNotBlank());
        });
    }
}
