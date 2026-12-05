package pl.koder95.eme.application;

import pl.koder95.eme.domain.person.LifeEventConsistency.Evidence;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Sugestia scalenia dwóch osób do ręcznej decyzji.
 *
 * @param first      osoba już znana rejestrowi
 * @param second     osoba utworzona dla nowego wystąpienia
 * @param confidence pewność w przedziale (0, 1]
 * @param reasons    powody sugestii (czytelne dla człowieka)
 */
public record MatchSuggestion(UUID first, UUID second, double confidence, List<String> reasons) {

    public MatchSuggestion {
        reasons = List.copyOf(reasons);
    }

    /**
     * Buduje sugestię na podstawie oceny {@link Evidence} kandydata.
     *
     * @param existing   kandydat, z którym porównano nowe wystąpienie
     * @param created    osoba utworzona dla nowego wystąpienia
     * @param evidence   wynik porównania (bez sprzeczności)
     * @param byMarriage czy kandydat pasował dopiero po zmianie nazwiska w wyniku małżeństwa
     * @param collision  czy dane personalne kolidują z innym aktem tego samego dnia i w tym samym miejscu
     */
    public static MatchSuggestion of(UUID existing, UUID created, Evidence evidence,
                                     boolean byMarriage, boolean collision) {
        List<String> reasons = new ArrayList<>();
        reasons.add(byMarriage
                ? "Te same dane personalne po zmianie nazwiska w wyniku małżeństwa"
                : "Te same dane personalne");
        if (collision) {
            reasons.add("Ten sam dzień i miejsce w innym akcie na te same dane personalne — możliwy zbieg");
        }
        reasons.addAll(evidence.supporting());
        reasons.addAll(evidence.softConflicts());
        return new MatchSuggestion(existing, created, evidence.confidence(), reasons);
    }
}
