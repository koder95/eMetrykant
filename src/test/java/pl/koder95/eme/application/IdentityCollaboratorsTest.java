package pl.koder95.eme.application;

import org.junit.jupiter.api.Test;
import pl.koder95.eme.application.PersonKeyIndex.Candidate;
import pl.koder95.eme.domain.index.BookType;
import pl.koder95.eme.domain.index.UniqueActNumber;
import pl.koder95.eme.domain.person.EventDate;
import pl.koder95.eme.domain.person.LifeEvent;
import pl.koder95.eme.domain.person.LifeEventConsistency.Evidence;
import pl.koder95.eme.domain.person.PersonAppearance;
import pl.koder95.eme.domain.person.PersonAppearanceExtractor;
import pl.koder95.eme.domain.person.PersonRegistry;
import pl.koder95.eme.domain.person.Role;
import pl.koder95.eme.domain.person.UniquePerson;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class IdentityCollaboratorsTest {

    private static final Evidence CLEAN = new Evidence(Optional.empty(), List.of(), List.of(), 0.5);
    private static final Evidence DOUBTFUL = new Evidence(Optional.empty(), List.of(), List.of("Różne miejsca"), 0.5);
    private static final Evidence CONTRADICTORY = new Evidence(Optional.of("Sprzeczność"), List.of(), List.of(), 0);

    private final AutoAssignmentPolicy policy = new AutoAssignmentPolicy();

    @Test
    void policyChoosesTheOnlyCleanCandidate() {
        Candidate candidate = new Candidate(UUID.randomUUID(), false);
        assertEquals(Optional.of(candidate), policy.choose(false, Map.of(candidate, CLEAN)));
    }

    @Test
    void policyRefusesOnCollisionDoubtContradictionOrSeveralCandidates() {
        Candidate a = new Candidate(UUID.randomUUID(), false);
        Candidate b = new Candidate(UUID.randomUUID(), false);
        Map<Candidate, Evidence> two = new LinkedHashMap<>();
        two.put(a, CLEAN);
        two.put(b, CLEAN);

        assertTrue(policy.choose(true, Map.of(a, CLEAN)).isEmpty());
        assertTrue(policy.choose(false, Map.of(a, DOUBTFUL)).isEmpty());
        assertTrue(policy.choose(false, Map.of(a, CONTRADICTORY)).isEmpty());
        assertTrue(policy.choose(false, two).isEmpty());
        assertTrue(policy.choose(false, Map.of()).isEmpty());
    }

    @Test
    void keyIndexUsesSpouseSurnameOnlyFromMarriageDate() {
        PersonRegistry registry = new PersonRegistry();
        UniquePerson maria = registry.register(new UniquePerson("Kowalska", "Maria"));
        PersonAppearance wedding = new PersonAppearance(
                new UniqueActNumber(BookType.LIBER_MATRIMONIORUM, 1925, 3, ""), Role.WIFE);
        registry.addAppearance(maria.uuid(), wedding);
        LifeEvent marriage = new LifeEvent(wedding, EventDate.parse("", 1925), "", "", "", "", "Nowak",
                null, "", null, "");

        PersonKeyIndex index = new PersonKeyIndex();
        index.addPerson(maria);
        index.addEvent(maria, marriage);
        String marriedKey = PersonAppearanceExtractor.personalDataKey("Nowak", "Maria");
        String maidenKey = PersonAppearanceExtractor.personalDataKey("Kowalska", "Maria");

        assertEquals(List.of(new Candidate(maria.uuid(), true)),
                index.candidates(marriedKey, EventDate.parse("", 1980), registry));
        assertTrue(index.candidates(marriedKey, EventDate.parse("", 1901), registry).isEmpty());
        assertEquals(List.of(new Candidate(maria.uuid(), false)),
                index.candidates(maidenKey, EventDate.parse("", 1901), registry));
    }

    @Test
    void suggestionDescribesMarriageMatchAndCollision() {
        MatchSuggestion suggestion = MatchSuggestion.of(UUID.randomUUID(), UUID.randomUUID(), DOUBTFUL, true, true);

        assertTrue(suggestion.reasons().getFirst().contains("małżeństwa"));
        assertTrue(suggestion.reasons().stream().anyMatch(r -> r.contains("zbieg")));
        assertTrue(suggestion.reasons().contains("Różne miejsca"));
    }
}
