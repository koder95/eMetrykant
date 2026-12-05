package pl.koder95.eme.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.koder95.eme.domain.index.BookType;
import pl.koder95.eme.domain.index.Index;
import pl.koder95.eme.domain.person.PersonAppearance;
import pl.koder95.eme.domain.person.PersonAppearanceExtractor;
import pl.koder95.eme.domain.person.PersonRegistry;
import pl.koder95.eme.domain.person.Role;
import pl.koder95.eme.domain.person.UniquePerson;
import pl.koder95.eme.io.FilePersonStore;
import pl.koder95.eme.model.RepositoryException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static pl.koder95.eme.application.TestIndexRepository.index;

class PersonIdentityServiceTest {

    private static final PersonAppearanceExtractor EXTRACTOR = new PersonAppearanceExtractor();

    @TempDir
    Path directory;

    /** Magazyn, któremu można kazać zawieść przy zapisie. */
    private static class FlakyStore extends FilePersonStore {
        boolean failing;

        FlakyStore(Path path) {
            super(path);
        }

        @Override
        public void save(PersonRegistry registry) throws IOException {
            if (failing) {
                throw new IOException("dysk tylko do odczytu");
            }
            super.save(registry);
        }
    }

    private FlakyStore store() {
        return new FlakyStore(directory.resolve("people.xml"));
    }

    private static PersonIdentityService service(TestIndexRepository repository, FilePersonStore store) {
        LifeEventReader reader = new LifeEventReader(repository);
        NameCollisionDetector collisions = new NameCollisionDetector(reader);
        return new PersonIdentityService(repository, new PersonRegistry(), store, new PersonAppearanceExtractor(),
                new PersonRegistrySynchronizer(reader),
                new PersonMatchAnalyzer(reader, collisions, new AutoAssignmentPolicy()),
                new MatchSuggestionFinder(reader, collisions),
                new PersonMerger(reader));
    }

    private static PersonAppearance appearanceOf(Index index) {
        return EXTRACTOR.extract(index).getFirst().appearance();
    }

    private static UUID ownerOf(PersonIdentityService service, Index index) {
        PersonAppearance appearance = appearanceOf(index);
        return service.getPeople().stream()
                .filter(p -> service.getAppearances(p.uuid()).contains(appearance))
                .map(UniquePerson::uuid)
                .findFirst().orElseThrow();
    }

    private static Set<Set<UUID>> pairs(List<MatchSuggestion> suggestions) {
        return suggestions.stream().map(s -> Set.of(s.first(), s.second())).collect(Collectors.toSet());
    }

    private final Index baptism1900 = index(BookType.LIBER_BAPTISMORUM, Map.of("an", "1/1900", "surname", "Nowak", "name", "Jan"));
    private final Index baptism1902 = index(BookType.LIBER_BAPTISMORUM, Map.of("an", "2/1902", "surname", "Nowak", "name", "Jan"));
    private final Index death1960 = index(BookType.LIBER_DEFUNCTORUM, Map.of("an", "5/1960", "surname", "Nowak", "name", "Jan"));

    @Test
    void suggestionsSurviveRestartAndRejectionsPersist() {
        TestIndexRepository repository = new TestIndexRepository().with(baptism1900, baptism1902, death1960);
        FlakyStore store = store();
        PersonIdentityService first = service(repository, store);
        first.rebuild();
        assertEquals(2, first.getSuggestions().size());

        PersonIdentityService restarted = service(repository, store);
        restarted.rebuild();
        assertEquals(pairs(first.getSuggestions()), pairs(restarted.getSuggestions()),
                "sugestie są przeliczane, więc wracają po restarcie");

        MatchSuggestion rejected = restarted.getSuggestions().getFirst();
        restarted.rejectSuggestion(rejected.first(), rejected.second());
        PersonIdentityService again = service(repository, store);
        again.rebuild();
        assertEquals(1, again.getSuggestions().size());
        assertFalse(pairs(again.getSuggestions()).contains(Set.of(rejected.first(), rejected.second())));
    }

    @Test
    void deathRecordedBeforeMarriageIsSuggestedByMarriedSurname() {
        Index death = index(BookType.LIBER_DEFUNCTORUM, Map.of("an", "9/1980", "surname", "Nowak", "name", "Maria"));
        TestIndexRepository repository = new TestIndexRepository().with(death);
        PersonIdentityService service = service(repository, store());
        service.rebuild();

        repository.with(index(BookType.LIBER_MATRIMONIORUM, Map.of("an", "3/1925",
                "husband-surname", "Nowak", "husband-name", "Jan",
                "wife-surname", "Kowalska", "wife-name", "Maria")));
        service.rebuild();

        assertEquals(1, service.getSuggestions().size());
        MatchSuggestion suggestion = service.getSuggestions().getFirst();
        assertTrue(Set.of(suggestion.first(), suggestion.second()).contains(ownerOf(service, death)));
        assertTrue(suggestion.reasons().getFirst().contains("małżeństwa"));
    }

    @Test
    void mergeRecomputesSuggestions() {
        TestIndexRepository repository = new TestIndexRepository().with(baptism1900, baptism1902, death1960);
        PersonIdentityService service = service(repository, store());
        service.rebuild();
        UUID a = ownerOf(service, baptism1900);
        UUID c = ownerOf(service, death1960);

        service.merge(c, a);

        assertTrue(service.getSuggestions().isEmpty(),
                "po scaleniu A z C para B–C ma dwa chrzty, więc nie może zostać sugestią");
    }

