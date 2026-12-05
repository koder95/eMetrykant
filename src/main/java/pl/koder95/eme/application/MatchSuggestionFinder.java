package pl.koder95.eme.application;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import pl.koder95.eme.application.PersonKeyIndex.Candidate;
import pl.koder95.eme.domain.person.LifeEvent;
import pl.koder95.eme.domain.person.LifeEventConsistency;
import pl.koder95.eme.domain.person.LifeEventConsistency.Evidence;
import pl.koder95.eme.domain.person.PersonAppearanceExtractor.ExtractedPerson;
import pl.koder95.eme.domain.person.PersonRegistry;
import pl.koder95.eme.domain.person.PersonalDataText;
import pl.koder95.eme.domain.person.UniquePerson;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Wyznacza sugestie scalenia dla całego rejestru osób.
 *
 * <p>Sugestie nie są zapisywane — powstają od nowa po każdej zmianie rejestru, więc zawsze
 * odpowiadają aktualnym indeksom i decyzjom. Trwałe są tylko ręczne odrzucenia par
 * ({@link PersonRegistry#rejectMatch(UUID, UUID)}), które wykluczają parę z sugestii.</p>
 *
 * <p>Para osób jest kandydatem, gdy pasuje po kluczu danych personalnych z
 * {@link PersonKeyIndex}: po własnym nazwisku albo po nazwisku współmałżonka, jeśli
 * zdarzenie jednej osoby nie jest wcześniejsze niż ślub drugiej. Pary sprzeczne według
 * {@link LifeEventConsistency} są pomijane.</p>
 */
@RequiredArgsConstructor
public class MatchSuggestionFinder {

    @NonNull
    private final LifeEventReader reader;
    @NonNull
    private final NameCollisionDetector collisionDetector;

    /**
     * @param registry    rejestr osób (nie jest modyfikowany)
     * @param extractions wszystkie wystąpienia z indeksów (do wykrycia zbiegów imion i nazwisk)
     * @return sugestie scalenia w kolejności osób w rejestrze
     */
    public List<MatchSuggestion> find(PersonRegistry registry, List<ExtractedPerson> extractions) {
        Set<String> collidingKeys = collisionDetector.collidingKeys(extractions);
        PersonKeyIndex keys = PersonKeyIndex.build(registry, reader);
        Set<Set<UUID>> seen = new HashSet<>();
        List<MatchSuggestion> suggestions = new ArrayList<>();
        for (UniquePerson person : registry.getPeople()) {
            String key = PersonalDataText.personKey(person.surname(), person.name());
            List<LifeEvent> events = reader.eventsOf(person.uuid(), registry);
            for (LifeEvent event : events) {
                for (Candidate candidate : keys.candidates(key, event.date(), registry)) {
                    UUID other = candidate.person();
                    if (other.equals(person.uuid()) || !seen.add(Set.of(person.uuid(), other))
                            || registry.isRejected(person.uuid(), other)) {
                        continue;
                    }
                    Evidence evidence = LifeEventConsistency.compare(reader.eventsOf(other, registry), events);
                    if (evidence.isContradictory()) {
                        continue;
                    }
                    UniquePerson otherPerson = registry.find(other).orElseThrow();
                    boolean collision = collidingKeys.contains(key) || collidingKeys.contains(
                            PersonalDataText.personKey(otherPerson.surname(), otherPerson.name()));
                    suggestions.add(MatchSuggestion.of(other, person.uuid(), evidence,
                            candidate.byMarriage(), collision));
                }
            }
        }
        return suggestions;
    }
}
