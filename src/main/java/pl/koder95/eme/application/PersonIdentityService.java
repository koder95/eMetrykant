package pl.koder95.eme.application;

import lombok.NonNull;
import lombok.extern.java.Log;
import pl.koder95.eme.core.spi.IndexRepository;
import pl.koder95.eme.domain.index.BookType;
import pl.koder95.eme.domain.person.PersonAppearance;
import pl.koder95.eme.domain.person.PersonAppearanceExtractor;
import pl.koder95.eme.domain.person.PersonAppearanceExtractor.ExtractedPerson;
import pl.koder95.eme.domain.person.PersonRegistry;
import pl.koder95.eme.domain.person.UniquePerson;
import pl.koder95.eme.io.FilePersonStore;
import pl.koder95.eme.model.RepositoryException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Level;

/**
 * Serwis aplikacyjny tożsamości osób.
 *
 * <p>Źródłem prawdy są indeksy; rejestr osób ({@code people.xml}) jest ich pochodną
 * uzupełnioną o ręczne decyzje (scalenia, podziały, odrzucenia sugestii).
 * {@link #rebuild()} wczytuje rejestr, przenosi na niego zmiany indeksów
 * ({@link PersonRegistrySynchronizer}), przypisuje nowe wystąpienia ({@link PersonMatchAnalyzer})
 * i przelicza sugestie ({@link MatchSuggestionFinder}).</p>
 *
 * <p>Ręczne decyzje są wykonywane na kopii rejestru, która zastępuje rejestr dopiero po udanym
 * zapisie {@code people.xml}. Gdy zapis się nie uda, rejestr zostaje bez zmian, a metoda rzuca
 * {@link RepositoryException}, więc decyzję można bezpiecznie ponowić.</p>
 */
@Log
public class PersonIdentityService {

    private final IndexRepository indexRepository;
    private final PersonRegistry registry;
    private final FilePersonStore store;
    private final PersonAppearanceExtractor extractor;
    private final PersonRegistrySynchronizer synchronizer;
    private final PersonMatchAnalyzer analyzer;
    private final MatchSuggestionFinder suggestionFinder;
    private final PersonMerger merger;
    private List<ExtractedPerson> extractions = List.of();
    private List<MatchSuggestion> suggestions = List.of();

    public PersonIdentityService(@NonNull IndexRepository indexRepository,
                                 @NonNull PersonRegistry registry,
                                 @NonNull FilePersonStore store,
                                 @NonNull PersonAppearanceExtractor extractor,
                                 @NonNull PersonRegistrySynchronizer synchronizer,
                                 @NonNull PersonMatchAnalyzer analyzer,
                                 @NonNull MatchSuggestionFinder suggestionFinder,
                                 @NonNull PersonMerger merger) {
        this.indexRepository = indexRepository;
        this.registry = registry;
        this.store = store;
        this.extractor = extractor;
        this.synchronizer = synchronizer;
        this.analyzer = analyzer;
        this.suggestionFinder = suggestionFinder;
        this.merger = merger;
    }

    /**
     * Przebudowuje rejestr osób według aktualnych indeksów: wczytuje {@code people.xml},
     * odpina wystąpienia niezgodne z indeksami, przypisuje nowe i odświeża sugestie scalenia.
     * Wywoływana przy starcie oraz po każdym zapisie lub ponownym wczytaniu indeksów.
     */
    public synchronized void rebuild() {
        PersonRegistry working = new PersonRegistry();
        try {
            store.load(working);
        } catch (IOException ex) {
            throw new RuntimeException("Nie udało się wczytać rejestru osób", ex);
        }
        synchronizer.synchronize(working);
        List<ExtractedPerson> extracted = new ArrayList<>();
        for (BookType type : BookType.values()) {
            indexRepository.getIndices(type).forEach(index -> extracted.addAll(extractor.extract(index)));
        }
        analyzer.assign(extracted, working);
        registry.replaceWith(working);
        extractions = List.copyOf(extracted);
        refreshSuggestions();
        try {
            store.save(registry);
        } catch (IOException ex) {
            // rejestr da się odtworzyć z indeksów i people.xml przy kolejnej przebudowie
            log.log(Level.SEVERE, "Nie udało się zapisać rejestru osób", ex);
        }
    }

    /**
     * Scala dwie osoby (decyzja ręczna) i utrwala wynik.
     *
     * @return osoba docelowa
     * @throws RepositoryException gdy scalenie narusza reguły integralności zdarzeń albo spójność rejestru,
     *                             albo gdy nie udało się zapisać decyzji (rejestr pozostaje wtedy bez zmian)
     */
    public synchronized UniquePerson merge(UUID targetId, UUID sourceId) {
        return commit(working -> merger.merge(targetId, sourceId, working));
    }

    /**
     * Wydziela wskazane wystąpienia do nowej osoby (decyzja ręczna) i utrwala wynik.
     *
     * @return nowo utworzona osoba
     * @throws RepositoryException gdy podział jest niepoprawny albo nie udało się zapisać decyzji
     */
    public synchronized UniquePerson split(UUID personId, Set<PersonAppearance> extracted) {
        return commit(working -> working.split(personId, extracted));
    }

    /**
     * Zapisuje decyzję, że dwie osoby są różnymi osobami; ta para nie wróci w sugestiach.
     *
     * @throws RepositoryException gdy osoba jest nieznana albo nie udało się zapisać decyzji
     */
    public synchronized void rejectSuggestion(UUID first, UUID second) {
        commit(working -> {
            working.rejectMatch(first, second);
            return null;
        });
    }

    public synchronized Collection<UniquePerson> getPeople() {
        return new ArrayList<>(registry.getPeople());
    }

    public synchronized Set<PersonAppearance> getAppearances(UUID personId) {
        return Set.copyOf(registry.getAppearances(personId));
    }

    public synchronized List<MatchSuggestion> getSuggestions() {
        return suggestions;
    }

    private <T> T commit(Function<PersonRegistry, T> decision) {
        PersonRegistry working = registry.copy();
        T result = decision.apply(working);
        try {
            store.save(working);
        } catch (IOException ex) {
            throw new RepositoryException("Nie zapisano decyzji w rejestrze osób — rejestr pozostał bez zmian", ex);
        }
        registry.replaceWith(working);
        refreshSuggestions();
        return result;
    }

    private void refreshSuggestions() {
        suggestions = List.copyOf(suggestionFinder.find(registry, extractions));
    }
}
