package pl.koder95.eme.application;

import lombok.RequiredArgsConstructor;
import lombok.extern.java.Log;
import pl.koder95.eme.core.spi.IndexRepository;
import pl.koder95.eme.domain.person.EventDate;
import pl.koder95.eme.domain.person.LifeEvent;
import pl.koder95.eme.domain.person.LifeEventConsistency;
import pl.koder95.eme.domain.person.LifeEventConsistency.Evidence;
import pl.koder95.eme.domain.person.PersonAppearance;
import pl.koder95.eme.domain.person.PersonAppearanceExtractor;
import pl.koder95.eme.domain.person.PersonAppearanceExtractor.ExtractedPerson;
import pl.koder95.eme.domain.person.PersonRegistry;
import pl.koder95.eme.domain.person.UniquePerson;
import pl.koder95.eme.model.RepositoryException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Analizator tożsamości osób — rozstrzyga, czy wystąpienie w akcie należy do osoby
 * już znanej rejestrowi, czy do nowej.
 *
 * <p>Wystąpienia są analizowane chronologicznie. Kandydatami są osoby o tych samych
 * danych personalnych, także po zmianie nazwiska w wyniku małżeństwa (od daty ślubu
 * osoba jest rozpoznawana również pod nazwiskiem współmałżonka). Każdy kandydat jest
 * oceniany przez {@link LifeEventConsistency}: chronologia chrztu, bierzmowania,
 * małżeństw i zgonu, miejsca zdarzeń tego samego dnia, dane rodziców oraz
 * deklarowane dane chrztu i urodzenia.</p>
 *
 * <p>Polityka konserwatywna — wystąpienie jest przypisywane automatycznie tylko wtedy, gdy:</p>
 * <ul>
 *     <li>istnieje dokładnie jedna osoba-kandydat,</li>
 *     <li>nie ma sprzeczności ani wątpliwości (np. różnych miejsc zamieszkania),</li>
 *     <li>dane personalne nie są niejednoznaczne, tzn. nie ma
 *     dwóch różnych aktów tego samego dnia i w tym samym miejscu na to samo imię i nazwisko.</li>
 * </ul>
 * <p>W pozostałych przypadkach powstaje nowa osoba, a dla kandydatów bez sprzeczności
 * powstają {@link MatchSuggestion sugestie scalenia} do ręcznej decyzji.</p>
 */
@Log
@RequiredArgsConstructor
public class PersonMatchAnalyzer {

    /**
     * Sugestia scalenia dwóch osób.
     *
     * @param first      pierwsza osoba
     * @param second     druga osoba
     * @param confidence pewność w przedziale (0, 1]
     * @param reasons    powody sugestii (czytelne dla człowieka)
     */
    public record MatchSuggestion(UUID first, UUID second, double confidence, List<String> reasons) {
    }

    private record KeyEntry(UUID person, EventDate validFrom, boolean byMarriage) {
    }

    private record Candidate(UUID person, boolean byMarriage) {
    }

    private record Prepared(ExtractedPerson extraction, LifeEvent event) {
    }

    private final IndexRepository indexRepository;

    /**
     * Przypisuje nieprzypisane wystąpienia do osób w rejestrze i zwraca sugestie scalenia.
     *
     * @param extractions kandydaci wyciągnięci z indeksów
     * @param registry    rejestr osób (modyfikowany)
     * @return sugestie scalenia osób, których tożsamości nie dało się rozstrzygnąć automatycznie
     */
    public List<MatchSuggestion> assign(List<ExtractedPerson> extractions, PersonRegistry registry) {
        Map<PersonAppearance, LifeEvent> events = new HashMap<>();
        Set<String> ambiguous = ambiguousKeys(extractions, events);
        Map<String, List<KeyEntry>> keys = keyIndex(registry, events);

        List<Prepared> pending = new ArrayList<>();
        for (ExtractedPerson extraction : extractions) {
            PersonAppearance appearance = extraction.appearance();
            if (registry.isOwned(appearance)) {
                continue;
            }
            LifeEvent event = event(appearance, events);
            if (event == null) {
                // UAN nieznany albo skonfliktowany — wystąpienie nie wskazuje jednoznacznie aktu
                log.warning(() -> "Pominięto wystąpienie ze skonfliktowanym numerem aktu: " + appearance.act());
                continue;
            }
            pending.add(new Prepared(extraction, event));
        }
        pending.sort(CHRONOLOGICAL);

        List<MatchSuggestion> suggestions = new ArrayList<>();
        for (Prepared prepared : pending) {
            try {
                suggestions.addAll(assignOne(prepared, registry, keys, events, ambiguous));
            } catch (RepositoryException ex) {
                log.warning(() -> "Pominięto wystąpienie " + prepared.extraction().appearance()
                        + ": " + ex.getMessage());
            }
        }
        return suggestions;
    }

