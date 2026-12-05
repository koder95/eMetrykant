package pl.koder95.eme.application;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import pl.koder95.eme.core.spi.IndexRepository;
import pl.koder95.eme.domain.person.LifeEvent;
import pl.koder95.eme.domain.person.PersonAppearance;
import pl.koder95.eme.domain.person.PersonAppearanceExtractor;
import pl.koder95.eme.domain.person.PersonAppearanceExtractor.ExtractedPerson;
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
    private final PersonAppearanceExtractor extractor = new PersonAppearanceExtractor();

    /**
     * @return zdarzenie albo {@link Optional#empty()}, gdy numer aktu jest nieznany lub skonfliktowany
     */
    public Optional<LifeEvent> read(PersonAppearance appearance) {
        return indexRepository.findByActNumber(appearance.act())
                .map(index -> LifeEvent.of(appearance, index));
    }

    /**
     * @return dane personalne podmiotu wystąpienia według aktualnego indeksu albo
     * {@link Optional#empty()}, gdy indeksu nie ma albo podmiot nie ma pełnych danych
     */
    public Optional<ExtractedPerson> readSubject(PersonAppearance appearance) {
        return indexRepository.findByActNumber(appearance.act())
                .flatMap(index -> extractor.extract(index).stream()
                        .filter(subject -> subject.appearance().equals(appearance))
                        .findFirst());
    }

    /**
     * Historia osoby odczytana z indeksów.
     *
     * @param events  zdarzenia, które udało się odczytać
     * @param missing wystąpienia, których akt nie ma jednoznacznego indeksu
     */
    public record History(List<LifeEvent> events, List<PersonAppearance> missing) {

        public History {
            events = List.copyOf(events);
            missing = List.copyOf(missing);
        }

        public boolean isComplete() {
            return missing.isEmpty();
        }
    }

    /**
     * @return zdarzenia wszystkich wystąpień osoby razem z listą aktów, których nie da się odczytać
     */
    public History historyOf(UUID personId, PersonRegistry registry) {
        List<LifeEvent> events = new ArrayList<>();
        List<PersonAppearance> missing = new ArrayList<>();
        for (PersonAppearance appearance : registry.getAppearances(personId)) {
            read(appearance).ifPresentOrElse(events::add, () -> missing.add(appearance));
        }
        return new History(events, missing);
    }

    /**
     * @return zdarzenia wszystkich wystąpień osoby, które da się odczytać z indeksów
     */
    public List<LifeEvent> eventsOf(UUID personId, PersonRegistry registry) {
        return historyOf(personId, registry).events();
    }
}
