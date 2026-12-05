package pl.koder95.eme.domain.person;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Data zdarzenia z dokładnością do dnia albo — gdy pełna data nie jest znana — do roku.
 *
 * <p>Pola dat w indeksach są tekstem wpisywanym ręcznie, więc parser jest tolerancyjny:
 * rozpoznaje {@code rrrr-mm-dd} oraz {@code dd.mm.rrrr} (także z separatorami {@code -} i {@code /}),
 * ignorując dopiski (np. godzinę zgonu). Jeśli tekst zawiera sam rok, zapamiętywany jest rok.
 * W pozostałych przypadkach używany jest rok zastępczy (rok aktu z
 * {@link pl.koder95.eme.domain.index.UniqueActNumber unikalnego numeru}).</p>
 *
 * @param year rok zdarzenia; {@code 0} oznacza rok nieznany
 * @param day  pełna data albo {@code null}, gdy znany jest tylko rok
 */
public record EventDate(int year, LocalDate day) {

    public static final EventDate UNKNOWN = new EventDate(0, null);

    private static final Pattern ISO = Pattern.compile("(?<!\\d)(\\d{4})[-./](\\d{1,2})[-./](\\d{1,2})(?!\\d)");
    private static final Pattern EUROPEAN = Pattern.compile("(?<!\\d)(\\d{1,2})[-./](\\d{1,2})[-./](\\d{4})(?!\\d)");
    private static final Pattern YEAR = Pattern.compile("(?<!\\d)(\\d{4})(?!\\d)");

    public EventDate {
        if (day != null) {
            year = day.getYear();
        }
    }

    /**
     * @param text         tekst daty z indeksu (może być pusty)
     * @param fallbackYear rok używany, gdy tekst nie zawiera daty ani roku
     */
    public static EventDate parse(String text, int fallbackYear) {
        return parseExplicit(text).orElseGet(() -> fallbackYear > 0 ? new EventDate(fallbackYear, null) : UNKNOWN);
    }

    /**
     * @return data odczytana z tekstu albo {@link Optional#empty()}, gdy tekst jej nie zawiera
     */
    public static Optional<EventDate> parseExplicit(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        Matcher iso = ISO.matcher(text);
        if (iso.find()) {
            Optional<LocalDate> date = date(iso.group(1), iso.group(2), iso.group(3));
            if (date.isPresent()) {
                return date.map(d -> new EventDate(d.getYear(), d));
            }
        }
        Matcher european = EUROPEAN.matcher(text);
        if (european.find()) {
            Optional<LocalDate> date = date(european.group(3), european.group(2), european.group(1));
            if (date.isPresent()) {
                return date.map(d -> new EventDate(d.getYear(), d));
            }
        }
        Matcher year = YEAR.matcher(text);
        if (year.find()) {
            return Optional.of(new EventDate(Integer.parseInt(year.group(1)), null));
        }
        return Optional.empty();
    }

    private static Optional<LocalDate> date(String year, String month, String day) {
        try {
            return Optional.of(LocalDate.of(Integer.parseInt(year), Integer.parseInt(month), Integer.parseInt(day)));
        } catch (DateTimeException | NumberFormatException ex) {
            return Optional.empty();
        }
    }

    public boolean isKnown() {
        return year > 0;
    }

    public boolean hasDay() {
        return day != null;
    }

    /**
     * Porównanie z dokładnością, na jaką pozwalają obie daty: dzień, gdy obie go znają,
     * w przeciwnym razie rok.
     *
     * @return ujemna, gdy ta data jest na pewno wcześniejsza; dodatnia, gdy na pewno późniejsza;
     * {@code 0}, gdy daty są równe albo nie da się ich rozróżnić (także gdy któraś jest nieznana)
     */
    public int compareLeniently(EventDate other) {
        if (!isKnown() || other == null || !other.isKnown()) {
            return 0;
        }
        if (hasDay() && other.hasDay()) {
            return day.compareTo(other.day);
        }
        return Integer.compare(year, other.year);
    }

    public boolean isBefore(EventDate other) {
        return compareLeniently(other) < 0;
    }

    public boolean isAfter(EventDate other) {
        return compareLeniently(other) > 0;
    }

    /**
     * @return {@code true}, gdy obie daty znają dzień i jest to ten sam dzień
     */
    public boolean isSameDay(EventDate other) {
        return other != null && hasDay() && other.hasDay() && day.equals(other.day);
    }

    /**
     * @return {@code true}, gdy obie daty znają dzień i są to różne dni
     */
    public boolean differsByDay(EventDate other) {
        return other != null && hasDay() && other.hasDay() && !day.equals(other.day);
    }

    @Override
    public String toString() {
        if (hasDay()) {
            return day.toString();
        }
        return isKnown() ? Integer.toString(year) : "?";
    }
}
