package pl.koder95.eme.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.koder95.eme.core.spi.IndexRepository;
import pl.koder95.eme.domain.index.Book;
import pl.koder95.eme.domain.index.BookType;
import pl.koder95.eme.domain.index.Index;
import pl.koder95.eme.domain.index.UniqueActNumber;
import pl.koder95.eme.domain.index.UniqueActNumberRegistry;
import pl.koder95.eme.domain.person.LifeEventConsistency;
import pl.koder95.eme.domain.person.PersonAppearance;
import pl.koder95.eme.domain.person.PersonAppearanceExtractor;
import pl.koder95.eme.domain.person.PersonAppearanceExtractor.ExtractedPerson;
import pl.koder95.eme.domain.person.PersonRegistry;
import pl.koder95.eme.domain.person.Role;
import pl.koder95.eme.io.FilePersonStore;
import pl.koder95.eme.model.RepositoryException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class PersonMatchAnalyzerTest {

    private static final PersonAppearanceExtractor EXTRACTOR = new PersonAppearanceExtractor();

    private record StubRepository(List<Index> indices, UniqueActNumberRegistry registry) implements IndexRepository {

        static StubRepository of(Index... indices) {
            List<Index> list = List.of(indices);
            return new StubRepository(list, UniqueActNumberRegistry.of(list));
        }

        @Override
        public List<Index> getIndices(BookType type) {
            return indices.stream()
                    .filter(i -> i.getUniqueActNumber().bookType() == type)
                    .toList();
        }

        @Override
        public Optional<Index> findByActNumber(UniqueActNumber uan) {
            return registry.find(uan);
        }

        @Override
        public void reloadAll() {
        }
    }

    private static Index index(BookType type, Map<String, String> data) {
        return Index.create(new Book(type.getBookName()), data);
    }

    private static PersonMatchAnalyzer analyzer(IndexRepository repository) {
        LifeEventReader reader = new LifeEventReader(repository);
        return new PersonMatchAnalyzer(reader, new NameCollisionDetector(reader), new AutoAssignmentPolicy());
    }

    /**
     * Przypisuje wystąpienia i wyznacza sugestie dla całego rejestru — tak jak {@code PersonIdentityService.rebuild()}.
     */
    private static List<MatchSuggestion> assignAndSuggest(StubRepository repository, PersonRegistry registry) {
        List<ExtractedPerson> extractions = extractAll(repository);
        analyzer(repository).assign(extractions, registry);
        LifeEventReader reader = new LifeEventReader(repository);
        return new MatchSuggestionFinder(reader, new NameCollisionDetector(reader)).find(registry, extractions);
    }

    private static List<ExtractedPerson> extractAll(StubRepository repository) {
        List<ExtractedPerson> extractions = new ArrayList<>();
        repository.indices().forEach(i -> extractions.addAll(EXTRACTOR.extract(i)));
        return extractions;
    }

    @Test
    void unambiguousGroupBecomesSinglePerson() {
        StubRepository repository = StubRepository.of(
                index(BookType.LIBER_BAPTISMORUM, Map.of("an", "1/1900", "surname", "Nowak", "name", "Jan")),
                index(BookType.LIBER_DEFUNCTORUM, Map.of("an", "5/1960", "surname", "Nowak", "name", "Jan"))
        );
        PersonRegistry registry = new PersonRegistry();

        List<MatchSuggestion> suggestions = assignAndSuggest(repository, registry);

        assertTrue(suggestions.isEmpty());
        assertEquals(1, registry.getPeople().size());
        assertEquals(2, registry.getAppearances(registry.getPeople().iterator().next().uuid()).size());
    }

    @Test
    void conflictingGroupSplitsIntoPersonsWithSuggestions() {
        StubRepository repository = StubRepository.of(
                index(BookType.LIBER_BAPTISMORUM, Map.of(
                        "an", "1/1900", "surname", "Nowak", "name", "Jan",
                        "father-name", "Piotr", "mother-name", "Anna")),
                index(BookType.LIBER_BAPTISMORUM, Map.of(
                        "an", "2/1902", "surname", "Nowak", "name", "Jan",
                        "father-name", "Tomasz", "mother-name", "Maria")),
                index(BookType.LIBER_DEFUNCTORUM, Map.of(
                        "an", "9/1970", "surname", "Nowak", "name", "Jan",
                        "father-name", "Piotr", "mother-name", "Anna"))
        );
        PersonRegistry registry = new PersonRegistry();

        List<MatchSuggestion> suggestions = assignAndSuggest(repository, registry);

        assertEquals(3, registry.getPeople().size(), "ambiguous data must not be auto-merged");
        // chrzest+chrzest łamie unikalność ról, a zgon z innymi rodzicami wyklucza tożsamość —
        // zostaje jedna sugestia: chrzest (Piotr, Anna) + zgon (Piotr, Anna)
        assertEquals(1, suggestions.size());
        MatchSuggestion suggestion = suggestions.getFirst();
        assertTrue(suggestion.confidence() > LifeEventConsistency.BASE_CONFIDENCE);
        assertTrue(suggestion.reasons().stream().anyMatch(r -> r.contains("rodziców")),
                "matching parents should raise confidence");
    }

    @Test
    void incompleteNamesAreSkippedWithoutAbortingAssignment() {
        StubRepository repository = StubRepository.of(
                index(BookType.LIBER_BAPTISMORUM, Map.of("an", "1/1900", "surname", "Nowak", "name", "")),
                index(BookType.LIBER_BAPTISMORUM, Map.of("an", "2/1900", "surname", "", "name", "Jan")),
                index(BookType.LIBER_BAPTISMORUM, Map.of("an", "3/1900", "surname", "Kowal", "name", "Adam"))
        );
        PersonRegistry registry = new PersonRegistry();

        analyzer(repository).assign(extractAll(repository), registry);

        assertEquals(1, registry.getPeople().size());
        assertEquals("Kowal", registry.getPeople().iterator().next().surname());
    }

    @Test
    void deathBeforeMarriageExcludesIdentity() {
        StubRepository repository = StubRepository.of(
                index(BookType.LIBER_DEFUNCTORUM, Map.of("an", "5/1920", "surname", "Nowak", "name", "Jan")),
                index(BookType.LIBER_MATRIMONIORUM, Map.of("an", "3/1925",
                        "husband-surname", "Nowak", "husband-name", "Jan",
                        "wife-surname", "Kowalska", "wife-name", "Maria"))
        );
        PersonRegistry registry = new PersonRegistry();

        List<MatchSuggestion> suggestions = assignAndSuggest(repository, registry);

        assertEquals(3, registry.getPeople().size(), "Jan Nowak (zgon 1920) i Jan Nowak (ślub 1925) to różne osoby");
        assertTrue(suggestions.isEmpty());
    }

    @Test
    void confirmationAfterMarriageExcludesIdentity() {
        StubRepository repository = StubRepository.of(
                index(BookType.LIBER_MATRIMONIORUM, Map.of("an", "3/1925",
                        "husband-surname", "Nowak", "husband-name", "Jan",
                        "wife-surname", "Kowalska", "wife-name", "Maria")),
                index(BookType.LIBER_CONFIRMATORUM, Map.of("an", "7/1930", "surname", "Nowak", "name", "Jan"))
        );
        PersonRegistry registry = new PersonRegistry();

        List<MatchSuggestion> suggestions = assignAndSuggest(repository, registry);

        assertEquals(3, registry.getPeople().size());
        assertTrue(suggestions.isEmpty());
    }

    @Test
    void wifeIsRecognisedUnderHusbandsSurnameAfterMarriage() {
        Index baptism = index(BookType.LIBER_BAPTISMORUM, Map.of("an", "1/1900", "surname", "Kowalska", "name", "Maria"));
        Index marriage = index(BookType.LIBER_MATRIMONIORUM, Map.of("an", "3/1925",
                "husband-surname", "Nowak", "husband-name", "Jan",
                "wife-surname", "Kowalska", "wife-name", "Maria"));
        Index death = index(BookType.LIBER_DEFUNCTORUM, Map.of("an", "9/1980", "surname", "Nowak", "name", "Maria"));
        StubRepository repository = StubRepository.of(baptism, marriage, death);
        PersonRegistry registry = new PersonRegistry();

        List<MatchSuggestion> suggestions = assignAndSuggest(repository, registry);

        assertTrue(suggestions.isEmpty());
        UUID maria = registry.findOwner(EXTRACTOR.extract(baptism).getFirst().appearance()).orElseThrow();
        assertEquals(Set.of(Role.BAPTIZED, Role.WIFE, Role.DECEASED),
                registry.getAppearances(maria).stream().map(PersonAppearance::role).collect(Collectors.toSet()));
    }

    @Test
    void husbandsSurnameIsNotUsedBeforeMarriage() {
        Index marriage = index(BookType.LIBER_MATRIMONIORUM, Map.of("an", "3/1925",
                "husband-surname", "Nowak", "husband-name", "Jan",
                "wife-surname", "Kowalska", "wife-name", "Maria"));
        StubRepository first = StubRepository.of(marriage);
        PersonRegistry registry = new PersonRegistry();
        analyzer(first).assign(extractAll(first), registry);

        // akt chrztu dodany później: Maria Nowak ochrzczona przed ślubem Marii z d. Kowalskiej z Janem Nowakiem
        Index baptism = index(BookType.LIBER_BAPTISMORUM, Map.of("an", "1/1901", "surname", "Nowak", "name", "Maria"));
        StubRepository second = StubRepository.of(marriage, baptism);
        List<MatchSuggestion> suggestions = assignAndSuggest(second, registry);

        assertEquals(3, registry.getPeople().size(), "nazwisko męża obowiązuje dopiero od ślubu");
        assertTrue(suggestions.isEmpty());
    }

    @Test
    void wifeMatchedByHusbandsSurnameAfterReload() {
        Index marriage = index(BookType.LIBER_MATRIMONIORUM, Map.of("an", "3/1925",
                "husband-surname", "Nowak", "husband-name", "Jan",
                "wife-surname", "Kowalska", "wife-name", "Maria"));
        StubRepository first = StubRepository.of(marriage);
        PersonRegistry registry = new PersonRegistry();
        analyzer(first).assign(extractAll(first), registry);
        UUID wife = registry.findOwner(EXTRACTOR.extract(marriage).get(1).appearance()).orElseThrow();

        Index death = index(BookType.LIBER_DEFUNCTORUM, Map.of("an", "9/1980", "surname", "Nowak", "name", "Maria"));
        StubRepository second = StubRepository.of(marriage, death);
        analyzer(second).assign(extractAll(second), registry);

        assertEquals(wife, registry.findOwner(EXTRACTOR.extract(death).getFirst().appearance()).orElseThrow());
        assertEquals(2, registry.getPeople().size());
    }

    @Test
    void sameDayDifferentPlaceExcludesIdentity() {
        StubRepository repository = StubRepository.of(
                index(BookType.LIBER_BAPTISMORUM, Map.of("an", "1/1950", "surname", "Nowak", "name", "Jan",
                        "baptism-date", "1950-05-01", "baptism-place", "Kraków")),
                index(BookType.LIBER_CONFIRMATORUM, Map.of("an", "2/1950", "surname", "Nowak", "name", "Jan",
                        "date", "01.05.1950", "place", "Gdańsk"))
        );
        PersonRegistry registry = new PersonRegistry();

        List<MatchSuggestion> suggestions = assignAndSuggest(repository, registry);

        assertEquals(2, registry.getPeople().size());
        assertTrue(suggestions.isEmpty());
    }

    @Test
    void sameDaySamePlaceNamesakesAreNotMergedAutomatically() {
        // dwóch niespokrewnionych Janów Kowalskich ochrzczonych tego samego dnia w tej samej parafii
        Index adamsFather = index(BookType.LIBER_BAPTISMORUM, Map.of("an", "1/1900", "surname", "Kowalski",
                "name", "Jan", "baptism-date", "1900-03-04", "baptism-place", "Wola",
                "father-name", "Piotr", "mother-name", "Anna"));
        Index zofiasFather = index(BookType.LIBER_BAPTISMORUM, Map.of("an", "2/1900", "surname", "Kowalski",
                "name", "Jan", "baptism-date", "1900-03-04", "baptism-place", "Wola",
                "father-name", "Paweł", "mother-name", "Ewa"));
        Index marriage = index(BookType.LIBER_MATRIMONIORUM, Map.of("an", "3/1925",
                "husband-surname", "Kowalski", "husband-name", "Jan",
                "wife-surname", "Lis", "wife-name", "Zofia"));
        StubRepository repository = StubRepository.of(adamsFather, zofiasFather, marriage);
        PersonRegistry registry = new PersonRegistry();

        List<MatchSuggestion> suggestions = assignAndSuggest(repository, registry);

        UUID husband = registry.findOwner(EXTRACTOR.extract(marriage).getFirst().appearance()).orElseThrow();
        assertEquals(1, registry.getAppearances(husband).size(), "zbieg imion — ślub nie może być przypisany automatycznie");
        assertEquals(4, registry.getPeople().size());
        assertEquals(2, suggestions.size(), "obaj Janowie są kandydatami do ręcznej decyzji");
        assertTrue(suggestions.stream().allMatch(s -> s.reasons().stream().anyMatch(r -> r.contains("zbieg"))));
    }

    @Test
    void differentParentsDeclaredInMarriageExcludeIdentity() {
        StubRepository repository = StubRepository.of(
                index(BookType.LIBER_BAPTISMORUM, Map.of("an", "1/1900", "surname", "Nowak", "name", "Jan",
                        "father-name", "Piotr", "mother-name", "Anna")),
                index(BookType.LIBER_MATRIMONIORUM, Map.of("an", "3/1925",
                        "husband-surname", "Nowak", "husband-name", "Jan",
                        "husband-father-name", "Tomasz", "husband-mother-name", "Maria",
                        "wife-surname", "Kowalska", "wife-name", "Maria"))
        );
        PersonRegistry registry = new PersonRegistry();

        List<MatchSuggestion> suggestions = assignAndSuggest(repository, registry);

        assertEquals(3, registry.getPeople().size());
        assertTrue(suggestions.isEmpty());
    }

    @Test
    void differentResidenceOnlyProducesSuggestion() {
        StubRepository repository = StubRepository.of(
                index(BookType.LIBER_MATRIMONIORUM, Map.of("an", "3/1925",
                        "husband-surname", "Nowak", "husband-name", "Jan", "husband-residence", "Wola",
                        "wife-surname", "Kowalska", "wife-name", "Maria")),
                index(BookType.LIBER_DEFUNCTORUM, Map.of("an", "9/1970", "surname", "Nowak", "name", "Jan",
                        "residence", "Kraków"))
        );
        PersonRegistry registry = new PersonRegistry();

        List<MatchSuggestion> suggestions = assignAndSuggest(repository, registry);

        assertEquals(3, registry.getPeople().size());
        assertEquals(1, suggestions.size());
        assertTrue(suggestions.getFirst().reasons().stream().anyMatch(r -> r.contains("zamieszkania")));
    }

    @Test
    void mergeRejectsChronologicallyInconsistentPersons() {
        StubRepository repository = StubRepository.of(
                index(BookType.LIBER_DEFUNCTORUM, Map.of("an", "5/1920", "surname", "Nowak", "name", "Jan")),
                index(BookType.LIBER_CONFIRMATORUM, Map.of("an", "7/1930", "surname", "Nowak", "name", "Jan"))
        );
        PersonRegistry registry = new PersonRegistry();
        analyzer(repository).assign(extractAll(repository), registry);
        List<UUID> people = registry.getPeople().stream().map(p -> p.uuid()).toList();
        PersonMerger merger = new PersonMerger(new LifeEventReader(repository));

        assertEquals(2, people.size());
        assertTrue(merger.violation(people.get(0), people.get(1), registry).isPresent());
        assertThrows(RepositoryException.class, () -> merger.merge(people.get(0), people.get(1), registry));
        assertEquals(2, registry.getPeople().size(), "rejected merge must not change the registry");
    }

    @Test
    void marriageProducesTwoPersons() {
        StubRepository repository = StubRepository.of(
                index(BookType.LIBER_MATRIMONIORUM, Map.of(
                        "an", "3/1925",
                        "husband-surname", "Nowak", "husband-name", "Jan",
                        "wife-surname", "Kowalska", "wife-name", "Maria"))
        );
        PersonRegistry registry = new PersonRegistry();

        analyzer(repository).assign(extractAll(repository), registry);

        assertEquals(2, registry.getPeople().size());
        assertTrue(registry.getPeople().stream().anyMatch(p -> p.surname().equals("Kowalska")));
        registry.getPeople().forEach(p -> {
            Role role = registry.getAppearances(p.uuid()).iterator().next().role();
            assertEquals(p.surname().equals("Nowak") ? Role.HUSBAND : Role.WIFE, role);
        });
    }

    @Test
    void conflictedActNumbersAreSkipped() {
        // dwa indeksy z tym samym numerem aktu — UAN skonfliktowany, wystąpienia pomijane
        StubRepository repository = StubRepository.of(
                index(BookType.LIBER_BAPTISMORUM, Map.of("an", "9/1910", "surname", "Duplikat", "name", "Test")),
                index(BookType.LIBER_BAPTISMORUM, Map.of("an", "9/1910", "surname", "Duplikat", "name", "Test2"))
        );
        PersonRegistry registry = new PersonRegistry();

        List<MatchSuggestion> suggestions = assignAndSuggest(repository, registry);

        assertTrue(suggestions.isEmpty());
        assertTrue(registry.getPeople().isEmpty(), "conflicted acts must not produce persons");
    }

    @Test
    void ownedAppearancesAreNotReassigned() {
        Index baptism = index(BookType.LIBER_BAPTISMORUM, Map.of("an", "1/1900", "surname", "Nowak", "name", "Jan"));
        StubRepository repository = StubRepository.of(baptism);
        PersonRegistry registry = new PersonRegistry();
        PersonMatchAnalyzer analyzer = analyzer(repository);

        analyzer.assign(extractAll(repository), registry);
        int peopleAfterFirstRun = registry.getPeople().size();
        analyzer.assign(extractAll(repository), registry);

        assertEquals(peopleAfterFirstRun, registry.getPeople().size(), "second run must be a no-op");
    }

    @Test
    void newAppearancesSuggestOnlyRoleCompatibleMergesAfterReload(@TempDir Path directory) throws IOException {
        Index baptism = index(BookType.LIBER_BAPTISMORUM, Map.of("an", "1/1900", "surname", "Nowak", "name", "Jan"));
        StubRepository originalRepository = StubRepository.of(baptism);
        PersonRegistry original = new PersonRegistry();
        analyzer(originalRepository).assign(extractAll(originalRepository), original);
        var originalAppearance = EXTRACTOR.extract(baptism).getFirst().appearance();
        var originalOwner = original.findOwner(originalAppearance).orElseThrow();
        FilePersonStore store = new FilePersonStore(directory.resolve("people.xml"));
        store.save(original);

        PersonRegistry reloaded = new PersonRegistry();
        store.load(reloaded);
        Index death = index(BookType.LIBER_DEFUNCTORUM, Map.of("an", "5/1960", "surname", "NOWAK", "name", "jan"));
        Index anotherBaptism = index(BookType.LIBER_BAPTISMORUM,
                Map.of("an", "2/1902", "surname", "Nowak", "name", "Jan"));
        StubRepository updated = StubRepository.of(baptism, death, anotherBaptism);
        List<MatchSuggestion> suggestions = assignAndSuggest(updated, reloaded);

        var deathOwner = reloaded.findOwner(EXTRACTOR.extract(death).getFirst().appearance()).orElseThrow();
        var baptismOwner = reloaded.findOwner(EXTRACTOR.extract(anotherBaptism).getFirst().appearance()).orElseThrow();
        assertEquals(Set.of(originalAppearance), reloaded.getAppearances(originalOwner));
        assertEquals(3, reloaded.getPeople().size());
        assertEquals(Set.of(Set.of(originalOwner, deathOwner), Set.of(baptismOwner, deathOwner)),
                Set.copyOf(suggestions.stream().map(s -> Set.of(s.first(), s.second())).toList()));
    }

    @Test
    void spousesWithTheSameFirstNameStayTwoPeople() {
        StubRepository repository = StubRepository.of(
                index(BookType.LIBER_MATRIMONIORUM, Map.of("an", "3/1925",
                        "husband-surname", "Nowak", "husband-name", "Alex",
                        "wife-surname", "Kowalska", "wife-name", "Alex"))
        );
        PersonRegistry registry = new PersonRegistry();

        List<MatchSuggestion> suggestions = assignAndSuggest(repository, registry);

        assertEquals(2, registry.getPeople().size());
        assertTrue(suggestions.isEmpty());
    }

    @Test
    void birthDateFromDeathRecordMustAgreeWithBaptism() {
        StubRepository repository = StubRepository.of(
                index(BookType.LIBER_BAPTISMORUM, Map.of("an", "1/1900", "surname", "Nowak", "name", "Jan",
                        "birth-date", "1900-01-01")),
                index(BookType.LIBER_DEFUNCTORUM, Map.of("an", "5/1960", "surname", "Nowak", "name", "Jan",
                        "birth-date-age", "01.01.1901"))
        );
        PersonRegistry registry = new PersonRegistry();

        List<MatchSuggestion> suggestions = assignAndSuggest(repository, registry);

        assertEquals(2, registry.getPeople().size());
        assertTrue(suggestions.isEmpty());
    }

    @Test
    void ageInDeathRecordIsNotTreatedAsBirthDate() {
        StubRepository repository = StubRepository.of(
                index(BookType.LIBER_BAPTISMORUM, Map.of("an", "1/1900", "surname", "Nowak", "name", "Jan",
                        "birth-date", "1900-01-01")),
                index(BookType.LIBER_DEFUNCTORUM, Map.of("an", "5/1960", "surname", "Nowak", "name", "Jan",
                        "birth-date-age", "60"))
        );
        PersonRegistry registry = new PersonRegistry();

        assignAndSuggest(repository, registry);

        assertEquals(1, registry.getPeople().size());
    }

    @Test
    void birthPlaceIsNotUsedAsBaptismPlace() {
        StubRepository repository = StubRepository.of(
                index(BookType.LIBER_BAPTISMORUM, Map.of("an", "1/1950", "surname", "Nowak", "name", "Jan",
                        "baptism-date", "1950-05-01", "birth-place", "Wola")),
                index(BookType.LIBER_CONFIRMATORUM, Map.of("an", "2/1950", "surname", "Nowak", "name", "Jan",
                        "date", "1950-05-01", "place", "Kraków"))
        );
        PersonRegistry registry = new PersonRegistry();

        List<MatchSuggestion> suggestions = assignAndSuggest(repository, registry);

        // ten sam dzień i nieznane miejsce to możliwy zbieg imion, więc bez automatycznego przypisania,
        // ale miejsce chrztu jest nieznane, więc nie ma sprzeczności — para trafia do sugestii
        assertEquals(2, registry.getPeople().size());
        assertEquals(1, suggestions.size());
    }

    @Test
    void whitespaceInSurnameDoesNotBreakMarriedNameMatching() {
        Index baptism = index(BookType.LIBER_BAPTISMORUM, Map.of("an", "1/1900", "surname", "Kowalska", "name", "Maria"));
        Index marriage = index(BookType.LIBER_MATRIMONIORUM, Map.of("an", "3/1925",
                "husband-surname", "De  Vries", "husband-name", "Jan",
                "wife-surname", "Kowalska", "wife-name", "Maria"));
        Index death = index(BookType.LIBER_DEFUNCTORUM, Map.of("an", "9/1980", "surname", "De  Vries", "name", "Maria"));
        StubRepository repository = StubRepository.of(baptism, marriage, death);
        PersonRegistry registry = new PersonRegistry();

        assignAndSuggest(repository, registry);

        UUID maria = registry.findOwner(EXTRACTOR.extract(baptism).getFirst().appearance()).orElseThrow();
        assertEquals(maria, registry.findOwner(EXTRACTOR.extract(death).getFirst().appearance()).orElseThrow());
    }
}
