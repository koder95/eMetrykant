package pl.koder95.eme.application;

/**
 * Słuchacz zmian indeksów zapisanych w źródle prawdy ({@code indices.xml} albo CSV).
 * Wywoływany po zapisie edycji i po ponownym wczytaniu indeksów, aby dane pochodne
 * (np. rejestr osób w {@code people.xml}) mogły się zaktualizować.
 */
@FunctionalInterface
public interface IndexChangeListener {

    void indicesChanged();
}
