package pl.koder95.eme.domain.person;

import pl.koder95.eme.model.RepositoryException;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Rejestr fizycznych osób i ich wystąpień w aktach.
 *
 * <p>Inwarianty:</p>
 * <ul>
 *     <li>para (akt, rola) należy najwyżej do jednej osoby,</li>
 *     <li>osoba ma najwyżej jedno wystąpienie roli {@link Role#isUniquePerPerson() unikalnej}.</li>
 * </ul>
 *
 * <p>Operacje {@link #merge(UUID, UUID)} i {@link #split(UUID, Set)} pozwalają
 * scalać dane omyłkowo rozdzielone między dwie osoby oraz dzielić dane
 * omyłkowo przypisane jednej osobie.</p>
 */
public class PersonRegistry {

    private final Map<UUID, UniquePerson> people = new LinkedHashMap<>();
    private final Map<UUID, Set<PersonAppearance>> appearances = new LinkedHashMap<>();
    private final Map<PersonAppearance, UUID> owners = new HashMap<>();
    private final Set<Set<UUID>> rejectedMatches = new LinkedHashSet<>();

    /**
     * Rejestruje osobę bez wystąpień.
     *
     * @throws RepositoryException gdy osoba jest nieznana albo już zarejestrowana
     */
    public UniquePerson register(UniquePerson person) {
        if (person == null || UniquePerson.UNKNOWN.equals(person)) {
            throw new RepositoryException("Cannot register an unknown person");
        }
        if (people.containsKey(person.uuid())) {
            throw new RepositoryException("Person already registered: " + person.uuid());
        }
        people.put(person.uuid(), person);
        appearances.put(person.uuid(), new LinkedHashSet<>());
        return person;
    }

    /**
     * Przypisuje osobie wystąpienie w akcie.
     *
     * @throws RepositoryException gdy wystąpienie należy już do innej osoby
     * albo narusza unikalność roli
     */
    public void addAppearance(UUID personId, PersonAppearance appearance) {
        UniquePerson person = require(personId);
        Objects.requireNonNull(appearance, "appearance must not be null");
        UUID owner = owners.get(appearance);
        if (owner != null) {
            if (owner.equals(personId)) {
                return;
            }
            throw new RepositoryException("Appearance " + appearance + " already belongs to person " + owner);
        }
        Set<PersonAppearance> own = appearances.get(person.uuid());
        if (appearance.role().isUniquePerPerson()
                && own.stream().anyMatch(a -> a.role() == appearance.role())) {
            throw new RepositoryException("Person " + personId + " already has a "
                    + appearance.role() + " appearance");
        }
        own.add(appearance);
        owners.put(appearance, personId);
    }

    /**
     * Scala dwie osoby w jedną: wystąpienia {@code sourceId} przechodzą
     * na {@code targetId}, a osoba źródłowa znika z rejestru.
     *
     * @return osoba docelowa
     * @throws RepositoryException gdy scalenie naruszyłoby unikalność ról
     * (np. obie osoby mają akt chrztu)
     */
    public UniquePerson merge(UUID targetId, UUID sourceId) {
        UniquePerson target = require(targetId);
        UniquePerson source = require(sourceId);
        if (targetId.equals(sourceId)) {
            return target;
        }
        Set<PersonAppearance> targetApps = appearances.get(targetId);
        Set<PersonAppearance> sourceApps = appearances.get(sourceId);
        for (PersonAppearance sourceApp : sourceApps) {
            if (sourceApp.role().isUniquePerPerson()
                    && targetApps.stream().anyMatch(a -> a.role() == sourceApp.role())) {
                throw new RepositoryException("Cannot merge " + source.uuid() + " into " + target.uuid()
                        + ": both have a " + sourceApp.role() + " appearance");
            }
        }
        sourceApps.forEach(app -> owners.put(app, targetId));
        targetApps.addAll(sourceApps);
        appearances.remove(sourceId);
        people.remove(sourceId);
        transferRejections(sourceId, targetId);
        return target;
    }

    /**
     * Zapisuje ręczną decyzję, że dwie osoby nie są tą samą osobą.
     */
    public void rejectMatch(UUID first, UUID second) {
        require(first);
        require(second);
        if (first.equals(second)) {
            throw new RepositoryException("Cannot reject a match of a person with itself: " + first);
        }
        rejectedMatches.add(Set.of(first, second));
    }

    /**
     * @return {@code true}, gdy dla tej pary zapisano decyzję „to różne osoby”
     */
    public boolean isRejected(UUID first, UUID second) {
        return !first.equals(second) && rejectedMatches.contains(Set.of(first, second));
    }

    /**
     * @return pary osób odrzucone ręcznie (każda para to zbiór dwóch identyfikatorów)
     */
    public Collection<Set<UUID>> getRejectedMatches() {
        return List.copyOf(rejectedMatches);
    }

    /**
     * Odpina wystąpienie od osoby, do której należy (np. gdy akt zniknął z indeksów).
     *
     * @return dotychczasowy właściciel albo {@link Optional#empty()}, gdy wystąpienie było wolne
     */
    public Optional<UUID> detach(PersonAppearance appearance) {
        UUID owner = owners.remove(appearance);
        if (owner != null) {
            appearances.get(owner).remove(appearance);
        }
        return Optional.ofNullable(owner);
    }

    /**
     * Zmienia dane personalne osoby, zachowując jej identyfikator i wystąpienia.
     *
     * @return osoba po zmianie
     * @throws RepositoryException gdy nowe dane są niekompletne
     */
    public UniquePerson rename(UUID personId, String surname, String name) {
        require(personId);
        UniquePerson renamed = new UniquePerson(personId, surname, name);
        if (UniquePerson.UNKNOWN.equals(renamed)) {
            throw new RepositoryException("Cannot rename person " + personId + " to incomplete data");
        }
        people.put(personId, renamed);
        return renamed;
    }

    /**
     * Usuwa osobę bez wystąpień razem z odrzuceniami, w których występuje.
     *
     * @throws RepositoryException gdy osoba ma jeszcze wystąpienia
     */
    public void remove(UUID personId) {
        require(personId);
        if (!appearances.get(personId).isEmpty()) {
            throw new RepositoryException("Cannot remove person " + personId + " with appearances");
        }
        people.remove(personId);
        appearances.remove(personId);
        rejectedMatches.removeIf(pair -> pair.contains(personId));
    }

    /**
     * @return niezależna kopia rejestru (zmiany kopii nie wpływają na oryginał)
     */
    public PersonRegistry copy() {
        PersonRegistry copy = new PersonRegistry();
        copy.copyFrom(this);
        return copy;
    }

    /**
     * Zastępuje stan rejestru stanem {@code other} (np. kopii po udanym zapisie).
     */
    public void replaceWith(PersonRegistry other) {
        if (other != this) {
            copyFrom(other);
        }
    }

    private void copyFrom(PersonRegistry other) {
        people.clear();
        appearances.clear();
        owners.clear();
        rejectedMatches.clear();
        people.putAll(other.people);
        other.appearances.forEach((id, apps) -> appearances.put(id, new LinkedHashSet<>(apps)));
        owners.putAll(other.owners);
        rejectedMatches.addAll(other.rejectedMatches);
    }

    private void transferRejections(UUID sourceId, UUID targetId) {
        List<Set<UUID>> moved = rejectedMatches.stream().filter(pair -> pair.contains(sourceId)).toList();
        rejectedMatches.removeAll(moved);
        for (Set<UUID> pair : moved) {
            UUID other = pair.stream().filter(id -> !id.equals(sourceId)).findFirst().orElseThrow();
            if (!other.equals(targetId)) {
                rejectedMatches.add(Set.of(other, targetId));
            }
        }
    }

    /**
     * Wydziela część wystąpień osoby do nowej osoby (nowy UUID, te same dane personalne).
     *
     * @return nowo utworzona osoba
     * @throws RepositoryException gdy wskazane wystąpienia nie należą do osoby
     * albo obejmują wszystkie jej wystąpienia
     */
    public UniquePerson split(UUID personId, Set<PersonAppearance> extracted) {
        UniquePerson person = require(personId);
        if (extracted == null || extracted.isEmpty()) {
            throw new RepositoryException("Nothing to split from person " + personId);
        }
        Set<PersonAppearance> own = appearances.get(personId);
        if (!own.containsAll(extracted)) {
            throw new RepositoryException("Some appearances do not belong to person " + personId);
        }
        if (own.size() == extracted.size()) {
            throw new RepositoryException("Cannot extract all appearances from person " + personId);
        }
        UniquePerson created = register(new UniquePerson(person.surname(), person.name()));
        own.removeAll(extracted);
        Set<PersonAppearance> createdApps = appearances.get(created.uuid());
        createdApps.addAll(extracted);
        extracted.forEach(app -> owners.put(app, created.uuid()));
        return created;
    }

    public Optional<UniquePerson> find(UUID personId) {
        return Optional.ofNullable(people.get(personId));
    }

    public Collection<UniquePerson> getPeople() {
        return Collections.unmodifiableCollection(people.values());
    }

    public Set<PersonAppearance> getAppearances(UUID personId) {
        require(personId);
        return Collections.unmodifiableSet(appearances.get(personId));
    }

    /**
     * @return właściciel wystąpienia, jeśli ktoś je już posiada
     */
    public Optional<UUID> findOwner(PersonAppearance appearance) {
        return Optional.ofNullable(owners.get(appearance));
    }

    public boolean isOwned(PersonAppearance appearance) {
        return owners.containsKey(appearance);
    }

    private UniquePerson require(UUID personId) {
        UniquePerson person = people.get(Objects.requireNonNull(personId, "personId must not be null"));
        if (person == null) {
            throw new RepositoryException("Unknown person: " + personId);
        }
        return person;
    }
}
