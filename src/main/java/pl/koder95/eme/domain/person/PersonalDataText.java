package pl.koder95.eme.domain.person;

import java.util.Locale;

/**
 * Wspólna normalizacja tekstu danych osobowych, aby wszystkie porównania
 * (klucze osób, nazwiska po ślubie, miejsca, imiona rodziców) działały tak samo.
 */
public final class PersonalDataText {

    private static final String UTF8_BOM = "﻿";

    private PersonalDataText() {
    }

    /**
     * Postać do wyświetlania i zapisu: bez BOM, bez skrajnych odstępów, z pojedynczymi spacjami.
     */
    public static String clean(String value) {
        if (value == null) {
            return "";
        }
        String cleaned = value.startsWith(UTF8_BOM) ? value.substring(1) : value;
        return cleaned.trim().replaceAll("\\s+", " ");
    }

    /**
     * Postać do porównań: {@link #clean(String)} i małe litery ({@link Locale#ROOT}).
     */
    public static String comparable(String value) {
        return clean(value).toLowerCase(Locale.ROOT);
    }

    /**
     * @return klucz osoby {@code nazwisko|imię} w postaci do porównań
     */
    public static String personKey(String surname, String name) {
        return comparable(surname) + "|" + comparable(name);
    }
}
