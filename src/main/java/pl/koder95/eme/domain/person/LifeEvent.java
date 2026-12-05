package pl.koder95.eme.domain.person;

import pl.koder95.eme.domain.index.Index;

import java.util.Locale;
import java.util.Objects;

/**
 * Zdarzenie z życia osoby odczytane z indeksu aktu: data, miejsce i dane pomocnicze
 * potrzebne do oceny, czy dwa wystąpienia mogą dotyczyć tej samej osoby.
 *
 * <p>Nazwy pól odpowiadają {@code templates.xml}. Wartości tekstowe są znormalizowane
 * ({@link #normalize(String)}), pusty tekst oznacza brak danych.</p>
 *
 * @param appearance    wystąpienie, którego dotyczy zdarzenie
 * @param date          data zdarzenia (dzień albo rok; rok aktu, gdy indeks nie podaje daty)
 * @param place         miejsce zdarzenia (chrztu, bierzmowania, zgonu); dla małżeństwa puste
 * @param residence     miejsce zamieszkania osoby podane w akcie
 * @param fatherName    imię ojca osoby
 * @param motherName    imię matki osoby
 * @param spouseSurname nazwisko współmałżonka (tylko role małżeńskie)
 * @param baptismDate   data chrztu: własna dla aktu chrztu, deklarowana w akcie małżeństwa
 * @param baptismPlace  miejsce chrztu: własne dla aktu chrztu, deklarowane w akcie małżeństwa
 * @param birthDate     data urodzenia: z aktu chrztu albo deklarowana w akcie małżeństwa
 * @param birthPlace    miejsce urodzenia: z aktu chrztu albo deklarowane w akcie małżeństwa
 */
public record LifeEvent(PersonAppearance appearance,
                        EventDate date,
                        String place,
                        String residence,
                        String fatherName,
                        String motherName,
                        String spouseSurname,
                        EventDate baptismDate,
                        String baptismPlace,
                        EventDate birthDate,
                        String birthPlace) {

    public LifeEvent {
        Objects.requireNonNull(appearance, "appearance must not be null");
        date = date == null ? EventDate.UNKNOWN : date;
        baptismDate = baptismDate == null ? EventDate.UNKNOWN : baptismDate;
        birthDate = birthDate == null ? EventDate.UNKNOWN : birthDate;
        place = normalize(place);
        residence = normalize(residence);
        fatherName = normalize(fatherName);
        motherName = normalize(motherName);
        spouseSurname = normalize(spouseSurname);
        baptismPlace = normalize(baptismPlace);
        birthPlace = normalize(birthPlace);
    }

    /**
     * Odczytuje zdarzenie z indeksu aktu, w którym wystąpiła osoba.
     */
    public static LifeEvent of(PersonAppearance appearance, Index index) {
        int actYear = appearance.act().year();
        return switch (appearance.role()) {
            case BAPTIZED -> {
                EventDate baptism = EventDate.parse(index.getData("baptism-date"), actYear);
                String place = firstNonBlank(index.getData("baptism-place"), index.getData("birth-place"));
                yield new LifeEvent(appearance, baptism, place, "",
                        index.getData("father-name"), index.getData("mother-name"), "",
                        EventDate.parseExplicit(index.getData("baptism-date")).orElse(EventDate.UNKNOWN),
                        index.getData("baptism-place"),
                        EventDate.parseExplicit(index.getData("birth-date")).orElse(EventDate.UNKNOWN),
                        index.getData("birth-place"));
            }
            case CONFIRMED -> new LifeEvent(appearance, EventDate.parse(index.getData("date"), actYear),
                    index.getData("place"), "", "", "", "", null, "", null, "");
            case HUSBAND -> spouse(appearance, index, "husband-", "wife-surname");
            case WIFE -> spouse(appearance, index, "wife-", "husband-surname");
            case DECEASED -> new LifeEvent(appearance, EventDate.parse(index.getData("death-date-time"), actYear),
                    index.getData("death-place"), index.getData("residence"),
                    index.getData("father-name"), index.getData("mother-name"), "",
                    null, "", null, "");
        };
    }

    private static LifeEvent spouse(PersonAppearance appearance, Index index, String prefix, String spouseSurnameField) {
        return new LifeEvent(appearance,
                EventDate.parse(index.getData("date"), appearance.act().year()),
                "",
                index.getData(prefix + "residence"),
                index.getData(prefix + "father-name"),
                index.getData(prefix + "mother-name"),
                index.getData(spouseSurnameField),
                EventDate.parseExplicit(index.getData(prefix + "baptism-date")).orElse(EventDate.UNKNOWN),
                index.getData(prefix + "baptism-place"),
                EventDate.parseExplicit(index.getData(prefix + "birth-date")).orElse(EventDate.UNKNOWN),
                index.getData(prefix + "birth-place"));
    }

    public Role role() {
        return appearance.role();
    }

    public boolean isMarriage() {
        return role() == Role.HUSBAND || role() == Role.WIFE;
    }

    private static String firstNonBlank(String first, String second) {
        return first == null || first.isBlank() ? second : first;
    }

    private static final String UTF8_BOM = "﻿";

    /**
     * Normalizacja do porównań: bez BOM, bez skrajnych i wielokrotnych odstępów, małe litery ({@link Locale#ROOT}).
     */
    public static String normalize(String value) {
        if (value == null) {
            return "";
        }
        String normalized = value.startsWith(UTF8_BOM) ? value.substring(1) : value;
        return normalized.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
