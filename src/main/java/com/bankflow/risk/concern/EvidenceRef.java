package com.bankflow.risk.concern;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class EvidenceRef {
    private final EvidenceType type;
    private final String label;
    private final Map<String, Object> filters;
    private final List<Integer> sourceRowIndices;
    private final String targetPerson;
    private final String sourceKey;

    public EvidenceRef(EvidenceType type, String label, Map<String, Object> filters,
                       List<Integer> sourceRowIndices, String targetPerson, String sourceKey) {
        this.type = type;
        this.label = label;
        this.filters = filters == null ? Collections.<String, Object>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(filters));
        this.sourceRowIndices = sourceRowIndices == null ? Collections.<Integer>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(sourceRowIndices));
        this.targetPerson = targetPerson;
        this.sourceKey = sourceKey;
    }

    public EvidenceType getType() {
        return type;
    }

    public String getLabel() {
        return label;
    }

    public Map<String, Object> getFilters() {
        return filters;
    }

    public List<Integer> getSourceRowIndices() {
        return sourceRowIndices;
    }

    public String getTargetPerson() {
        return targetPerson;
    }

    public String getSourceKey() {
        return sourceKey;
    }
}
