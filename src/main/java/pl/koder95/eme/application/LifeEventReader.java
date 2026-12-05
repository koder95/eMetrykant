package pl.koder95.eme.application;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import pl.koder95.eme.core.spi.IndexRepository;
import pl.koder95.eme.domain.person.LifeEvent;
import pl.koder95.eme.domain.person.PersonAppearance;
import pl.koder95.eme.domain.person.PersonRegistry;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Odczytuje {@link LifeEvent zdarzenia z życia osoby} z indeksów aktów.
 * Jedyne miejsce, w którym logika tożsamości osób sięga do {@link IndexRepository}.
 */
@RequiredArgsConstructor
public class LifeEventReader {

    @NonNull
    private final IndexRepository indexRepository;

    /**
     * @return zdarzenie albo {@link Optional#empty()}, gdy numer aktu jest nieznany lub skonfliktowany
     */
    public Optional<LifeEvent> read(PersonAppearance appearance) {
        return indexRepository.findByActNumber(appearance.act())
                .map(index -> LifeEvent.of(appearance, index));
    }

    /**
     * @return zdarzenia wszystkich wystąpień osoby, które da się odczytać z indeksów
     */
    public List<LifeEvent> eventsOf(UUID personId, PersonRegistry registry) {
        List<LifeEvent> result = new ArrayList<>();
        for (PersonAppearance appearance : registry.getAppearances(personId)) {
            read(appearance).ifPresent(result::add);
        }
        return result;
    }
}
