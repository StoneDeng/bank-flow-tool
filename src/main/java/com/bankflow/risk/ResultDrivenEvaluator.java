package com.bankflow.risk;

import com.bankflow.model.BurstPeriod;
import com.bankflow.model.DataSourceStatus;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public abstract class ResultDrivenEvaluator extends RiskFactorEvaluator {

    /** 万元单位常量 */
    protected static final double WAN = 10000.0;

    /** 满分严格等于权重：保证每个因子都能拿满自己的权重。 */
    public ResultDrivenEvaluator(String name, int weight) {
        super(name, weight);
    }

    /**
     * 界面文案：把内部等级翻成用户能看懂的说法，不参与评分。
     */
    protected static String severityText(String level) {
        switch (level) {
            case "极高":
                return "属于最严重一档";
            case "高":
                return "属于较高一档";
            case "中":
                return "属于中等一档";
            default:
                return "属于较低一档";
        }
    }

    /**
     * 没有分档等级的因子（现金、家庭资产）按得分占满分的比例换算成程度说法，仅用于文案。
     */
    protected static String severityTextByScore(int score, int maxScore) {
        if (maxScore <= 0) {
            return "程度较轻";
        }
        double ratio = (double) score / maxScore;
        if (ratio >= 0.85) {
            return "属于最严重一档";
        }
        if (ratio >= 0.60) {
            return "属于较高一档";
        }
        if (ratio >= 0.30) {
            return "属于中等一档";
        }
        return "属于较低一档";
    }

    @Override
    public RiskFactorResult evaluate(List<List<String>> data, String targetPerson) {
        return new RiskFactorResult(name, 0, "结果驱动型评估器，不支持原始数据输入");
    }

    public abstract RiskFactorResult evaluate(AnalysisStatistics statistics);

    /**
     * 格式化金额显示（超过1万转换为万元）
     */
    protected String formatAmount(BigDecimal amount) {
        if (amount == null) return "0";
        double value = amount.abs().doubleValue();
        if (value >= WAN) {
            return String.format("%.2f万", value / WAN);
        }
        return amount.toPlainString();
    }

    /**
     * 未命中时的措辞：有数据才说“未发现”，未采集/解析失败必须说“无法判断”。
     */
    protected String noHitDescription(AnalysisStatistics statistics, String sourceKey,
                                      String sourceLabel, String notFoundText) {
        DataSourceStatus status = statistics.getDataSourceStatuses().get(sourceKey);
        if (status == null) {
            return sourceLabel + "未采集，无法判断";
        }
        switch (status.getState()) {
            case PARSE_FAILED:
                return sourceLabel + "解析失败，无法判断";
            case NOT_COLLECTED:
                return sourceLabel + "未采集，无法判断";
            case COLLECTED_EMPTY:
                return sourceLabel + "已采集，无记录";
            case COLLECTED:
            default:
                return notFoundText;
        }
    }

    public static class AnalysisStatistics {
        // ===== 拆分 =====
        private int splittingCount;
        private long splittingTransactionCount;
        private double avgSplittingGroupSize;
        /** 取不到分组明细时按「每组至少 2 笔」估算，评分依据需标注 */
        private boolean splittingEstimated;
        // ===== 时间 =====
        private int unusualTimeCount;
        /** 夜间（22:00–次日 06:00）交易合计金额，用于最小样本门槛 */
        private BigDecimal unusualTimeAmount = BigDecimal.ZERO;
        // ===== 现金 =====
        private int cashAnomalyCount;
        private BigDecimal cashAnomalyTotal;
        private BigDecimal withdrawAnomalyTotal;
        // ===== 现金脱管分母（分方向） =====
        /** 账户原始总进账（含本人互转，存现率分母；与分类 totalIncome 不是同一概念） */
        private BigDecimal totalInflow = BigDecimal.ZERO;
        /** 本人总流出（取现率分母） */
        private BigDecimal totalOutflow = BigDecimal.ZERO;
        // ===== 规模分母 =====
        private long totalTransactionCount;
        private BigDecimal totalAmount;
        private long originalTotalTransactionCount;
        private BigDecimal originalTotalAmount;
        // ===== 资金归集 =====
        private int totalPathCount;
        private int circularPathCount;
        private int backflowPathCount;
        private int pooledPathCount;
        private int longPathCount;
        private int maxPathDepth;
        private double avgPathDepth;
        /** 资金归集：汇聚路径的汇入金额、转出金额 */
        private BigDecimal pooledTotalAmount = BigDecimal.ZERO;
        private BigDecimal pooledOutflowAmount = BigDecimal.ZERO;
        /** 资金归集：合格汇聚路径涉及的不同来源账户数（去重并集） */
        private int pooledSourceCount;
        /** 资金归集：汇入金额最大的合格锚账户（户名 + 账号尾号），仅用于描述 */
        private String pooledAnchorLabel = "";
        // ===== 资产与关联 =====
        private int propertyCount;
        /** 房产坐落摘要，仅供家庭资产描述点名，不参与打分 */
        private List<String> propertyLocations = new ArrayList<>();
        private int vehicleCount;
        private int collisionChainCount;
        // ===== 收入申报倍数 =====
        /** 分类「其他转入」÷ 同期个税申报收入；-1 表示无法计算（无申报） */
        private double incomeMultiple = -1;
        private boolean hasTaxData;
        /** 申报覆盖年份内，分类全部转入扣除工资、理财、保险、证券后的其他转入 */
        private BigDecimal periodOtherInflow = BigDecimal.ZERO;
        private BigDecimal periodTaxIncome = BigDecimal.ZERO;
        /** 申报覆盖年份的逐年明细，用于描述“哪几年在比、每年差多少” */
        private List<IncomeYear> incomeYears = new ArrayList<>();
        // ===== 对手方集中度（0-100） =====
        private double top3ConcentrationRate;
        private double top1CounterpartyRate;
        /** 往来金额最大的三个对手方（含各自进出金额与占比），仅用于描述 */
        private List<CounterpartyBrief> topCounterparties = new ArrayList<>();
        // ===== 现金明细 =====
        /** 金额最大的一笔现金交易，仅用于描述 */
        private String largestCashTime = "";
        private BigDecimal largestCashAmount = BigDecimal.ZERO;
        private String largestCashDirection = "";
        // ===== 资金形态（爆发期比例，0-1） =====
        private int burstPeriodCount;
        /** 爆发期原始结果，仅供概览总述引用，不参与评分 */
        private List<BurstPeriod> burstPeriods = new ArrayList<>();
        private double burstFastOutSameDayRatio;
        private double burstFastOut3DayRatio;
        private double burstMatchedFastOutRatio;
        private double burstRoundAmountRatio;
        private double burstBackflowRatio;
        private double burstTopInflowHhi;
        private double burstRiskScore;
        /** 各数据源采集状态：source_key → 状态；缺失视为未采集 */
        private Map<String, DataSourceStatus> dataSourceStatuses = new LinkedHashMap<>();

        public Map<String, DataSourceStatus> getDataSourceStatuses() { return dataSourceStatuses; }
        public void setDataSourceStatuses(Map<String, DataSourceStatus> dataSourceStatuses) {
            this.dataSourceStatuses = dataSourceStatuses != null ? dataSourceStatuses : new LinkedHashMap<>();
        }

        public int getSplittingCount() { return splittingCount; }
        public void setSplittingCount(int splittingCount) { this.splittingCount = splittingCount; }

        public long getSplittingTransactionCount() { return splittingTransactionCount; }
        public void setSplittingTransactionCount(long splittingTransactionCount) { this.splittingTransactionCount = splittingTransactionCount; }

        public double getAvgSplittingGroupSize() { return avgSplittingGroupSize; }
        public void setAvgSplittingGroupSize(double avgSplittingGroupSize) { this.avgSplittingGroupSize = avgSplittingGroupSize; }

        public boolean isSplittingEstimated() { return splittingEstimated; }
        public void setSplittingEstimated(boolean splittingEstimated) { this.splittingEstimated = splittingEstimated; }

        public int getUnusualTimeCount() { return unusualTimeCount; }
        public void setUnusualTimeCount(int unusualTimeCount) { this.unusualTimeCount = unusualTimeCount; }

        public BigDecimal getUnusualTimeAmount() { return unusualTimeAmount; }
        public void setUnusualTimeAmount(BigDecimal unusualTimeAmount) {
            this.unusualTimeAmount = unusualTimeAmount != null ? unusualTimeAmount : BigDecimal.ZERO;
        }

        public int getCashAnomalyCount() { return cashAnomalyCount; }
        public void setCashAnomalyCount(int cashAnomalyCount) { this.cashAnomalyCount = cashAnomalyCount; }

        public BigDecimal getCashAnomalyTotal() { return cashAnomalyTotal; }
        public void setCashAnomalyTotal(BigDecimal cashAnomalyTotal) { this.cashAnomalyTotal = cashAnomalyTotal; }

        public BigDecimal getWithdrawAnomalyTotal() { return withdrawAnomalyTotal; }
        public void setWithdrawAnomalyTotal(BigDecimal withdrawAnomalyTotal) { this.withdrawAnomalyTotal = withdrawAnomalyTotal; }

        public BigDecimal getTotalInflow() { return totalInflow; }
        public void setTotalInflow(BigDecimal totalInflow) { this.totalInflow = totalInflow != null ? totalInflow : BigDecimal.ZERO; }

        public BigDecimal getTotalOutflow() { return totalOutflow; }
        public void setTotalOutflow(BigDecimal totalOutflow) { this.totalOutflow = totalOutflow != null ? totalOutflow : BigDecimal.ZERO; }

        public long getTotalTransactionCount() { return totalTransactionCount; }
        public void setTotalTransactionCount(long totalTransactionCount) { this.totalTransactionCount = totalTransactionCount; }

        public BigDecimal getTotalAmount() { return totalAmount; }
        public void setTotalAmount(BigDecimal totalAmount) { this.totalAmount = totalAmount; }

        public long getOriginalTotalTransactionCount() { return originalTotalTransactionCount; }
        public void setOriginalTotalTransactionCount(long originalTotalTransactionCount) { this.originalTotalTransactionCount = originalTotalTransactionCount; }

        public BigDecimal getOriginalTotalAmount() { return originalTotalAmount; }
        public void setOriginalTotalAmount(BigDecimal originalTotalAmount) { this.originalTotalAmount = originalTotalAmount; }

        public int getTotalPathCount() { return totalPathCount; }
        public void setTotalPathCount(int totalPathCount) { this.totalPathCount = totalPathCount; }

        public int getCircularPathCount() { return circularPathCount; }
        public void setCircularPathCount(int circularPathCount) { this.circularPathCount = circularPathCount; }

        public int getBackflowPathCount() { return backflowPathCount; }
        public void setBackflowPathCount(int backflowPathCount) { this.backflowPathCount = backflowPathCount; }

        public int getPooledPathCount() { return pooledPathCount; }
        public void setPooledPathCount(int pooledPathCount) { this.pooledPathCount = pooledPathCount; }

        public int getLongPathCount() { return longPathCount; }
        public void setLongPathCount(int longPathCount) { this.longPathCount = longPathCount; }

        public int getMaxPathDepth() { return maxPathDepth; }
        public void setMaxPathDepth(int maxPathDepth) { this.maxPathDepth = maxPathDepth; }

        public double getAvgPathDepth() { return avgPathDepth; }
        public void setAvgPathDepth(double avgPathDepth) { this.avgPathDepth = avgPathDepth; }

        public BigDecimal getPooledTotalAmount() { return pooledTotalAmount; }
        public void setPooledTotalAmount(BigDecimal pooledTotalAmount) {
            this.pooledTotalAmount = pooledTotalAmount != null ? pooledTotalAmount : BigDecimal.ZERO;
        }

        public BigDecimal getPooledOutflowAmount() { return pooledOutflowAmount; }
        public void setPooledOutflowAmount(BigDecimal pooledOutflowAmount) {
            this.pooledOutflowAmount = pooledOutflowAmount != null ? pooledOutflowAmount : BigDecimal.ZERO;
        }

        public int getPooledSourceCount() { return pooledSourceCount; }
        public void setPooledSourceCount(int pooledSourceCount) { this.pooledSourceCount = pooledSourceCount; }

        public int getPropertyCount() { return propertyCount; }
        public void setPropertyCount(int propertyCount) { this.propertyCount = propertyCount; }

        public List<String> getPropertyLocations() { return propertyLocations; }
        public void setPropertyLocations(List<String> propertyLocations) {
            this.propertyLocations = propertyLocations != null ? propertyLocations : new ArrayList<>();
        }

        public int getVehicleCount() { return vehicleCount; }
        public void setVehicleCount(int vehicleCount) { this.vehicleCount = vehicleCount; }

        public int getCollisionChainCount() { return collisionChainCount; }
        public void setCollisionChainCount(int collisionChainCount) { this.collisionChainCount = collisionChainCount; }

        public double getIncomeMultiple() { return incomeMultiple; }
        public void setIncomeMultiple(double incomeMultiple) { this.incomeMultiple = incomeMultiple; }

        public boolean isHasTaxData() { return hasTaxData; }
        public void setHasTaxData(boolean hasTaxData) { this.hasTaxData = hasTaxData; }

        public BigDecimal getPeriodOtherInflow() { return periodOtherInflow; }
        public void setPeriodOtherInflow(BigDecimal periodOtherInflow) { this.periodOtherInflow = periodOtherInflow != null ? periodOtherInflow : BigDecimal.ZERO; }

        public BigDecimal getPeriodTaxIncome() { return periodTaxIncome; }
        public void setPeriodTaxIncome(BigDecimal periodTaxIncome) { this.periodTaxIncome = periodTaxIncome != null ? periodTaxIncome : BigDecimal.ZERO; }

        public List<IncomeYear> getIncomeYears() { return incomeYears; }
        public void setIncomeYears(List<IncomeYear> incomeYears) {
            this.incomeYears = incomeYears != null ? incomeYears : new ArrayList<>();
        }

        /** 对手方简要信息：仅用于描述点名，不参与评分 */
        public static class CounterpartyBrief {
            private final String name;
            private final BigDecimal outflow;
            private final BigDecimal inflow;
            /** 占账户总支出的百分比（0-100），与集中度同一分母 */
            private final double share;
            /** 是否已被识别为理财/保险对手方，双向对流只针对非理财对手方 */
            private final boolean investment;

            public CounterpartyBrief(String name, BigDecimal outflow, BigDecimal inflow,
                                     double share, boolean investment) {
                this.name = name != null ? name : "";
                this.outflow = outflow != null ? outflow : BigDecimal.ZERO;
                this.inflow = inflow != null ? inflow : BigDecimal.ZERO;
                this.share = share;
                this.investment = investment;
            }

            public String getName() { return name; }
            public BigDecimal getOutflow() { return outflow; }
            public BigDecimal getInflow() { return inflow; }
            public double getShare() { return share; }
            public boolean isInvestment() { return investment; }
        }

        /** 申报覆盖年份的逐年对比：其他流入 vs 申报收入 */
        public static class IncomeYear {
            private final int year;
            private final BigDecimal otherInflow;
            private final BigDecimal taxIncome;

            public IncomeYear(int year, BigDecimal otherInflow, BigDecimal taxIncome) {
                this.year = year;
                this.otherInflow = otherInflow != null ? otherInflow : BigDecimal.ZERO;
                this.taxIncome = taxIncome != null ? taxIncome : BigDecimal.ZERO;
            }

            public int getYear() { return year; }
            public BigDecimal getOtherInflow() { return otherInflow; }
            public BigDecimal getTaxIncome() { return taxIncome; }
            public BigDecimal getDiff() { return otherInflow.subtract(taxIncome); }
        }

        public double getTop3ConcentrationRate() { return top3ConcentrationRate; }
        public void setTop3ConcentrationRate(double top3ConcentrationRate) { this.top3ConcentrationRate = top3ConcentrationRate; }

        public double getTop1CounterpartyRate() { return top1CounterpartyRate; }
        public void setTop1CounterpartyRate(double top1CounterpartyRate) { this.top1CounterpartyRate = top1CounterpartyRate; }

        public List<CounterpartyBrief> getTopCounterparties() { return topCounterparties; }
        public void setTopCounterparties(List<CounterpartyBrief> topCounterparties) {
            this.topCounterparties = topCounterparties != null ? topCounterparties : new ArrayList<>();
        }

        public String getLargestCashTime() { return largestCashTime; }
        public void setLargestCashTime(String largestCashTime) {
            this.largestCashTime = largestCashTime != null ? largestCashTime : "";
        }

        public BigDecimal getLargestCashAmount() { return largestCashAmount; }
        public void setLargestCashAmount(BigDecimal largestCashAmount) {
            this.largestCashAmount = largestCashAmount != null ? largestCashAmount : BigDecimal.ZERO;
        }

        public String getLargestCashDirection() { return largestCashDirection; }
        public void setLargestCashDirection(String largestCashDirection) {
            this.largestCashDirection = largestCashDirection != null ? largestCashDirection : "";
        }

        public String getPooledAnchorLabel() { return pooledAnchorLabel; }
        public void setPooledAnchorLabel(String pooledAnchorLabel) {
            this.pooledAnchorLabel = pooledAnchorLabel != null ? pooledAnchorLabel : "";
        }

        public int getBurstPeriodCount() { return burstPeriodCount; }
        public void setBurstPeriodCount(int burstPeriodCount) { this.burstPeriodCount = burstPeriodCount; }

        public List<BurstPeriod> getBurstPeriods() { return burstPeriods; }
        public void setBurstPeriods(List<BurstPeriod> burstPeriods) {
            this.burstPeriods = burstPeriods != null ? burstPeriods : new ArrayList<>();
        }

        public double getBurstFastOutSameDayRatio() { return burstFastOutSameDayRatio; }
        public void setBurstFastOutSameDayRatio(double burstFastOutSameDayRatio) { this.burstFastOutSameDayRatio = burstFastOutSameDayRatio; }

        public double getBurstFastOut3DayRatio() { return burstFastOut3DayRatio; }
        public void setBurstFastOut3DayRatio(double burstFastOut3DayRatio) { this.burstFastOut3DayRatio = burstFastOut3DayRatio; }

        public double getBurstMatchedFastOutRatio() { return burstMatchedFastOutRatio; }
        public void setBurstMatchedFastOutRatio(double burstMatchedFastOutRatio) { this.burstMatchedFastOutRatio = burstMatchedFastOutRatio; }

        public double getBurstRoundAmountRatio() { return burstRoundAmountRatio; }
        public void setBurstRoundAmountRatio(double burstRoundAmountRatio) { this.burstRoundAmountRatio = burstRoundAmountRatio; }

        public double getBurstBackflowRatio() { return burstBackflowRatio; }
        public void setBurstBackflowRatio(double burstBackflowRatio) { this.burstBackflowRatio = burstBackflowRatio; }

        public double getBurstTopInflowHhi() { return burstTopInflowHhi; }
        public void setBurstTopInflowHhi(double burstTopInflowHhi) { this.burstTopInflowHhi = burstTopInflowHhi; }

        public double getBurstRiskScore() { return burstRiskScore; }
        public void setBurstRiskScore(double burstRiskScore) { this.burstRiskScore = burstRiskScore; }
    }
}
