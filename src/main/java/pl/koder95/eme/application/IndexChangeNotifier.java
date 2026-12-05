package pl.koder95.eme.application;

import lombok.extern.java.Log;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Level;

/**
 * Lista {@link IndexChangeListener słuchaczy} współdzielona przez serwisy zmieniające indeksy.
 * Błąd słuchacza jest logowany i nie przerywa operacji na indeksach.
 */
@Log
public class IndexChangeNotifier {

    private final List<IndexChangeListener> listeners = new CopyOnWriteArrayList<>();

    public void addListener(IndexChangeListener listener) {
        listeners.add(Objects.requireNonNull(listener, "listener must not be null"));
    }

    public void notifyListeners() {
        for (IndexChangeListener listener : listeners) {
            try {
                listener.indicesChanged();
            } catch (RuntimeException ex) {
                log.log(Level.WARNING, "Nie udało się zaktualizować danych po zmianie indeksów", ex);
            }
        }
    }
}