    @Test
    void failedSaveLeavesRegistryUnchanged() {
        TestIndexRepository repository = new TestIndexRepository().with(baptism1900, baptism1902, death1960);
        FlakyStore store = store();
        PersonIdentityService service = service(repository, store);
        service.rebuild();
        UUID a = ownerOf(service, baptism1900);
        UUID c = ownerOf(service, death1960);
        List<MatchSuggestion> before = service.getSuggestions();

        store.failing = true;
        assertThrows(RepositoryException.class, () -> service.merge(c, a));

        assertEquals(3, service.getPeople().size());
        assertEquals(before, service.getSuggestions());
        store.failing = false;
        service.merge(c, a);
        assertEquals(2, service.getPeople().size(), "decyzję można ponowić");
    }

    @Test
    void removedActIsDetachedAndEmptyPersonRemoved() throws IOException {
        TestIndexRepository repository = new TestIndexRepository().with(baptism1900, death1960);
        FlakyStore store = store();
        PersonIdentityService service = service(repository, store);
        service.rebuild();
        assertEquals(1, service.getPeople().size());

        repository.remove(BookType.LIBER_DEFUNCTORUM, death1960);
        service.rebuild();
        UUID person = ownerOf(service, baptism1900);
        assertEquals(Set.of(appearanceOf(baptism1900)), service.getAppearances(person));

        repository.remove(BookType.LIBER_BAPTISMORUM, baptism1900);
        service.rebuild();
        assertTrue(service.getPeople().isEmpty());
        PersonRegistry saved = new PersonRegistry();
        store.load(saved);
        assertTrue(saved.getPeople().isEmpty(), "people.xml podąża za indeksami");
    }

    @Test
    void changedNameInIndexDetachesAndReassigns() {
        TestIndexRepository repository = new TestIndexRepository().with(baptism1900, death1960);
        PersonIdentityService service = service(repository, store());
        service.rebuild();

        Index renamedDeath = repository.replace(BookType.LIBER_DEFUNCTORUM, death1960,
                Map.of("an", "5/1960", "surname", "Kowal", "name", "Jan"));
        service.rebuild();

        assertEquals(2, service.getPeople().size());
        UUID deathOwner = ownerOf(service, renamedDeath);
        assertEquals("Kowal", service.getPeople().stream().filter(p -> p.uuid().equals(deathOwner))
                .findFirst().orElseThrow().surname());
        assertNotEquals(deathOwner, ownerOf(service, baptism1900));
    }

    @Test
    void changedDateBreakingChronologyDetaches() {
        Index baptism = index(BookType.LIBER_BAPTISMORUM, Map.of("an", "1/1900", "surname", "Nowak", "name", "Jan",
                "baptism-date", "1900-01-01"));
        Index confirmation = index(BookType.LIBER_CONFIRMATORUM, Map.of("an", "4/1915", "surname", "Nowak",
                "name", "Jan", "date", "1915-05-01"));
        TestIndexRepository repository = new TestIndexRepository().with(baptism, confirmation);
        PersonIdentityService service = service(repository, store());
        service.rebuild();
        assertEquals(1, service.getPeople().size());

        Index changed = repository.replace(BookType.LIBER_CONFIRMATORUM, confirmation, Map.of("an", "4/1915",
                "surname", "Nowak", "name", "Jan", "date", "1899-05-01"));
        service.rebuild();

        assertEquals(2, service.getPeople().size(), "bierzmowanie przed chrztem nie może zostać przy tej osobie");
        assertNotEquals(ownerOf(service, baptism), ownerOf(service, changed));
    }

    @Test
    void personalDataFollowsBaptismIndex() {
        TestIndexRepository repository = new TestIndexRepository().with(baptism1900, death1960);
        PersonIdentityService service = service(repository, store());
        service.rebuild();
        UUID person = ownerOf(service, baptism1900);

        Index respelled = repository.replace(BookType.LIBER_BAPTISMORUM, baptism1900,
                Map.of("an", "1/1900", "surname", "NOWAK", "name", "Jan"));
        service.rebuild();

        assertEquals(person, ownerOf(service, respelled), "ta sama osoba — zmieniła się tylko pisownia");
        assertEquals("NOWAK", service.getPeople().iterator().next().surname());
    }

    @Test
    void manualMergeSurvivesRebuildForUnchangedActs() {
        Index otherBaptism = index(BookType.LIBER_BAPTISMORUM, Map.of("an", "7/1930", "surname", "Lis", "name", "Ewa"));
        TestIndexRepository repository = new TestIndexRepository().with(baptism1900, baptism1902, death1960);
        PersonIdentityService service = service(repository, store());
        service.rebuild();
        UUID a = ownerOf(service, baptism1900);
        service.merge(a, ownerOf(service, death1960));

        repository.with(otherBaptism);
        service.rebuild();

        assertEquals(a, ownerOf(service, death1960));
        assertEquals(Set.of(Role.BAPTIZED, Role.DECEASED), service.getAppearances(a).stream()
                .map(PersonAppearance::role).collect(Collectors.toSet()));
    }

    @Test
    void savingOrReloadingIndicesNotifiesListeners() {
        TestIndexRepository repository = new TestIndexRepository();
        IndexChangeNotifier notifier = new IndexChangeNotifier();
        AtomicInteger notifications = new AtomicInteger();
        notifier.addListener(notifications::incrementAndGet);

        new IndexManagementService(repository, notifier).save();
        new IndexReloadService(repository, notifier).reloadAll();

        assertEquals(2, notifications.get());
        assertEquals(1, repository.saves);
        assertEquals(1, repository.reloads);
    }

    @Test
    void failingListenerDoesNotBreakIndexOperations() {
        IndexChangeNotifier notifier = new IndexChangeNotifier();
        notifier.addListener(() -> {
            throw new IllegalStateException("błąd przebudowy");
        });
        assertDoesNotThrow(() -> new IndexReloadService(new TestIndexRepository(), notifier).reloadAll());
    }
}
