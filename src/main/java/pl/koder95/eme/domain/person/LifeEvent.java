package pl.koder95.eme.domain.person;

import pl.koder95.eme.domain.index.Index;

import java.util.Comparator;
import java.util.Objects;

/**
 * Zdarzenie z życia osoby odczytane z indeksu aktu: data, miejsce i dane pomocnicze
 * potrzebne do oceny, czy dwa wystąpienia mogą dotyczyć tej samej osoby.
 *
 * <p>Nazwy pól odpowiadają {@code templates.xml}. Wartości tekstowe są znormalizowane
 * ({@link PersonalDataText#comparable(String)}), pusty tekst oznacza brak danych.</p>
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
 * @param birthDate     data urodzenia: z aktu chrztu, deklarowana w akcie małżeństwa albo z aktu zgonu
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
        place = PersonalDataText.comparable(place);
        residence = PersonalDataText.comparable(residence);
        fatherName = PersonalDataText.comparable(fatherName);
        motherName = PersonalDataText.comparable(motherName);
        spouseSurname = PersonalDataText.comparable(spouseSurname);
        baptismPlace = PersonalDataText.comparable(baptismPlace);
        birthPlace = PersonalDataText.comparable(birthPlace);
    }

    /**
     * Odczytuje zdarzenie z indeksu aktu, w którym wystąpiła osoba.
     */
    public static LifeEvent of(PersonAppearance appearance, Index index) {
        int actYear = appearance.act().year();
        return switch (appearance.role()) {
            case BAPTIZED -> {
                EventDate baptism = EventDate.parse(index.getData("baptism-date"), actYear);
                yield new LifeEvent(appearance, baptism, index.getData("baptism-place"), "",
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
                    null, "",
                    // pole może zawierać datę urodzenia albo sam wiek; wiek nie daje daty
                    EventDate.parseExplicit(index.getData("birth-date-age")).orElse(EventDate.UNKNOWN), "");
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

    /**
     * Porządek chronologiczny: rok, dzień (zdarzenia bez dnia przed zdarzeniami z dniem w tym samym roku),
     * rola (chrzest, bierzmowanie, małżeństwo, zgon), numer aktu.
     */
    public static final Comparator<LifeEvent> CHRONOLOGICAL = Comparator
            .comparingInt((LifeEvent e) -> e.date().year())
            .thenComparing(e -> e.date().day(), Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(LifeEvent::role)
            .thenComparing(e -> e.appearance().act());

    public Role role() {
        return appearance.role();
    }

    public boolean isMarriage() {
        return role() == Role.HUSBAND || role() == Role.WIFE;
    }

}
