package pl.koder95.eme.application;

import pl.koder95.eme.domain.person.EventDate;
import pl.koder95.eme.domain.person.LifeEvent;
import pl.koder95.eme.domain.person.PersonAppearanceExtractor;
import pl.koder95.eme.domain.person.PersonRegistry;
import pl.koder95.eme.domain.person.UniquePerson;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Indeks osób według klucza danych personalnych ({@code nazwisko|imię}), używany do
 * wyszukiwania kandydatów dla nowego wystąpienia.
 *
 * <p>Poza kluczem z własnym nazwiskiem osoba z aktem małżeństwa ma klucz z nazwiskiem
 * współmałżonka, ważny od daty ślubu — dzięki temu np. akt zgonu żony pod nazwiskiem
 * męża wskazuje osobę ochrzczoną pod nazwiskiem rodowym.</p>
 *
 * <p>Indeks jest stanem jednego przebiegu przypisywania: po każdej zmianie rejestru
 * należy go uzupełnić przez {@link #addPerson(UniquePerson)} i {@link #addEvent(UniquePerson, LifeEvent)}.</p>
 */
public class PersonKeyIndex {

    /**
     * Osoba-kandydat.
     *
     * @param person     identyfikator osoby
     * @param byMarriage {@code true}, gdy osoba pasuje tylko pod nazwiskiem współmałżonka
     */
    public record Candidate(UUID person, boolean byMarriage) {
    }

    private record Entry(UUID person, EventDate validFrom, boolean byMarriage) {
    }

    private final Map<String, List<Entry>> entries = new HashMap<>();

    /**
     * Buduje indeks z osób zapisanych w rejestrze.
     */
    public static PersonKeyIndex build(PersonRegistry registry, LifeEventReader reader) {
        PersonKeyIndex index = new PersonKeyIndex();
        for (UniquePerson person : registry.getPeople()) {
            index.addPerson(person);
            reader.eventsOf(person.uuid(), registry).forEach(event -> index.addEvent(person, event));
        }
        return index;
    }

    /**
     * Rejestruje klucz z własnym nazwiskiem osoby.
     */
    public void addPerson(UniquePerson person) {
        add(PersonAppearanceExtractor.personalDataKey(person.surname(), person.name()),
                new Entry(person.uuid(), null, false));
    }

    /**
     * Uwzględnia zdarzenie osoby; akt małżeństwa dodaje klucz z nazwiskiem współmałżonka.
     */
    public void addEvent(UniquePerson person, LifeEvent event) {
        if (event.isMarriage() && !event.spouseSurname().isBlank()) {
            add(PersonAppearanceExtractor.personalDataKey(event.spouseSurname(), person.name()),
                    new Entry(person.uuid(), event.date(), true));
        }
    }

    /**
     * @param key      klucz danych personalnych nowego wystąpienia
     * @param date     data nowego wystąpienia (klucze po ślubie obowiązują dopiero od daty ślubu)
     * @param registry rejestr; pomijane są osoby usunięte i bez wystąpień
     * @return kandydaci w kolejności dodania; dopasowanie po własnym nazwisku ma pierwszeństwo
     */
    public List<Candidate> candidates(String key, EventDate date, PersonRegistry registry) {
        Map<UUID, Candidate> result = new LinkedHashMap<>();
        for (Entry entry : entries.getOrDefault(key, List.of())) {
            if (entry.validFrom() != null && date.isBefore(entry.validFrom())) {
                continue;
            }
            if (registry.find(entry.person()).isEmpty() || registry.getAppearances(entry.person()).isEmpty()) {
                continue;
            }
            result.merge(entry.person(), new Candidate(entry.person(), entry.byMarriage()),
                    (a, b) -> a.byMarriage() ? b : a);
        }
        return List.copyOf(result.values());
    }

    private void add(String key, Entry entry) {
        entries.computeIfAbsent(key, ignored -> new ArrayList<>()).add(entry);
    }
}
