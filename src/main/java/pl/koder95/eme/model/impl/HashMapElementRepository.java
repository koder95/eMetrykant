package pl.koder95.eme.model.impl;

import pl.koder95.eme.model.ElementIndex;
import pl.koder95.eme.model.ElementRepository;

import java.util.HashMap;
import java.util.Map;

/**
 * In-memory implementacja {@link ElementRepository} używająca mapy typu {@link HashMap} do przechowywania danych.
 */
public class HashMapElementRepository extends MapElementRepository {
    public HashMapElementRepository() {
        super(new HashMap<>());
    }

    public HashMapElementRepository(Map<String, ElementIndex> indexMap) {
        super(new HashMap<>(indexMap));
    }
}
