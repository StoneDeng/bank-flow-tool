package com.bankflow.risk.concern;

import com.bankflow.model.DataSourceKey;
import com.bankflow.model.DataSourceStatus;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ConcernResult {
    private final String subject;
    private final List<ConcernItem> items = new ArrayList<>();
    private final Map<DataSourceKey, DataSourceStatus> dataStatuses;
    private final String analysisRunId;
    private final String rulesetVersion;
    private final String metricSchemaVersion;
    private final LocalDateTime generatedAt;
    private ConcernLevel overallLevel = ConcernLevel.NONE;

    public ConcernResult(String subject, Map<DataSourceKey, DataSourceStatus> dataStatuses,
                         String analysisRunId, String rulesetVersion,
                         String metricSchemaVersion, LocalDateTime generatedAt) {
        this.subject = subject;
        this.dataStatuses = dataStatuses == null ? Collections.<DataSourceKey, DataSourceStatus>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(dataStatuses));
        this.analysisRunId = analysisRunId;
        this.rulesetVersion = rulesetVersion;
        this.metricSchemaVersion = metricSchemaVersion;
        this.generatedAt = generatedAt;
    }

    public void addItem(ConcernItem item) {
        if (item != null) items.add(item);
    }

    public void addAll(List<ConcernItem> values) {
        if (values != null) items.addAll(values);
    }

    public void recalculateLevel() {
        boolean key = false;
        boolean suggested = false;
        for (ConcernItem item : items) {
            if (item.getStatus() != ConcernStatus.HIT) continue;
            if (item.getLevel() == ConcernLevel.KEY) key = true;
            if (item.getLevel() == ConcernLevel.SUGGESTED) suggested = true;
        }
        overallLevel = key ? ConcernLevel.KEY : suggested ? ConcernLevel.SUGGESTED : ConcernLevel.NONE;
    }

    public String getSubject() {
        return subject;
    }

    public ConcernLevel getOverallLevel() {
        return overallLevel;
    }

    public List<ConcernItem> getItems() {
        return Collections.unmodifiableList(items);
    }

    public Map<DataSourceKey, DataSourceStatus> getDataStatuses() {
        return dataStatuses;
    }

    public String getAnalysisRunId() {
        return analysisRunId;
    }

    public String getRulesetVersion() {
        return rulesetVersion;
    }

    public String getMetricSchemaVersion() {
        return metricSchemaVersion;
    }

    public LocalDateTime getGeneratedAt() {
        return generatedAt;
    }

    public int getKeyCount() {
        return count(ConcernLevel.KEY);
    }

    public int getSuggestedCount() {
        return count(ConcernLevel.SUGGESTED);
    }

    public int getUnknownCount() {
        int count = 0;
        for (ConcernItem item : items) {
            if (item.getStatus() == ConcernStatus.UNKNOWN) count++;
        }
        return count;
    }

    private int count(ConcernLevel level) {
        int count = 0;
        for (ConcernItem item : items) {
            if (item.getStatus() == ConcernStatus.HIT && item.getLevel() == level) count++;
        }
        return count;
    }
}
