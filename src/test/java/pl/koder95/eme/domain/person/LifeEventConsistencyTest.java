package pl.koder95.eme.domain.person;

import org.junit.jupiter.api.Test;
import pl.koder95.eme.domain.index.BookType;
import pl.koder95.eme.domain.index.UniqueActNumber;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LifeEventConsistencyTest {

    private static LifeEvent event(BookType type, int number, int year, Role role, String date, String place) {
        PersonAppearance appearance = new PersonAppearance(new UniqueActNumber(type, year, number, ""), role);
        return new LifeEvent(appearance, EventDate.parse(date, year), place, "", "", "", "", null, "", null, "");
    }

    @Test
    void parsesCommonDateFormatsAndFallsBackToActYear() {
        assertEquals(LocalDate.of(1950, 5, 1), EventDate.parse("1950-05-01", 1900).day());
        assertEquals(LocalDate.of(1950, 5, 1), EventDate.parse("1.5.1950", 1900).day());
        assertEquals(LocalDate.of(1960, 3, 12), EventDate.parse("12.03.1960 godz. 14:30", 1900).day());
        assertEquals(new EventDate(1951, null), EventDate.parse("ok. 1951", 1900));
        assertEquals(new EventDate(1900, null), EventDate.parse("", 1900));
        assertEquals(new EventDate(1950, null), EventDate.parse("31.02.1950", 1900), "invalid day keeps the year");
    }

    @Test
    void comparesWithAvailablePrecision() {
        EventDate day = EventDate.parse("1950-05-01", 0);
        EventDate year = EventDate.parse("", 1950);
        assertEquals(0, day.compareLeniently(year), "same year without day cannot be ordered");
        assertTrue(day.isBefore(EventDate.parse("1950-05-02", 0)));
        assertEquals(0, EventDate.UNKNOWN.compareLeniently(day));
    }

    @Test
    void baptismMustBeFirstAndDeathLast() {
        LifeEvent baptism = event(BookType.LIBER_BAPTISMORUM, 1, 1900, Role.BAPTIZED, "", "");
        LifeEvent marriage = event(BookType.LIBER_MATRIMONIORUM, 2, 1925, Role.HUSBAND, "", "");
        LifeEvent death = event(BookType.LIBER_DEFUNCTORUM, 3, 1960, Role.DECEASED, "", "");
        LifeEvent earlyDeath = event(BookType.LIBER_DEFUNCTORUM, 4, 1920, Role.DECEASED, "", "");
        LifeEvent lateBaptism = event(BookType.LIBER_BAPTISMORUM, 5, 1930, Role.BAPTIZED, "", "");

        assertTrue(LifeEventConsistency.violation(List.of(baptism, marriage, death)).isEmpty());
        assertTrue(LifeEventConsistency.violation(List.of(marriage, earlyDeath)).isPresent());
        assertTrue(LifeEventConsistency.violation(List.of(lateBaptism, marriage)).isPresent());
        assertTrue(LifeEventConsistency.violation(List.of(baptism, lateBaptism)).isPresent(), "only one baptism");
    }

    @Test
    void confirmationCannotFollowMarriage() {
        LifeEvent marriage = event(BookType.LIBER_MATRIMONIORUM, 2, 1925, Role.WIFE, "", "");
        LifeEvent confirmation = event(BookType.LIBER_CONFIRMATORUM, 3, 1926, Role.CONFIRMED, "", "");
        LifeEvent earlyConfirmation = event(BookType.LIBER_CONFIRMATORUM, 4, 1915, Role.CONFIRMED, "", "");

        assertTrue(LifeEventConsistency.violation(List.of(marriage, confirmation)).isPresent());
        assertTrue(LifeEventConsistency.violation(List.of(marriage, earlyConfirmation)).isEmpty());
    }

    @Test
    void sameDayEventsMustShareThePlace() {
        LifeEvent baptism = event(BookType.LIBER_BAPTISMORUM, 1, 1950, Role.BAPTIZED, "1950-05-01", "Wola");
        LifeEvent confirmationElsewhere = event(BookType.LIBER_CONFIRMATORUM, 2, 1950, Role.CONFIRMED, "1950-05-01", "Kraków");
        LifeEvent confirmationHere = event(BookType.LIBER_CONFIRMATORUM, 3, 1950, Role.CONFIRMED, "1950-05-01", "wola");

        assertTrue(LifeEventConsistency.violation(List.of(baptism, confirmationElsewhere)).isPresent());
        assertTrue(LifeEventConsistency.violation(List.of(baptism, confirmationHere)).isEmpty(),
                "adult initiation: baptism and confirmation on the same day in the same place");
    }

    @Test
    void differentParentsContradictIdentity() {
        PersonAppearance a = new PersonAppearance(new UniqueActNumber(BookType.LIBER_BAPTISMORUM, 1900, 1, ""), Role.BAPTIZED);
        PersonAppearance b = new PersonAppearance(new UniqueActNumber(BookType.LIBER_DEFUNCTORUM, 1960, 1, ""), Role.DECEASED);
        LifeEvent baptism = new LifeEvent(a, EventDate.parse("", 1900), "", "", "Piotr", "Anna", "", null, "", null, "");
        LifeEvent sameParents = new LifeEvent(b, EventDate.parse("", 1960), "", "", "piotr", "", "", null, "", null, "");
        LifeEvent otherParents = new LifeEvent(b, EventDate.parse("", 1960), "", "", "Paweł", "Anna", "", null, "", null, "");

        LifeEventConsistency.Evidence matching = LifeEventConsistency.compare(List.of(baptism), List.of(sameParents));
        assertFalse(matching.isContradictory());
        assertTrue(matching.confidence() > LifeEventConsistency.BASE_CONFIDENCE);
        assertTrue(LifeEventConsistency.compare(List.of(baptism), List.of(otherParents)).isContradictory());
    }

    @Test
    void personAppearsAtMostOnceInAnAct() {
        UniqueActNumber act = new UniqueActNumber(BookType.LIBER_MATRIMONIORUM, 1925, 3, "");
        LifeEvent husband = new LifeEvent(new PersonAppearance(act, Role.HUSBAND), EventDate.parse("", 1925),
                "", "", "", "", "Kowalska", null, "", null, "");
        LifeEvent wife = new LifeEvent(new PersonAppearance(act, Role.WIFE), EventDate.parse("", 1925),
                "", "", "", "", "Nowak", null, "", null, "");

        assertTrue(LifeEventConsistency.violation(List.of(husband, wife)).isPresent());
    }

    @Test
    void baptismAndBirthDetailsAreComparedWithAvailablePrecision() {
        PersonAppearance a = new PersonAppearance(new UniqueActNumber(BookType.LIBER_BAPTISMORUM, 1900, 1, ""), Role.BAPTIZED);
        PersonAppearance b = new PersonAppearance(new UniqueActNumber(BookType.LIBER_MATRIMONIORUM, 1925, 1, ""), Role.HUSBAND);
        LifeEvent baptism = new LifeEvent(a, EventDate.parse("", 1900), "", "", "", "", "",
                EventDate.parse("1900", 0), "", EventDate.parse("1899", 0), "");
        LifeEvent otherYear = new LifeEvent(b, EventDate.parse("", 1925), "", "", "", "", "",
                EventDate.parse("1901", 0), "", null, "");
        LifeEvent sameYearWithDay = new LifeEvent(b, EventDate.parse("", 1925), "", "", "", "", "",
                EventDate.parse("1900-04-02", 0), "", EventDate.parse("12.12.1899", 0), "");
        LifeEvent otherBirthYear = new LifeEvent(b, EventDate.parse("", 1925), "", "", "", "", "",
                null, "", EventDate.parse("1898", 0), "");

        assertTrue(LifeEventConsistency.compare(List.of(baptism), List.of(otherYear)).isContradictory());
        assertFalse(LifeEventConsistency.compare(List.of(baptism), List.of(sameYearWithDay)).isContradictory());
        assertTrue(LifeEventConsistency.compare(List.of(baptism), List.of(otherBirthYear)).isContradictory());
    }
}
