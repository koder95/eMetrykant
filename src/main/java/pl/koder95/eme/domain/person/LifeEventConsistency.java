package pl.koder95.eme.domain.person;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Reguły integralności danych jednej osoby i ocena, czy dwa zbiory zdarzeń mogą
 * należeć do tej samej osoby.
 *
 * <p>Reguły chronologii (porównania z dokładnością, na jaką pozwalają daty —
 * zob. {@link EventDate#compareLeniently(EventDate)}):</p>
 * <ul>
 *     <li>najwyżej jeden chrzest, jedno bierzmowanie i jeden zgon,</li>
 *     <li>chrzest jest pierwszym zdarzeniem — żadne inne nie może go poprzedzać,</li>
 *     <li>zgon jest ostatnim zdarzeniem — żadne inne nie może po nim nastąpić,</li>
 *     <li>bierzmowanie nie może nastąpić po pierwszym małżeństwie,</li>
 *     <li>osoba występuje w danym akcie najwyżej raz (np. nie może być oboma małżonkami),</li>
 *     <li>dwa różne akty tego samego dnia muszą mieć to samo miejsce
 *     (o ile oba je podają) i różne role.</li>
 * </ul>
 *
 * <p>Przy porównaniu dwóch zbiorów zdarzeń sprzecznością jest także różnica
 * znanych imion rodziców oraz różnica daty (z dokładnością znaną w obu aktach) lub miejsca chrztu albo urodzenia
 * (np. zadeklarowanych w akcie małżeństwa względem aktu chrztu). Różne miejsca
 * zamieszkania nie wykluczają tożsamości (przeprowadzki), ale są
 * {@link Evidence#softConflicts() wątpliwością}, która blokuje automatyczne przypisanie.</p>
 */
public final class LifeEventConsistency {

    /** Podstawowa pewność sugestii: zgodne dane personalne. */
    public static final double BASE_CONFIDENCE = 0.5;

    private LifeEventConsistency() {
    }

    /**
     * Wynik porównania dwóch zbiorów zdarzeń.
     *
     * @param contradiction  sprzeczność wykluczająca tożsamość, jeśli jest
     * @param supporting     przesłanki za tożsamością
     * @param softConflicts  wątpliwości, które nie wykluczają tożsamości
     * @param confidence     pewność w przedziale [{@link #BASE_CONFIDENCE}, 1]
     */
    public record Evidence(Optional<String> contradiction,
                           List<String> supporting,
                           List<String> softConflicts,
                           double confidence) {

        public boolean isContradictory() {
            return contradiction.isPresent();
        }

        /**
         * @return ta sama ocena z dodatkową wątpliwością
         */
        public Evidence withSoftConflict(String reason) {
            List<String> soft = new ArrayList<>(softConflicts);
            soft.add(reason);
            return new Evidence(contradiction, supporting, List.copyOf(soft), confidence);
        }
    }

    /**
     * Sprawdza reguły integralności zdarzeń przypisanych jednej osobie.
     *
     * @return opis pierwszego naruszenia albo {@link Optional#empty()}, gdy zdarzenia są spójne
     */
    public static Optional<String> violation(Collection<LifeEvent> events) {
        Map<Role, Integer> uniqueRoles = new EnumMap<>(Role.class);
        for (LifeEvent event : events) {
            Role role = event.role();
            if (role.isUniquePerPerson() && uniqueRoles.merge(role, 1, Integer::sum) > 1) {
                return Optional.of("Więcej niż jedno zdarzenie typu " + role);
            }
        }
        LifeEvent baptism = find(events, Role.BAPTIZED);
        LifeEvent death = find(events, Role.DECEASED);
        LifeEvent confirmation = find(events, Role.CONFIRMED);
        for (LifeEvent event : events) {
            if (baptism != null && event != baptism && event.date().isBefore(baptism.date())) {
                return Optional.of("Zdarzenie " + describe(event) + " przed chrztem " + describe(baptism));
            }
            if (death != null && event != death && event.date().isAfter(death.date())) {
                return Optional.of("Zdarzenie " + describe(event) + " po zgonie " + describe(death));
            }
            if (confirmation != null && event.isMarriage() && confirmation.date().isAfter(event.date())) {
                return Optional.of("Bierzmowanie " + describe(confirmation) + " po małżeństwie " + describe(event));
            }
        }
        List<LifeEvent> list = List.copyOf(events);
        for (int i = 0; i < list.size(); i++) {
            for (int j = i + 1; j < list.size(); j++) {
                LifeEvent a = list.get(i);
                LifeEvent b = list.get(j);
                if (a.appearance().act().equals(b.appearance().act())) {
                    return Optional.of("Dwa wystąpienia w tym samym akcie (np. oboje małżonkowie): "
                            + describe(a) + ", " + describe(b));
                }
                if (!a.date().isSameDay(b.date())) {
                    continue;
                }
                if (differ(a.place(), b.place())) {
                    return Optional.of("Dwa zdarzenia tego samego dnia w różnych miejscach: "
                            + describe(a) + ", " + describe(b));
                }
                if (a.role() == b.role()) {
                    return Optional.of("Dwa zdarzenia " + a.role() + " tego samego dnia: "
                            + describe(a) + ", " + describe(b));
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Ocenia, czy zdarzenia {@code first} i {@code second} mogą należeć do jednej osoby.
     */
    public static Evidence compare(Collection<LifeEvent> first, Collection<LifeEvent> second) {
        List<LifeEvent> union = new ArrayList<>(first);
        union.addAll(second);
        Optional<String> violation = violation(union);
        if (violation.isPresent()) {
            return new Evidence(violation, List.of(), List.of(), 0);
        }
        Set<String> supporting = new LinkedHashSet<>();
        Set<String> soft = new LinkedHashSet<>();
        double confidence = BASE_CONFIDENCE;
        boolean parentsMatch = false;
        boolean detailsMatch = false;
        boolean residenceMatch = false;
        for (LifeEvent a : first) {
            for (LifeEvent b : second) {
                if (differ(a.fatherName(), b.fatherName()) || differ(a.motherName(), b.motherName())) {
                    return contradiction("Różne dane rodziców: " + describe(a) + ", " + describe(b));
                }
                if (a.baptismDate().compareLeniently(b.baptismDate()) != 0 || differ(a.baptismPlace(), b.baptismPlace())) {
                    return contradiction("Różne dane chrztu: " + describe(a) + ", " + describe(b));
                }
                if (a.birthDate().compareLeniently(b.birthDate()) != 0 || differ(a.birthPlace(), b.birthPlace())) {
                    return contradiction("Różne dane urodzenia: " + describe(a) + ", " + describe(b));
                }
                parentsMatch |= same(a.fatherName(), b.fatherName()) || same(a.motherName(), b.motherName());
                detailsMatch |= a.baptismDate().isSameDay(b.baptismDate()) || same(a.baptismPlace(), b.baptismPlace())
                        || a.birthDate().isSameDay(b.birthDate()) || same(a.birthPlace(), b.birthPlace());
                if (differ(a.residence(), b.residence())) {
                    soft.add("Różne miejsca zamieszkania: " + a.residence() + " / " + b.residence());
                } else if (same(a.residence(), b.residence())) {
                    residenceMatch = true;
                }
            }
        }
        if (parentsMatch) {
            supporting.add("Zgodne dane rodziców w powiązanych aktach");
            confidence += 0.3;
        }
        if (detailsMatch) {
            supporting.add("Zgodne daty lub miejsca chrztu/urodzenia");
            confidence += 0.1;
        }
        if (residenceMatch) {
            supporting.add("Zgodne miejsce zamieszkania");
            confidence += 0.1;
        }
        return new Evidence(Optional.empty(), List.copyOf(supporting), List.copyOf(soft), Math.min(1.0, confidence));
    }

    private static Evidence contradiction(String reason) {
        return new Evidence(Optional.of(reason), List.of(), List.of(), 0);
    }

    private static LifeEvent find(Collection<LifeEvent> events, Role role) {
        return events.stream().filter(e -> e.role() == role).findFirst().orElse(null);
    }

    private static boolean differ(String a, String b) {
        return !a.isBlank() && !b.isBlank() && !a.equals(b);
    }

    private static boolean same(String a, String b) {
        return !a.isBlank() && a.equals(b);
    }

    private static String describe(LifeEvent event) {
        return event.role() + " " + event.appearance().act().toString() + " (" + event.date() + ")";
    }
}
