package com.bankflow.risk.concern;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class ConcernItem {
    private final String id;
    private final String name;
    private final ConcernLevel level;
    private ConcernStatus status = ConcernStatus.UNKNOWN;
    private ConcernDataStatus dataStatus = ConcernDataStatus.MISSING;
    private final List<MetricValue> actualValues = new ArrayList<>();
    private String triggerCondition = "";
    private String basisNote = "";
    private final List<EvidenceRef> evidence = new ArrayList<>();
    private String unknownReason = "";
    private int displayOrder;

    public ConcernItem(String id, String name, ConcernLevel level, int displayOrder) {
        this.id = id;
        this.name = name;
        this.level = level;
        this.displayOrder = displayOrder;
    }

    public ConcernItem status(ConcernStatus status) {
        this.status = status;
        return this;
    }

    public ConcernItem dataStatus(ConcernDataStatus dataStatus) {
        this.dataStatus = dataStatus;
        return this;
    }

    public ConcernItem actualValue(MetricValue value) {
        if (value != null) actualValues.add(value);
        return this;
    }

    public ConcernItem triggerCondition(String triggerCondition) {
        this.triggerCondition = triggerCondition == null ? "" : triggerCondition;
        return this;
    }

    public ConcernItem basisNote(String basisNote) {
        this.basisNote = basisNote == null ? "" : basisNote;
        return this;
    }

    public ConcernItem evidence(EvidenceRef evidence) {
        if (evidence != null) this.evidence.add(evidence);
        return this;
    }

    public ConcernItem unknownReason(String unknownReason) {
        this.unknownReason = unknownReason == null ? "" : unknownReason;
        return this;
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public ConcernLevel getLevel() {
        return level;
    }

    public ConcernStatus getStatus() {
        return status;
    }

    public ConcernDataStatus getDataStatus() {
        return dataStatus;
    }

    public List<MetricValue> getActualValues() {
        return Collections.unmodifiableList(actualValues);
    }

    public String getTriggerCondition() {
        return triggerCondition;
    }

    public String getBasisNote() {
        return basisNote;
    }

    public List<EvidenceRef> getEvidence() {
        return Collections.unmodifiableList(evidence);
    }

    public String getUnknownReason() {
        return unknownReason;
    }

    public int getDisplayOrder() {
        return displayOrder;
    }
}
