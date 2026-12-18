package com.bankflow.analysis;

import com.bankflow.model.BurstPeriod;
import com.bankflow.model.DataSourceKey;
import com.bankflow.model.DataSourceStatus;
import com.bankflow.model.TransactionRecord;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 关注点装配入参：把装配所需的分析结果显式传进来，规则侧不再回读 Store。
 * 由统计计算在写库的同一处一并产出，保证写入 Store 与装配关注点用的是同一份数值。
 */
public final class ConcernInput {

    public final String subject;
    public final String analysisRunId;
    public final Map<DataSourceKey, DataSourceStatus> dataSourceStatuses;
    public final int originalTotalTransactionCount;
    public final BigDecimal totalInflow;
    public final BigDecimal totalOutflow;
    public final IncomeGapAnalyzer.Result incomeGapResult;
    public final TransactionCategoryAnalyzer.Summary categorySummary;
    public final AccountProfileService.SubjectConcentration subjectConcentration;
    /** 本主体房产套数/登记价值（仅在房产数据可判定时被采用） */
    public final int propertyUnitCount;
    public final BigDecimal registeredAssetValue;
    /** 本主体车辆数与去重完整性（仅在车辆数据可判定时被采用） */
    public final int vehicleUnitCount;
    public final boolean vehicleDedupComplete;
    /** 异常检测是否成功；失败时异常类关注点按 UNKNOWN 处理 */
    public final boolean anomalyAnalysisComplete;
    public final List<AnomalyDetector.AnomalyTransaction> anomalyTransactions;
    public final List<BurstPeriod> burstPeriods;
    /** 本主体流水（用于判断现金/夜间交易方向与本人互转） */
    public final List<TransactionRecord> personRecords;

    private ConcernInput(Builder b) {
        this.subject = b.subject;
        this.analysisRunId = b.analysisRunId;
        this.dataSourceStatuses = b.dataSourceStatuses == null ? Collections.<DataSourceKey, DataSourceStatus>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(b.dataSourceStatuses));
        this.originalTotalTransactionCount = b.originalTotalTransactionCount;
        this.totalInflow = b.totalInflow;
        this.totalOutflow = b.totalOutflow;
        this.incomeGapResult = b.incomeGapResult;
        this.categorySummary = b.categorySummary;
        this.subjectConcentration = b.subjectConcentration;
        this.propertyUnitCount = b.propertyUnitCount;
        this.registeredAssetValue = b.registeredAssetValue;
        this.vehicleUnitCount = b.vehicleUnitCount;
        this.vehicleDedupComplete = b.vehicleDedupComplete;
        this.anomalyAnalysisComplete = b.anomalyAnalysisComplete;
        this.anomalyTransactions = b.anomalyTransactions == null ? Collections.<AnomalyDetector.AnomalyTransaction>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(b.anomalyTransactions));
        this.burstPeriods = b.burstPeriods == null ? null
                : Collections.unmodifiableList(new ArrayList<>(b.burstPeriods));
        this.personRecords = b.personRecords == null ? Collections.<TransactionRecord>emptyList()
                : Collections.unmodifiableList(b.personRecords);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String subject;
        private String analysisRunId;
        private Map<DataSourceKey, DataSourceStatus> dataSourceStatuses;
        private int originalTotalTransactionCount;
        private BigDecimal totalInflow;
        private BigDecimal totalOutflow;
        private IncomeGapAnalyzer.Result incomeGapResult;
        private TransactionCategoryAnalyzer.Summary categorySummary;
        private AccountProfileService.SubjectConcentration subjectConcentration;
        private int propertyUnitCount;
        private BigDecimal registeredAssetValue = BigDecimal.ZERO;
        private int vehicleUnitCount;
        private boolean vehicleDedupComplete;
        private boolean anomalyAnalysisComplete;
        private List<AnomalyDetector.AnomalyTransaction> anomalyTransactions;
        private List<BurstPeriod> burstPeriods;
        private List<TransactionRecord> personRecords;

        public Builder subject(String v) { this.subject = v; return this; }
        public Builder analysisRunId(String v) { this.analysisRunId = v; return this; }
        public Builder dataSourceStatuses(Map<DataSourceKey, DataSourceStatus> v) { this.dataSourceStatuses = v; return this; }
        public Builder originalTotalTransactionCount(int v) { this.originalTotalTransactionCount = v; return this; }
        public Builder totals(BigDecimal inflow, BigDecimal outflow) {
            this.totalInflow = inflow;
            this.totalOutflow = outflow;
            return this;
        }
        public Builder incomeGap(IncomeGapAnalyzer.Result v) { this.incomeGapResult = v; return this; }
        public Builder categorySummary(TransactionCategoryAnalyzer.Summary v) { this.categorySummary = v; return this; }
        public Builder subjectConcentration(AccountProfileService.SubjectConcentration v) { this.subjectConcentration = v; return this; }
        public Builder propertyAssets(int unitCount, BigDecimal registeredValue) {
            this.propertyUnitCount = unitCount;
            this.registeredAssetValue = registeredValue;
            return this;
        }
        public Builder vehicleAssets(int unitCount, boolean dedupComplete) {
            this.vehicleUnitCount = unitCount;
            this.vehicleDedupComplete = dedupComplete;
            return this;
        }
        public Builder anomaly(boolean complete, List<AnomalyDetector.AnomalyTransaction> txns) {
            this.anomalyAnalysisComplete = complete;
            this.anomalyTransactions = txns;
            return this;
        }
        public Builder burstPeriods(List<BurstPeriod> v) { this.burstPeriods = v; return this; }
        public Builder personRecords(List<TransactionRecord> v) { this.personRecords = v; return this; }

        public ConcernInput build() {
            return new ConcernInput(this);
        }
    }
}