    private static final Comparator<Prepared> CHRONOLOGICAL = Comparator
            .comparingInt((Prepared p) -> p.event().date().year())
            .thenComparing(p -> p.event().date().day(), Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(p -> p.event().role())
            .thenComparing(p -> p.event().appearance().act());

    private List<MatchSuggestion> assignOne(Prepared prepared, PersonRegistry registry,
                                            Map<String, List<KeyEntry>> keys,
                                            Map<PersonAppearance, LifeEvent> events,
                                            Set<String> ambiguous) {
        ExtractedPerson extraction = prepared.extraction();
        LifeEvent event = prepared.event();
        String key = extraction.personalDataKey();
        List<Candidate> candidates = candidates(key, event.date(), registry, keys);

        Map<Candidate, Evidence> evidence = new LinkedHashMap<>();
        for (Candidate candidate : candidates) {
            evidence.put(candidate, LifeEventConsistency.compare(
                    eventsOf(candidate.person(), registry, events), List.of(event)));
        }

        if (!ambiguous.contains(key) && candidates.size() == 1) {
            Candidate only = candidates.getFirst();
            Evidence onlyEvidence = evidence.get(only);
            if (!onlyEvidence.isContradictory() && onlyEvidence.softConflicts().isEmpty()) {
                attach(only.person(), event, registry, keys);
                return List.of();
            }
        }

        UniquePerson created = registry.register(new UniquePerson(extraction.surname(), extraction.name()));
        indexKey(keys, PersonAppearanceExtractor.personalDataKey(created.surname(), created.name()),
                new KeyEntry(created.uuid(), null, false));
        attach(created.uuid(), event, registry, keys);

        List<MatchSuggestion> suggestions = new ArrayList<>();
        for (var entry : evidence.entrySet()) {
            Evidence e = entry.getValue();
            if (e.isContradictory()) {
                continue;
            }
            List<String> reasons = new ArrayList<>();
            reasons.add(entry.getKey().byMarriage()
                    ? "Te same dane personalne po zmianie nazwiska w wyniku małżeństwa"
                    : "Te same dane personalne");
            if (ambiguous.contains(key)) {
                reasons.add("Ten sam dzień i miejsce w innym akcie na te same dane personalne — możliwy zbieg");
            }
            reasons.addAll(e.supporting());
            reasons.addAll(e.softConflicts());
            suggestions.add(new MatchSuggestion(entry.getKey().person(), created.uuid(),
                    e.confidence(), List.copyOf(reasons)));
        }
        return suggestions;
    }

    private void attach(UUID personId, LifeEvent event, PersonRegistry registry, Map<String, List<KeyEntry>> keys) {
        registry.addAppearance(personId, event.appearance());
        if (event.isMarriage() && !event.spouseSurname().isBlank()) {
            UniquePerson person = registry.find(personId).orElseThrow();
            indexKey(keys, PersonAppearanceExtractor.personalDataKey(event.spouseSurname(), person.name()),
                    new KeyEntry(personId, event.date(), true));
        }
    }

    private List<Candidate> candidates(String key, EventDate date, PersonRegistry registry,
                                       Map<String, List<KeyEntry>> keys) {
        Map<UUID, Candidate> result = new LinkedHashMap<>();
        for (KeyEntry entry : keys.getOrDefault(key, List.of())) {
            if (entry.validFrom() != null && date.isBefore(entry.validFrom())) {
                continue;
            }
            if (registry.find(entry.person()).isEmpty() || registry.getAppearances(entry.person()).isEmpty()) {
                continue;
            }
            // dopasowanie po nazwisku własnym ma pierwszeństwo przed dopasowaniem po nazwisku współmałżonka
            result.merge(entry.person(), new Candidate(entry.person(), entry.byMarriage()),
                    (a, b) -> a.byMarriage() ? b : a);
        }
        return List.copyOf(result.values());
    }

    private Map<String, List<KeyEntry>> keyIndex(PersonRegistry registry, Map<PersonAppearance, LifeEvent> events) {
        Map<String, List<KeyEntry>> keys = new HashMap<>();
        for (UniquePerson person : registry.getPeople()) {
            indexKey(keys, PersonAppearanceExtractor.personalDataKey(person.surname(), person.name()),
                    new KeyEntry(person.uuid(), null, false));
            for (LifeEvent event : eventsOf(person.uuid(), registry, events)) {
                if (event.isMarriage() && !event.spouseSurname().isBlank()) {
                    indexKey(keys, PersonAppearanceExtractor.personalDataKey(event.spouseSurname(), person.name()),
                            new KeyEntry(person.uuid(), event.date(), true));
                }
            }
        }
        return keys;
    }

    private static void indexKey(Map<String, List<KeyEntry>> keys, String key, KeyEntry entry) {
        keys.computeIfAbsent(key, ignored -> new ArrayList<>()).add(entry);
    }

    /**
     * Klucze danych personalnych, dla których istnieją co najmniej dwa różne akty tego samego dnia
     * i w tym samym miejscu (lub bez podanego miejsca). Takie zbiegi zdarzają się przy popularnych
     * imionach i nazwiskach, więc dla tych kluczy nie przypisuje się wystąpień automatycznie.
     */
    private Set<String> ambiguousKeys(List<ExtractedPerson> extractions, Map<PersonAppearance, LifeEvent> events) {
        Map<String, List<LifeEvent>> byKey = new HashMap<>();
        for (ExtractedPerson extraction : extractions) {
            LifeEvent event = event(extraction.appearance(), events);
            if (event != null && event.date().hasDay()) {
                byKey.computeIfAbsent(extraction.personalDataKey(), ignored -> new ArrayList<>()).add(event);
            }
        }
        Set<String> ambiguous = new HashSet<>();
        for (var entry : byKey.entrySet()) {
            List<LifeEvent> list = entry.getValue();
            outer:
            for (int i = 0; i < list.size(); i++) {
                for (int j = i + 1; j < list.size(); j++) {
                    LifeEvent a = list.get(i);
                    LifeEvent b = list.get(j);
                    boolean samePlace = a.place().isBlank() || b.place().isBlank() || a.place().equals(b.place());
                    if (!a.appearance().act().equals(b.appearance().act())
                            && a.date().isSameDay(b.date()) && samePlace) {
                        ambiguous.add(entry.getKey());
                        break outer;
                    }
                }
            }
        }
        return ambiguous;
    }

    private List<LifeEvent> eventsOf(UUID personId, PersonRegistry registry, Map<PersonAppearance, LifeEvent> events) {
        List<LifeEvent> result = new ArrayList<>();
        for (PersonAppearance appearance : registry.getAppearances(personId)) {
            LifeEvent event = event(appearance, events);
            if (event != null) {
                result.add(event);
            }
        }
        return result;
    }

    private LifeEvent event(PersonAppearance appearance, Map<PersonAppearance, LifeEvent> events) {
        LifeEvent cached = events.get(appearance);
        if (cached != null) {
            return cached;
        }
        LifeEvent event = indexRepository.findByActNumber(appearance.act())
                .map(index -> LifeEvent.of(appearance, index))
                .orElse(null);
        if (event != null) {
            events.put(appearance, event);
        }
        return event;
    }

    /**
     * Sprawdza, czy scalenie dwóch osób nie narusza reguł {@link LifeEventConsistency}.
     *
     * @return opis sprzeczności albo {@link Optional#empty()}, gdy scalenie jest dopuszczalne
     */
    public Optional<String> mergeViolation(UUID first, UUID second, PersonRegistry registry) {
        Map<PersonAppearance, LifeEvent> events = new HashMap<>();
        return LifeEventConsistency.compare(eventsOf(first, registry, events), eventsOf(second, registry, events))
                .contradiction();
    }

    /**
     * Scala dwie osoby po ręcznym potwierdzeniu sugestii.
     *
     * @throws RepositoryException gdy scalenie narusza spójność rejestru albo reguły integralności zdarzeń
     */
    public UniquePerson merge(MatchSuggestion suggestion, PersonRegistry registry) {
        Optional<String> violation = mergeViolation(suggestion.first(), suggestion.second(), registry);
        if (violation.isPresent()) {
            throw new RepositoryException("Nie można scalić osób: " + violation.get());
        }
        return registry.merge(suggestion.first(), suggestion.second());
    }
}
