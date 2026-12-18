package com.bankflow.risk.concern;

import com.bankflow.model.DataSourceKey;
import com.bankflow.model.DataSourceStatus;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public class ConcernContext {
    private final String subject;
    private final int coverageStartYear;
    private final int coverageEndYear;
    private final Map<DataSourceKey, DataSourceStatus> dataSourceStatuses;
    private final String analysisRunId;
    private final String rulesetVersion;
    private final String metricSchemaVersion;

    public ConcernContext(String subject, int coverageStartYear, int coverageEndYear,
                          Map<DataSourceKey, DataSourceStatus> dataSourceStatuses,
                          String analysisRunId, String rulesetVersion, String metricSchemaVersion) {
        this.subject = subject;
        this.coverageStartYear = coverageStartYear;
        this.coverageEndYear = coverageEndYear;
        this.dataSourceStatuses = dataSourceStatuses == null
                ? Collections.<DataSourceKey, DataSourceStatus>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(dataSourceStatuses));
        this.analysisRunId = analysisRunId;
        this.rulesetVersion = rulesetVersion;
        this.metricSchemaVersion = metricSchemaVersion;
    }

    public String getSubject() {
        return subject;
    }

    public int getCoverageStartYear() {
        return coverageStartYear;
    }

    public int getCoverageEndYear() {
        return coverageEndYear;
    }

    public Map<DataSourceKey, DataSourceStatus> getDataSourceStatuses() {
        return dataSourceStatuses;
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
}
