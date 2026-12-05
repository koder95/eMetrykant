package pl.koder95.eme.application;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.java.Log;
import pl.koder95.eme.domain.person.EventDate;
import pl.koder95.eme.domain.person.LifeEvent;
import pl.koder95.eme.domain.person.LifeEventConsistency;
import pl.koder95.eme.domain.person.PersonAppearance;
import pl.koder95.eme.domain.person.PersonAppearanceExtractor.ExtractedPerson;
import pl.koder95.eme.domain.person.PersonRegistry;
import pl.koder95.eme.domain.person.PersonalDataText;
import pl.koder95.eme.domain.person.Role;
import pl.koder95.eme.domain.person.UniquePerson;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Przenosi zmiany indeksów na rejestr osób. Źródłem prawdy są indeksy ({@code indices.xml} albo CSV),
 * a rejestr ({@code people.xml}) jest ich pochodną:
 * <ul>
 *     <li>wystąpienie, którego akt zniknął albo ma skonfliktowany numer, jest odpinane;</li>
 *     <li>wystąpienie, którego imię i nazwisko w indeksie nie pasują już do osoby (także po
 *     nazwisku współmałżonka od daty ślubu), jest odpinane;</li>
 *     <li>wystąpienia, które po zmianie dat, miejsc albo rodziców łamią reguły
 *     {@link LifeEventConsistency} względem wcześniejszych zdarzeń osoby, są odpinane;</li>
 *     <li>dane personalne osoby są aktualizowane z aktu chrztu, a bez niego z najwcześniejszego aktu;</li>
 *     <li>osoby bez wystąpień są usuwane razem z ich odrzuceniami.</li>
 * </ul>
 * <p>Odpięte wystąpienia wracają do zwykłego przypisywania ({@link PersonMatchAnalyzer}).</p>
 */
@Log
@RequiredArgsConstructor
public class PersonRegistrySynchronizer {

    @NonNull
    private final LifeEventReader reader;

    /**
     * @param registry rejestr wczytany z {@code people.xml} (modyfikowany)
     * @return opisy wprowadzonych zmian (puste, gdy rejestr był zgodny z indeksami)
     */
    public List<String> synchronize(PersonRegistry registry) {
        List<String> changes = new ArrayList<>();
        for (UniquePerson person : List.copyOf(registry.getPeople())) {
            synchronizePerson(person, registry, changes);
        }
        changes.forEach(change -> log.info(() -> "Rejestr osób: " + change));
        return changes;
    }

    private void synchronizePerson(UniquePerson person, PersonRegistry registry, List<String> changes) {
        Map<PersonAppearance, LifeEvent> events = new HashMap<>();
        Map<PersonAppearance, ExtractedPerson> subjects = new HashMap<>();
        for (PersonAppearance appearance : List.copyOf(registry.getAppearances(person.uuid()))) {
            Optional<LifeEvent> event = reader.read(appearance);
            Optional<ExtractedPerson> subject = reader.readSubject(appearance);
            if (event.isEmpty() || subject.isEmpty()) {
                registry.detach(appearance);
                changes.add("odpięto " + appearance + " od " + person.uuid()
                        + " — akt usunięty, skonfliktowany albo bez pełnych danych osoby");
                continue;
            }
            events.put(appearance, event.get());
            subjects.put(appearance, subject.get());
        }

        detachUnmatchedNames(person, events, subjects, registry, changes);
        detachInconsistent(person, events, registry, changes);

        if (registry.getAppearances(person.uuid()).isEmpty()) {
            registry.remove(person.uuid());
            changes.add("usunięto osobę " + person.uuid() + " (" + person.surname() + " " + person.name()
                    + ") — brak wystąpień w indeksach");
            return;
        }
        refreshPersonalData(person, events, subjects, registry, changes);
    }

    private void detachUnmatchedNames(UniquePerson person, Map<PersonAppearance, LifeEvent> events,
                                      Map<PersonAppearance, ExtractedPerson> subjects,
                                      PersonRegistry registry, List<String> changes) {
        String ownKey = PersonalDataText.personKey(person.surname(), person.name());
        Map<String, EventDate> marriageKeys = new HashMap<>();
        for (LifeEvent event : events.values()) {
            if (event.isMarriage() && !event.spouseSurname().isBlank()) {
                marriageKeys.merge(PersonalDataText.personKey(event.spouseSurname(), person.name()), event.date(),
                        (a, b) -> a.isBefore(b) ? a : b);
            }
        }
        for (PersonAppearance appearance : List.copyOf(events.keySet())) {
            String key = subjects.get(appearance).personalDataKey();
            EventDate validFrom = marriageKeys.get(key);
            boolean matches = key.equals(ownKey)
                    || validFrom != null && !events.get(appearance).date().isBefore(validFrom);
            if (!matches) {
                registry.detach(appearance);
                events.remove(appearance);
                subjects.remove(appearance);
                changes.add("odpięto " + appearance + " od " + person.uuid()
                        + " — dane osoby w indeksie nie pasują już do tej osoby");
            }
        }
    }

    private void detachInconsistent(UniquePerson person, Map<PersonAppearance, LifeEvent> events,
                                    PersonRegistry registry, List<String> changes) {
        List<LifeEvent> kept = new ArrayList<>();
        for (LifeEvent event : events.values().stream().sorted(LifeEvent.CHRONOLOGICAL).toList()) {
            List<LifeEvent> candidate = new ArrayList<>(kept);
            candidate.add(event);
            Optional<String> violation = LifeEventConsistency.violation(candidate);
            if (violation.isPresent()) {
                registry.detach(event.appearance());
                events.remove(event.appearance());
                changes.add("odpięto " + event.appearance() + " od " + person.uuid() + " — " + violation.get());
            } else {
                kept.add(event);
            }
        }
    }

    private void refreshPersonalData(UniquePerson person, Map<PersonAppearance, LifeEvent> events,
                                     Map<PersonAppearance, ExtractedPerson> subjects,
                                     PersonRegistry registry, List<String> changes) {
        Optional<LifeEvent> source = events.values().stream()
                .filter(event -> event.role() == Role.BAPTIZED)
                .findFirst()
                .or(() -> events.values().stream().min(LifeEvent.CHRONOLOGICAL));
        if (source.isEmpty()) {
            return;
        }
        ExtractedPerson subject = subjects.get(source.get().appearance());
        if (!subject.surname().equals(person.surname()) || !subject.name().equals(person.name())) {
            UUID id = person.uuid();
            registry.rename(id, subject.surname(), subject.name());
            changes.add("zmieniono dane osoby " + id + ": " + person.surname() + " " + person.name()
                    + " → " + subject.surname() + " " + subject.name());
        }
    }
}
