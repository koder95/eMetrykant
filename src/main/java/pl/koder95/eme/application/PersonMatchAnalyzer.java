package pl.koder95.eme.application;

import lombok.NonNull;
import lombok.extern.java.Log;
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
 * przypisanie, powstaje nowa osoba, a dla kandydatów bez sprzeczności
 * {@link MatchSuggestion sugestie scalenia} do ręcznej decyzji.</p>
 */
@Log
public class PersonMatchAnalyzer {

    private record Pending(ExtractedPerson extraction, LifeEvent event) {
    }

    private static final Comparator<Pending> CHRONOLOGICAL = Comparator
            .comparingInt((Pending p) -> p.event().date().year())
            .thenComparing(p -> p.event().date().day(), Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(p -> p.event().role())
            .thenComparing(p -> p.event().appearance().act());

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
     * Przypisuje nieprzypisane wystąpienia do osób w rejestrze i zwraca sugestie scalenia.
     *
     * @param extractions kandydaci wyciągnięci z indeksów
     * @param registry    rejestr osób (modyfikowany)
     * @return sugestie scalenia osób, których tożsamości nie dało się rozstrzygnąć automatycznie
     */
    public List<MatchSuggestion> assign(List<ExtractedPerson> extractions, PersonRegistry registry) {
        Set<String> collisions = collisionDetector.collidingKeys(extractions);
        PersonKeyIndex keys = PersonKeyIndex.build(registry, reader);

        List<MatchSuggestion> suggestions = new ArrayList<>();
        for (Pending pending : pending(extractions, registry)) {
            try {
                boolean collision = collisions.contains(pending.extraction().personalDataKey());
                suggestions.addAll(assignOne(pending, registry, keys, collision));
            } catch (RepositoryException ex) {
                log.warning(() -> "Pominięto wystąpienie " + pending.extraction().appearance() + ": " + ex.getMessage());
            }
        }
        return suggestions;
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

    private List<MatchSuggestion> assignOne(Pending pending, PersonRegistry registry,
                                            PersonKeyIndex keys, boolean collision) {
        ExtractedPerson extraction = pending.extraction();
        LifeEvent event = pending.event();

        Map<Candidate, Evidence> evidence = new LinkedHashMap<>();
        for (Candidate candidate : keys.candidates(extraction.personalDataKey(), event.date(), registry)) {
            evidence.put(candidate, LifeEventConsistency.compare(
                    reader.eventsOf(candidate.person(), registry), List.of(event)));
        }

        Optional<Candidate> chosen = policy.choose(collision, evidence);
        if (chosen.isPresent()) {
            attach(registry.find(chosen.get().person()).orElseThrow(), event, registry, keys);
            return List.of();
        }

        UniquePerson created = registry.register(new UniquePerson(extraction.surname(), extraction.name()));
        keys.addPerson(created);
        attach(created, event, registry, keys);

        List<MatchSuggestion> suggestions = new ArrayList<>();
        evidence.forEach((candidate, e) -> {
            if (!e.isContradictory()) {
                suggestions.add(MatchSuggestion.of(candidate.person(), created.uuid(), e,
                        candidate.byMarriage(), collision));
            }
        });
        return suggestions;
    }

    private static void attach(UniquePerson person, LifeEvent event, PersonRegistry registry, PersonKeyIndex keys) {
        registry.addAppearance(person.uuid(), event.appearance());
        keys.addEvent(person, event);
    }
}
