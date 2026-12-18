package com.bankflow.risk.concern;

import com.bankflow.model.BurstPeriod;
import com.bankflow.model.DataSourceKey;
import com.bankflow.model.DataSourceStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ConcernMetrics {
    public String subject;
    public String analysisRunId;
    public String rulesetVersion = "concern-v1";
    public String metricSchemaVersion = "metrics-v6";
    public Map<DataSourceKey, DataSourceStatus> dataSourceStatuses = new LinkedHashMap<>();

    public Integer originalTotalTransactionCount;
    public BigDecimal totalInflow;
    public BigDecimal totalOutflow;

    public MetricStatus incomeStatus = MetricStatus.MISSING;
    public MetricStatus taxDataStatus = MetricStatus.MISSING;
    public boolean hasTaxData;
    public Integer coverageStartYear;
    public Integer coverageEndYear;
    public BigDecimal periodTaxIncome;
    public BigDecimal positiveGapTotal;
    public BigDecimal positiveGapRatio;
    /** 覆盖期收入类净额合计：A1 阈值分母，与申报收入无关 */
    public BigDecimal periodIncomeNet;
    public List<PositiveGapYear> positiveGapYears = new ArrayList<>();
    /** 覆盖期内实际生成的逐年结余条数；0 表示序列缺失，A1 必须判 UNKNOWN */
    public int yearlyBalanceCount;
    public String gapFormulaVersion = "GAP_V4";

    public MetricStatus concentrationStatus = MetricStatus.MISSING;
    public BigDecimal concentrationTop1Rate;
    public BigDecimal concentrationTop3Rate;
    public BigDecimal concentrationCompositeRate;
    public BigDecimal concentrationDenominator;
    public List<ConcentrationParty> concentrationTopParties = new ArrayList<>();

    public MetricStatus assetStatus = MetricStatus.MISSING;
    public MetricStatus vehicleDedupStatus = MetricStatus.MISSING;
    public Integer propertyUnitCount;
    public Integer vehicleUnitCount;
    public BigDecimal registeredAssetValue;

    public MetricStatus splittingStatus = MetricStatus.MISSING;
    public Integer splittingGroupCount;
    public Integer splittingEligibleGroupCount;
    public Integer splittingSelfTransferGroupCount;
    public Integer splittingTransactionCount;
    public BigDecimal splittingDensity;
    public BigDecimal splittingGroupAverage;
    public List<SplittingGroup> splittingGroups = new ArrayList<>();

    public MetricStatus cashStatus = MetricStatus.MISSING;
    public BigDecimal cashDepositTotal;
    public BigDecimal cashWithdrawTotal;
    public BigDecimal cashTotal;
    public Integer cashDepositCount;
    public Integer cashWithdrawCount;
    public BigDecimal depositRate;
    public BigDecimal withdrawRate;
    /** 分类口径总流入：A4 存现率/取现率分母，与六大类/综合概览一致 */
    public BigDecimal classifiedTotalInflow;
    /** 六大类「现金存取」子类转入/转出，用于说明与异常检测现金口径的差额 */
    public BigDecimal cashClassifiedDeposit;
    public BigDecimal cashClassifiedWithdraw;
    public BigDecimal cashDepositDiff;
    public BigDecimal cashWithdrawDiff;
    public CashItem cashMaxItem;

    public MetricStatus nightStatus = MetricStatus.MISSING;
    public Integer nightCount;
    public BigDecimal nightAmount;
    public BigDecimal nightInflowAmount;
    public BigDecimal nightOutflowAmount;
    public BigDecimal nightCountRatio;
    public NightItem nightMaxItem;

    public MetricStatus burstStatus = MetricStatus.MISSING;
    public List<BurstPeriod> burstPeriods = new ArrayList<>();

    public static class PositiveGapYear {
        public int year;
        /** 负结余金额（正数=缺口绝对值） */
        public BigDecimal gap = BigDecimal.ZERO;
        /** 年度结余原值（负数=缺口） */
        public BigDecimal balance = BigDecimal.ZERO;
        public BigDecimal consumeNet = BigDecimal.ZERO;
        public BigDecimal wealthNet = BigDecimal.ZERO;
        public BigDecimal loanNet = BigDecimal.ZERO;
        public BigDecimal incomeNet = BigDecimal.ZERO;
        public BigDecimal otherNet = BigDecimal.ZERO;
        public BigDecimal taxIncome = BigDecimal.ZERO;
    }

    public static class ConcentrationParty {
        public String name = "";
        public BigDecimal expense = BigDecimal.ZERO;
        public BigDecimal income = BigDecimal.ZERO;
        public int count;
        public BigDecimal share = BigDecimal.ZERO;
        public boolean twoWay;
    }

    public static class SplittingGroup {
        public String id = "";
        public String counterparty = "";
        public String direction = "";
        public BigDecimal amount = BigDecimal.ZERO;
        public int transactionCount;
        public List<Integer> sourceRowIndices = new ArrayList<>();
        public boolean selfTransfer;
    }

    public static class CashItem {
        public LocalDateTime time;
        public String direction = "";
        public BigDecimal amount = BigDecimal.ZERO;
        public String counterparty = "";
        public String summary = "";
        public int sourceRowIndex = -1;
    }

    public static class NightItem {
        public LocalDateTime time;
        public String direction = "";
        public BigDecimal amount = BigDecimal.ZERO;
        public String counterparty = "";
        public int sourceRowIndex = -1;
    }
}
