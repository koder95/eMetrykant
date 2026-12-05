package pl.koder95.eme.application;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import pl.koder95.eme.domain.person.LifeEventConsistency;
import pl.koder95.eme.domain.person.PersonRegistry;
import pl.koder95.eme.domain.person.UniquePerson;
import pl.koder95.eme.model.RepositoryException;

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
        return LifeEventConsistency.compare(reader.eventsOf(first, registry), reader.eventsOf(second, registry))
                .contradiction();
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
