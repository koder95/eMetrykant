package pl.koder95.eme.model.impl;

import lombok.Getter;
import pl.koder95.eme.model.ElementIndex;
import pl.koder95.eme.model.ElementRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * In-memory implementacja {@link ElementRepository} używająca mapy do przechowywania danych.
 */
public class MapElementRepository extends InMemoryElementRepository {

    private static final Function<String, ElementIndex> DEFAULT_INDEX_FACTORY =
            id -> new ElementIndex(id, new ArrayList<>());

    private final Map<String, ElementIndex> indexMap;
    @Getter
    private Function<String, ElementIndex> indexFactory = DEFAULT_INDEX_FACTORY;

    public MapElementRepository(Map<String, ElementIndex> indexMap) {
        this.indexMap = indexMap;
    }

    public void setIndexFactory(Function<String, ElementIndex> indexFactory) {
        this.indexFactory = indexFactory == null ? DEFAULT_INDEX_FACTORY : indexFactory;
    }

    @Override
    public void set(ElementIndex index) {
        indexMap.put(index.id(), index);
    }

    @Override
    public boolean existsId(String id) {
        return indexMap.containsKey(id);
    }

    @Override
    public ElementIndex getIndex(String id) {
        return indexMap.get(id);
    }

    @Override
    public void removeIndex(String id) {
        ElementIndex removed = indexMap.remove(id);
        if (removed != null) {
            boolean stillReferenced = indexMap.values().stream().anyMatch(idx -> idx == removed);
            if (!stillReferenced) {
                removed.elementList().clear();
            }
        }
    }

    @Override
    public List<ElementIndex> getIndices() {
        return indexMap.values().stream()
                .map(idx -> new ElementIndex(idx.id(), List.copyOf(idx.elementList())))
                .toList();
    }
}
