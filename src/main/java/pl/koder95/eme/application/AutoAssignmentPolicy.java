package pl.koder95.eme.application;

import pl.koder95.eme.application.PersonKeyIndex.Candidate;
import pl.koder95.eme.domain.person.LifeEventConsistency.Evidence;

import java.util.Map;
import java.util.Optional;

/**
 * Konserwatywna polityka automatycznego przypisania wystąpienia do znanej osoby.
 *
 * <p>Przypisanie następuje tylko wtedy, gdy:</p>
 * <ul>
 *     <li>dane personalne nie kolidują z innym aktem tego samego dnia i w tym samym miejscu,</li>
 *     <li>istnieje dokładnie jeden kandydat,</li>
 *     <li>porównanie nie wykazało sprzeczności ani wątpliwości (np. różnych miejsc zamieszkania).</li>
 * </ul>
 */
public class AutoAssignmentPolicy {

    /**
     * @param collision czy klucz danych personalnych koliduje z innym aktem
     * @param evidence  ocena każdego kandydata
     * @return kandydat, do którego wolno przypisać wystąpienie automatycznie
     */
    public Optional<Candidate> choose(boolean collision, Map<Candidate, Evidence> evidence) {
        if (collision || evidence.size() != 1) {
            return Optional.empty();
        }
        var only = evidence.entrySet().iterator().next();
        Evidence e = only.getValue();
        return !e.isContradictory() && e.softConflicts().isEmpty()
                ? Optional.of(only.getKey())
                : Optional.empty();
    }
}
