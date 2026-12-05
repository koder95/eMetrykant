package pl.koder95.eme.application;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import pl.koder95.eme.domain.person.LifeEvent;
import pl.koder95.eme.domain.person.PersonAppearanceExtractor.ExtractedPerson;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Wykrywa zbiegi imion i nazwisk: co najmniej dwa różne akty tego samego dnia i w tym samym
 * miejscu (albo bez podanego miejsca) na to samo imię i nazwisko. Przy popularnych danych
 * personalnych mogą to być niespokrewnione osoby, więc dla takich kluczy nie przypisuje się
 * wystąpień automatycznie.
 */
@RequiredArgsConstructor
public class NameCollisionDetector {

    @NonNull
    private final LifeEventReader reader;

    /**
     * @return klucze danych personalnych ({@link ExtractedPerson#personalDataKey()}), które kolidują
     */
    public Set<String> collidingKeys(List<ExtractedPerson> extractions) {
        Map<String, List<LifeEvent>> byKey = new HashMap<>();
        for (ExtractedPerson extraction : extractions) {
            reader.read(extraction.appearance())
                    .filter(event -> event.date().hasDay())
                    .ifPresent(event -> byKey.computeIfAbsent(extraction.personalDataKey(),
                            ignored -> new ArrayList<>()).add(event));
        }
        Set<String> colliding = new HashSet<>();
        byKey.forEach((key, events) -> {
            if (hasCollision(events)) {
                colliding.add(key);
            }
        });
        return colliding;
    }

    private static boolean hasCollision(List<LifeEvent> events) {
        for (int i = 0; i < events.size(); i++) {
            for (int j = i + 1; j < events.size(); j++) {
                if (collide(events.get(i), events.get(j))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean collide(LifeEvent a, LifeEvent b) {
        boolean samePlace = a.place().isBlank() || b.place().isBlank() || a.place().equals(b.place());
        return !a.appearance().act().equals(b.appearance().act()) && a.date().isSameDay(b.date()) && samePlace;
    }
}
