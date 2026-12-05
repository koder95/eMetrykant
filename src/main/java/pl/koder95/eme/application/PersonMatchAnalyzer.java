package pl.koder95.eme.application;

import lombok.NonNull;
import lombok.extern.java.Log;
import pl.koder95.eme.application.LifeEventReader.History;
import pl.koder95.eme.application.PersonKeyIndex.Candidate;
import pl.koder95.eme.domain.person.LifeEvent;
import pl.koder95.eme.domain.person.LifeEventConsistency;
import pl.koder95.eme.domain.person.LifeEventConsistency.Evidence;
import pl.koder95.eme.domain.person.PersonAppearanceExtractor.ExtractedPerson;
import pl.koder95.eme.domain.person.PersonRegistry;
import pl.koder95.eme.domain.person.UniquePerson;
import pl.koder95.eme.model.RepositoryException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Przypisuje wystąpienia z aktów do osób w rejestrze — koordynuje współpracowników:
 * <ul>
 *     <li>{@link LifeEventReader} — odczyt dat, miejsc i danych pomocniczych z indeksów,</li>
 *     <li>{@link NameCollisionDetector} — zbiegi imion i nazwisk tego samego dnia i w tym samym miejscu,</li>
 *     <li>{@link PersonKeyIndex} — wyszukiwanie kandydatów, także po zmianie nazwiska w wyniku małżeństwa,</li>
 *     <li>{@link LifeEventConsistency} — ocena, czy kandydat może być tą samą osobą,</li>
 *     <li>{@link AutoAssignmentPolicy} — decyzja o automatycznym przypisaniu.</li>
 * </ul>
 *
 * <p>Wystąpienia są przetwarzane chronologicznie. Gdy polityka nie pozwala na automatyczne
 * przypisanie, powstaje nowa osoba; {@link MatchSuggestion sugestie scalenia} do ręcznej decyzji
 * wyznacza potem {@link MatchSuggestionFinder}.</p>
 */
@Log
public class PersonMatchAnalyzer {

    private record Pending(ExtractedPerson extraction, LifeEvent event) {
    }

    private static final Comparator<Pending> CHRONOLOGICAL = Comparator.comparing(Pending::event, LifeEvent.CHRONOLOGICAL);

    private final LifeEventReader reader;
    private final NameCollisionDetector collisionDetector;
    private final AutoAssignmentPolicy policy;

    public PersonMatchAnalyzer(@NonNull LifeEventReader reader,
                               @NonNull NameCollisionDetector collisionDetector,
                               @NonNull AutoAssignmentPolicy policy) {
        this.reader = reader;
        this.collisionDetector = collisionDetector;
        this.policy = policy;
    }

    /**
     * Przypisuje nieprzypisane wystąpienia do osób w rejestrze. Wystąpienie, którego nie da się
     * przypisać automatycznie, dostaje nową osobę; sugestie scalenia wyznacza
     * {@link MatchSuggestionFinder}.
     *
     * @param extractions kandydaci wyciągnięci z indeksów
     * @param registry    rejestr osób (modyfikowany)
     */
    public void assign(List<ExtractedPerson> extractions, PersonRegistry registry) {
        Set<String> collisions = collisionDetector.collidingKeys(extractions);
        PersonKeyIndex keys = PersonKeyIndex.build(registry, reader);

        for (Pending pending : pending(extractions, registry)) {
            try {
                boolean collision = collisions.contains(pending.extraction().personalDataKey());
                assignOne(pending, registry, keys, collision);
            } catch (RepositoryException ex) {
                log.warning(() -> "Pominięto wystąpienie " + pending.extraction().appearance() + ": " + ex.getMessage());
            }
        }
    }

    private List<Pending> pending(List<ExtractedPerson> extractions, PersonRegistry registry) {
        List<Pending> result = new ArrayList<>();
        for (ExtractedPerson extraction : extractions) {
            if (registry.isOwned(extraction.appearance())) {
                continue;
            }
            Optional<LifeEvent> event = reader.read(extraction.appearance());
            if (event.isEmpty()) {
                // UAN nieznany albo skonfliktowany — wystąpienie nie wskazuje jednoznacznie aktu
                log.warning(() -> "Pominięto wystąpienie ze skonfliktowanym numerem aktu: "
                        + extraction.appearance().act());
                continue;
            }
            result.add(new Pending(extraction, event.get()));
        }
        result.sort(CHRONOLOGICAL);
        return result;
    }

    private void assignOne(Pending pending, PersonRegistry registry, PersonKeyIndex keys, boolean collision) {
        ExtractedPerson extraction = pending.extraction();
        LifeEvent event = pending.event();

        Map<Candidate, Evidence> evidence = new LinkedHashMap<>();
        for (Candidate candidate : keys.candidates(extraction.personalDataKey(), event.date(), registry)) {
            History history = reader.historyOf(candidate.person(), registry);
            Evidence e = LifeEventConsistency.compare(history.events(), List.of(event));
            if (!history.isComplete()) {
                // brak indeksu któregoś aktu kandydata to brak danych, a nie dowód zgodności
                e = e.withSoftConflict("Niepełna historia: brak indeksu aktu " + history.missing());
            }
            evidence.put(candidate, e);
        }

        Optional<Candidate> chosen = policy.choose(collision, evidence);
        if (chosen.isPresent()) {
            attach(registry.find(chosen.get().person()).orElseThrow(), event, registry, keys);
            return;
        }
        UniquePerson created = registry.register(new UniquePerson(extraction.surname(), extraction.name()));
        keys.addPerson(created);
        attach(created, event, registry, keys);
    }

    private static void attach(UniquePerson person, LifeEvent event, PersonRegistry registry, PersonKeyIndex keys) {
        registry.addAppearance(person.uuid(), event.appearance());
        keys.addEvent(person, event);
    }
}
