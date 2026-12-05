package pl.koder95.eme.application;

import pl.koder95.eme.core.spi.MutableIndexRepository;
import pl.koder95.eme.domain.index.Book;
import pl.koder95.eme.domain.index.BookType;
import pl.koder95.eme.domain.index.Index;
import pl.koder95.eme.domain.index.UniqueActNumber;
import pl.koder95.eme.domain.index.UniqueActNumberRegistry;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Zmienne repozytorium indeksów w pamięci — do symulowania zmian w {@code indices.xml}.
 */
class TestIndexRepository implements MutableIndexRepository {

    private final List<Index> indices = new ArrayList<>();
    int saves;
    int reloads;

    static Index index(BookType type, Map<String, String> data) {
        return Index.create(new Book(type.getBookName()), data);
    }

    TestIndexRepository with(Index... added) {
        indices.addAll(List.of(added));
        return this;
    }

    List<Index> all() {
        return List.copyOf(indices);
    }

    @Override
    public List<Index> getIndices(BookType type) {
        return indices.stream().filter(i -> i.getUniqueActNumber().bookType() == type).toList();
    }

    @Override
    public Optional<Index> findByActNumber(UniqueActNumber uan) {
        return UniqueActNumberRegistry.of(indices).find(uan);
    }

    @Override
    public void reloadAll() {
        reloads++;
    }

    @Override
    public Index add(BookType type, Map<String, String> data) {
        Index created = index(type, data);
        indices.add(created);
        return created;
    }

    @Override
    public Index replace(BookType type, Index index, Map<String, String> data) {
        Index replacement = index(type, data);
        indices.set(indices.indexOf(index), replacement);
        return replacement;
    }

    @Override
    public boolean remove(BookType type, Index index) {
        return indices.remove(index);
    }

    @Override
    public void saveAll() {
        saves++;
    }
}
