package pl.koder95.eme.application;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import pl.koder95.eme.application.LifeEventReader.History;
import pl.koder95.eme.domain.person.LifeEventConsistency;
import pl.koder95.eme.domain.person.PersonAppearance;
import pl.koder95.eme.domain.person.PersonRegistry;
import pl.koder95.eme.domain.person.UniquePerson;
import pl.koder95.eme.model.RepositoryException;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Ręczne scalanie osób z kontrolą reguł {@link LifeEventConsistency}.
 */
@RequiredArgsConstructor
public class PersonMerger {

    @NonNull
    private final LifeEventReader reader;

    /**
     * @return opis sprzeczności albo {@link Optional#empty()}, gdy scalenie jest dopuszczalne
     */
    public Optional<String> violation(UUID first, UUID second, PersonRegistry registry) {
        History a = reader.historyOf(first, registry);
        History b = reader.historyOf(second, registry);
        if (!a.isComplete() || !b.isComplete()) {
            List<PersonAppearance> missing = new ArrayList<>(a.missing());
            missing.addAll(b.missing());
            return Optional.of("Indeksy zmieniły się — brak indeksu aktu " + missing
                    + "; rejestr osób wymaga przebudowy");
        }
        return LifeEventConsistency.compare(a.events(), b.events()).contradiction();
    }

    /**
     * Scala osobę {@code sourceId} w {@code targetId}.
     *
     * @return osoba docelowa
     * @throws RepositoryException gdy scalenie narusza reguły integralności zdarzeń albo spójność rejestru
     */
    public UniquePerson merge(UUID targetId, UUID sourceId, PersonRegistry registry) {
        violation(targetId, sourceId, registry).ifPresent(violation -> {
            throw new RepositoryException("Nie można scalić osób: " + violation);
        });
        return registry.merge(targetId, sourceId);
    }
}
