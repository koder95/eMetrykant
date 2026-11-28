package pl.koder95.eme.model.impl;

import lombok.Getter;
import pl.koder95.eme.model.ElementIndex;
import pl.koder95.eme.model.ElementRepository;
import pl.koder95.eme.model.RepositoryException;

import java.util.ArrayList;
import java.util.function.Function;

/**
 * In-memory abstrakcyjna implementacja {@link ElementRepository}.
 */
public abstract class InMemoryElementRepository implements ElementRepository {

    private static final Function<String, ElementIndex> DEFAULT_INDEX_FACTORY =
            id -> new ElementIndex(id, new ArrayList<>());
    @Getter
    private Function<String, ElementIndex> indexFactory = DEFAULT_INDEX_FACTORY;

    public void setIndexFactory(Function<String, ElementIndex> indexFactory) {
        this.indexFactory = indexFactory == null ? DEFAULT_INDEX_FACTORY : indexFactory;
    }

    @Override
    public void createIndex(String id) {
        if (existsId(id)) {
            throw new RepositoryException(
                    "Cannot create an index with id: " + id,
                    new IllegalArgumentException("Index already exists: " + id)
            );
        }
        ElementIndex index = indexFactory.apply(id);
        if (index == null) {
            throw new RepositoryException(
                    "Cannot create an index with id: " + id,
                    new IllegalArgumentException("Index factory returned null for id: " + id)
            );
        }
        if (index.id().equals(id)) {
            set(index);
            return;
        }
        throw new RepositoryException(
                "Cannot create an index with id: " + id,
                new IllegalArgumentException("Identifiers doesn't match")
        );
    }

    public abstract void set(ElementIndex index);

    public abstract boolean existsId(String id);
}
