package pl.koder95.eme.model.impl;

import pl.koder95.eme.model.ElementIndex;
import pl.koder95.eme.model.ElementRepository;

import java.util.List;
import java.util.Map;

/**
 * In-memory implementacja {@link ElementRepository} używająca mapy do przechowywania danych.
 */
public class MapElementRepository extends InMemoryElementRepository {

    private final Map<String, ElementIndex> indexMap;

    public MapElementRepository(Map<String, ElementIndex> indexMap) {
        this.indexMap = indexMap;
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
