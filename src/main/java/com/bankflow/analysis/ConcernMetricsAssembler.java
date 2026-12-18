package com.bankflow.analysis;

import com.bankflow.model.AnalysisResultStore;
import com.bankflow.model.BurstPeriod;
import com.bankflow.model.DataSourceKey;
import com.bankflow.model.DataSourceStatus;
import com.bankflow.model.TransactionRecord;
import com.bankflow.risk.concern.ConcernMetrics;
import com.bankflow.risk.concern.MetricStatus;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.DataFilterUtil;
import com.bankflow.util.TransactionClassifier;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 将既有分析结果一次性装配为关注点指标，规则层不再访问流水。 */
public final class ConcernMetricsAssembler {
    private static final BankFlowLogger log = BankFlowLogger.getLogger(ConcernMetricsAssembler.class);
    private static final int RATIO_SCALE = 8;

    private ConcernMetricsAssembler() {
    }

    public static ConcernMetrics assemble(AnalysisResultStore store, List<TransactionRecord> personAll) {
        ConcernMetrics metrics = new ConcernMetrics();
        metrics.subject = store.getTargetPerson();
        metrics.analysisRunId = store.getAnalysisRunId() != null
                ? store.getAnalysisRunId() : UUID.randomUUID().toString();
        metrics.dataSourceStatuses = new LinkedHashMap<>(store.getDataSourceStatusMap());
        metrics.originalTotalTransactionCount = store.getOriginalTotalTransactionCount();
        metrics.totalInflow = store.getTotalIncome();
        metrics.totalOutflow = store.getTotalExpense();

        fillIncome(metrics, store.getIncomeGapResult(), store.getCategorySummary());
        fillConcentration(metrics, store.getSubjectConcentration(), store.getCategorySummary());
        fillAssets(metrics, store);
        fillAnomalies(metrics, store, personAll);
        fillBursts(metrics, store);
        return metrics;
    }

    private static void fillIncome(ConcernMetrics metrics, IncomeGapAnalyzer.Result gap,
                                   TransactionCategoryAnalyzer.Summary category) {
        DataSourceStatus taxSource = metrics.dataSourceStatuses.get(DataSourceKey.TAX);
        metrics.taxDataStatus = sourceStatus(taxSource);
        metrics.hasTaxData = taxSource != null && taxSource.isJudgable();
        metrics.yearlyBalanceCount = 0;
        // 缺口结果缺失时不能把申报收入兜底成 0，否则 B3 会把“无数据”误判为“申报收入为 0”
        metrics.periodTaxIncome = gap != null ? gap.periodTaxIncome : null;
        if (category == null) {
            metrics.incomeStatus = MetricStatus.MISSING;
            return;
        }
        // A1 的缺口计算与申报收入解耦：只要分类结果有年度流水，就生成逐年结余
        Map<Integer, BigDecimal> taxByYear = gap == null
                ? Collections.emptyMap() : YearlyBalanceSeries.taxByYear(gap.years);
        List<YearlyBalanceSeries.Row> balanceRows = YearlyBalanceSeries.from(category, taxByYear);
        if (balanceRows.isEmpty()) {
            metrics.incomeStatus = MetricStatus.COLLECTED_EMPTY;
            return;
        }
        metrics.incomeStatus = MetricStatus.AVAILABLE;
        metrics.coverageStartYear = gap != null && gap.coverageStartYear != null
                ? gap.coverageStartYear : firstYear(balanceRows);
        metrics.coverageEndYear = gap != null && gap.coverageEndYear != null
                ? gap.coverageEndYear : lastYear(balanceRows);
        metrics.gapFormulaVersion = gap != null ? gap.gapFormulaVersion : "GAP_V4";
        // A1 直接读页签同一份 YearlyBalanceSeries：逐年结余由分类结果现算，不信任缓存里的旧缺口列表
        // 统计范围限定在申报覆盖期（无申报时即全部年度），与“覆盖期收入类净额合计”口径一致
        int coverageStart = metrics.coverageStartYear != null ? metrics.coverageStartYear : 0;
        int coverageEnd = metrics.coverageEndYear != null ? metrics.coverageEndYear : 0;

        BigDecimal gapTotal = BigDecimal.ZERO;
        BigDecimal incomeNetTotal = BigDecimal.ZERO;
        for (YearlyBalanceSeries.Row source : balanceRows) {
            int year = yearOf(source.label);
            if (year <= 0) continue;
            if (coverageStart > 0 && year < coverageStart) continue;
            if (coverageEnd > 0 && year > coverageEnd) continue;
            metrics.yearlyBalanceCount++;
            incomeNetTotal = incomeNetTotal.add(source.incomeNet);
            if (source.balance.signum() >= 0) continue;
            ConcernMetrics.PositiveGapYear row = new ConcernMetrics.PositiveGapYear();
            row.year = year;
            row.gap = source.gap();
            row.balance = source.balance;
            row.consumeNet = source.consumeNet;
            row.wealthNet = source.wealthNet;
            row.loanNet = source.loanNet;
            row.incomeNet = source.incomeNet;
            row.otherNet = source.transferNet.add(source.pendingNet);
            row.taxIncome = source.taxIncome;
            metrics.positiveGapYears.add(row);
            gapTotal = gapTotal.add(row.gap);
        }
        metrics.positiveGapTotal = gapTotal;
        metrics.periodIncomeNet = incomeNetTotal;
        // A1 阈值分母改用覆盖期收入类净额，申报收入不参与判定
        metrics.positiveGapRatio = incomeNetTotal.signum() > 0
                ? gapTotal.divide(incomeNetTotal, RATIO_SCALE, RoundingMode.HALF_UP)
                : null;
    }


    private static BigDecimal nz(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }


    private static int firstYear(List<YearlyBalanceSeries.Row> rows) {
        return yearOf(rows.get(0).label);
    }

    private static int lastYear(List<YearlyBalanceSeries.Row> rows) {
        return yearOf(rows.get(rows.size() - 1).label);
    }

    private static int yearOf(String label) {
        try {
            return Integer.parseInt(label);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void fillConcentration(ConcernMetrics metrics,
                                          AccountProfileService.SubjectConcentration concentration,
                                          TransactionCategoryAnalyzer.Summary category) {
        if (concentration == null || category == null) {
            metrics.concentrationStatus = MetricStatus.MISSING;
            return;
        }
        metrics.concentrationDenominator = concentration.denominator;
        if (metrics.concentrationDenominator.signum() <= 0) {
            metrics.concentrationStatus = MetricStatus.COLLECTED_EMPTY;
            metrics.concentrationTop1Rate = BigDecimal.ZERO;
            metrics.concentrationTop3Rate = BigDecimal.ZERO;
            metrics.concentrationCompositeRate = BigDecimal.ZERO;
            return;
        }
        metrics.concentrationStatus = MetricStatus.AVAILABLE;
        metrics.concentrationTop1Rate = BigDecimal.valueOf(concentration.top1Rate);
        metrics.concentrationTop3Rate = BigDecimal.valueOf(concentration.top3Rate);
        metrics.concentrationCompositeRate = BigDecimal.valueOf(concentration.compositeRate);
        for (AccountProfileService.SubjectConcentration.Party source : concentration.topParties) {
            ConcernMetrics.ConcentrationParty party = new ConcernMetrics.ConcentrationParty();
            party.name = source.name;
            party.expense = source.expense;
            party.income = source.income;
            party.count = source.count;
            party.share = source.share;
            party.twoWay = source.twoWay;
            metrics.concentrationTopParties.add(party);
        }
    }

    private static void fillAssets(ConcernMetrics metrics, AnalysisResultStore store) {
        DataSourceStatus propertySource = metrics.dataSourceStatuses.get(DataSourceKey.PROPERTY);
        DataSourceStatus vehicleSource = metrics.dataSourceStatuses.get(DataSourceKey.VEHICLE);
        boolean propertyReady = propertySource != null && propertySource.isJudgable();
        boolean vehicleReady = vehicleSource != null && vehicleSource.isJudgable();
        metrics.assetStatus = propertyReady ? MetricStatus.AVAILABLE : MetricStatus.MISSING;
        if (propertyReady) {
            metrics.propertyUnitCount = store.getPropertyUnitCount(metrics.subject);
            metrics.registeredAssetValue = store.getRegisteredAssetValue(metrics.subject);
        }
        if (vehicleReady) {
            metrics.vehicleUnitCount = store.getVehicleUnitCount(metrics.subject);
            metrics.vehicleDedupStatus = store.isVehicleDedupComplete(metrics.subject)
                    ? MetricStatus.AVAILABLE : MetricStatus.INVALID;
        }
    }

    private static void fillAnomalies(ConcernMetrics metrics, AnalysisResultStore store,
                                      List<TransactionRecord> personAll) {
        if (!store.isAnomalyAnalysisComplete()) {
            metrics.splittingStatus = MetricStatus.MISSING;
            metrics.cashStatus = MetricStatus.MISSING;
            metrics.nightStatus = MetricStatus.MISSING;
            return;
        }
        List<AnomalyDetector.AnomalyTransaction> anomalies = store.getAnomalyTransactions();
        Map<Integer, TransactionRecord> recordsByRow = new HashMap<>();
        Set<String> selfAccounts = new HashSet<>();
        String subject = DataFilterUtil.normalizePersonName(metrics.subject);
        for (TransactionRecord record : personAll) {
            if (record == null) continue;
            if (record.getSourceRowIndex() >= 0) recordsByRow.put(record.getSourceRowIndex(), record);
            if (record.accountClean != null && !record.accountClean.isEmpty()) selfAccounts.add(record.accountClean);
        }

        metrics.cashDepositTotal = BigDecimal.ZERO;
        metrics.cashWithdrawTotal = BigDecimal.ZERO;
        metrics.cashDepositCount = 0;
        metrics.cashWithdrawCount = 0;
        metrics.nightCount = 0;
        metrics.nightAmount = BigDecimal.ZERO;
        metrics.nightInflowAmount = BigDecimal.ZERO;
        metrics.nightOutflowAmount = BigDecimal.ZERO;
        metrics.splittingGroupCount = 0;
        metrics.splittingEligibleGroupCount = 0;
        metrics.splittingSelfTransferGroupCount = 0;
        Set<Integer> splittingRows = new HashSet<>();
        boolean splittingInvalid = false;
        int cashCount = 0;
        int nightItemCount = 0;

        for (AnomalyDetector.AnomalyTransaction anomaly : anomalies) {
            if (anomaly == null || anomaly.getAnomalyType() == null) continue;
            BigDecimal amount = anomaly.getAmount() == null ? BigDecimal.ZERO : anomaly.getAmount().abs();
            if ("现金交易".equals(anomaly.getAnomalyType())) {
                cashCount++;
                boolean inflow = isInflow(anomaly, recordsByRow);
                if (inflow) {
                    metrics.cashDepositTotal = metrics.cashDepositTotal.add(amount);
                    metrics.cashDepositCount++;
                } else {
                    metrics.cashWithdrawTotal = metrics.cashWithdrawTotal.add(amount);
                    metrics.cashWithdrawCount++;
                }
                if (metrics.cashMaxItem == null || amount.compareTo(metrics.cashMaxItem.amount) > 0) {
                    metrics.cashMaxItem = cashItem(anomaly, amount, inflow);
                }
            } else if ("非常规时间交易".equals(anomaly.getAnomalyType())) {
                nightItemCount++;
                boolean inflow = isInflow(anomaly, recordsByRow);
                metrics.nightCount++;
                metrics.nightAmount = metrics.nightAmount.add(amount);
                if (inflow) metrics.nightInflowAmount = metrics.nightInflowAmount.add(amount);
                else metrics.nightOutflowAmount = metrics.nightOutflowAmount.add(amount);
                if (metrics.nightMaxItem == null || amount.compareTo(metrics.nightMaxItem.amount) > 0) {
                    metrics.nightMaxItem = nightItem(anomaly, amount, inflow);
                }
            } else if ("拆分交易".equals(anomaly.getAnomalyType())) {
                metrics.splittingGroupCount++;
                List<Integer> rows = uniqueRows(anomaly.getRelatedSourceRowIndices());
                if (rows.isEmpty() || rows.contains(-1)) {
                    splittingInvalid = true;
                    continue;
                }
                boolean selfTransfer = isSelfTransfer(rows, recordsByRow, subject, selfAccounts);
                ConcernMetrics.SplittingGroup group = new ConcernMetrics.SplittingGroup();
                group.id = "SPLIT-" + String.format("%04d", metrics.splittingGroupCount);
                group.counterparty = anomaly.getCounterparty();
                group.direction = anomaly.getDebitCredit();
                group.amount = amount;
                group.transactionCount = rows.size();
                group.sourceRowIndices = rows;
                group.selfTransfer = selfTransfer;
                if (selfTransfer) {
                    metrics.splittingSelfTransferGroupCount++;
                } else {
                    metrics.splittingEligibleGroupCount++;
                    splittingRows.addAll(rows);
                    metrics.splittingGroups.add(group);
                }
            }
        }

        metrics.cashTotal = metrics.cashDepositTotal.add(metrics.cashWithdrawTotal);
        // 存现率/取现率统一用分类口径总流入（与综合概览、六大类一致），不再用含本人互转的原始总流入
        TransactionCategoryAnalyzer.Summary category = store.getCategorySummary();
        BigDecimal classifiedInflow = category != null && category.totalIncome != null
                ? category.totalIncome : metrics.totalInflow;
        metrics.classifiedTotalInflow = classifiedInflow;
        metrics.depositRate = ratio(metrics.cashDepositTotal, classifiedInflow);
        metrics.withdrawRate = ratio(metrics.cashWithdrawTotal, classifiedInflow);
        BigDecimal classifiedDeposit = BigDecimal.ZERO;
        BigDecimal classifiedWithdraw = BigDecimal.ZERO;
        if (category != null) {
            // 与 A4 现金统计同一覆盖期：六大类「现金存取」子类转入/转出
            int coverageStart = metrics.coverageStartYear != null ? metrics.coverageStartYear : 0;
            int coverageEnd = metrics.coverageEndYear != null ? metrics.coverageEndYear : 0;
            for (TransactionCategoryAnalyzer.PeriodStat stat : category.yearStats) {
                if (stat == null) continue;
                if (coverageStart > 0 && stat.year < coverageStart) continue;
                if (coverageEnd > 0 && stat.year > coverageEnd) continue;
                TransactionCategoryAnalyzer.CellStat cashCell =
                        stat.subCells.get(TransactionCategoryAnalyzer.SUB_CASH);
                if (cashCell != null) {
                    classifiedDeposit = classifiedDeposit.add(nz(cashCell.income));
                    classifiedWithdraw = classifiedWithdraw.add(nz(cashCell.expense));
                }
            }
        }
        metrics.cashClassifiedDeposit = classifiedDeposit;
        metrics.cashClassifiedWithdraw = classifiedWithdraw;
        metrics.cashDepositDiff = metrics.cashDepositTotal.subtract(classifiedDeposit);
        metrics.cashWithdrawDiff = metrics.cashWithdrawTotal.subtract(classifiedWithdraw);
        metrics.cashStatus = cashCount == 0 ? MetricStatus.COLLECTED_EMPTY : MetricStatus.AVAILABLE;
        metrics.nightCountRatio = ratio(BigDecimal.valueOf(metrics.nightCount),
                BigDecimal.valueOf(metrics.originalTotalTransactionCount));
        metrics.nightStatus = nightItemCount == 0 ? MetricStatus.COLLECTED_EMPTY : MetricStatus.AVAILABLE;

        metrics.splittingStatus = splittingInvalid ? MetricStatus.MISSING
                : (metrics.splittingGroupCount == 0 ? MetricStatus.COLLECTED_EMPTY : MetricStatus.AVAILABLE);
        if (!splittingInvalid) {
            metrics.splittingTransactionCount = splittingRows.size();
            metrics.splittingDensity = ratio(BigDecimal.valueOf(splittingRows.size()),
                    BigDecimal.valueOf(metrics.originalTotalTransactionCount));
            metrics.splittingGroupAverage = metrics.splittingEligibleGroupCount == 0 ? BigDecimal.ZERO
                    : BigDecimal.valueOf(splittingRows.size())
                            .divide(BigDecimal.valueOf(metrics.splittingEligibleGroupCount), 2, RoundingMode.HALF_UP);
        }
    }

    private static void fillBursts(ConcernMetrics metrics, AnalysisResultStore store) {
        // 爆发期已在分析阶段一次性算好并落库，这里只读，不再重跑 FundBurstAnalyzer
        List<BurstPeriod> stored = store.getBurstPeriods();
        if (stored == null) {
            metrics.burstPeriods = Collections.emptyList();
            metrics.burstStatus = MetricStatus.MISSING;
            return;
        }
        metrics.burstPeriods = new ArrayList<>(stored);
        metrics.burstStatus = stored.isEmpty()
                ? MetricStatus.COLLECTED_EMPTY : MetricStatus.AVAILABLE;
    }

    private static MetricStatus sourceStatus(DataSourceStatus status) {
        if (status == null || !status.isJudgable()) return MetricStatus.MISSING;
        return status.getState() == DataSourceStatus.State.COLLECTED_EMPTY
                ? MetricStatus.COLLECTED_EMPTY : MetricStatus.AVAILABLE;
    }

    private static BigDecimal ratio(BigDecimal numerator, BigDecimal denominator) {
        if (numerator == null || denominator == null || denominator.signum() <= 0) return null;
        return numerator.divide(denominator, RATIO_SCALE, RoundingMode.HALF_UP);
    }

    private static boolean isInflow(AnomalyDetector.AnomalyTransaction anomaly,
                                    Map<Integer, TransactionRecord> recordsByRow) {
        String direction = anomaly.getDebitCredit();
        if (direction != null && direction.contains("进")) return true;
        if (direction != null && direction.contains("出")) return false;
        TransactionRecord record = recordsByRow.get(anomaly.getSourceRowIndex());
        return record != null && TransactionClassifier.isInflow(record);
    }

    private static ConcernMetrics.CashItem cashItem(AnomalyDetector.AnomalyTransaction anomaly,
                                                    BigDecimal amount, boolean inflow) {
        ConcernMetrics.CashItem item = new ConcernMetrics.CashItem();
        item.time = anomaly.getTime();
        item.direction = inflow ? "进" : "出";
        item.amount = amount;
        item.counterparty = anomaly.getCounterparty();
        item.summary = anomaly.getDescription();
        item.sourceRowIndex = anomaly.getSourceRowIndex();
        return item;
    }

    private static ConcernMetrics.NightItem nightItem(AnomalyDetector.AnomalyTransaction anomaly,
                                                      BigDecimal amount, boolean inflow) {
        ConcernMetrics.NightItem item = new ConcernMetrics.NightItem();
        item.time = anomaly.getTime();
        item.direction = inflow ? "进" : "出";
        item.amount = amount;
        item.counterparty = anomaly.getCounterparty();
        item.sourceRowIndex = anomaly.getSourceRowIndex();
        return item;
    }

    private static List<Integer> uniqueRows(List<Integer> sourceRows) {
        if (sourceRows == null) return Collections.emptyList();
        Set<Integer> unique = new HashSet<>();
        for (Integer row : sourceRows) unique.add(row == null ? -1 : row);
        List<Integer> result = new ArrayList<>(unique);
        Collections.sort(result);
        return result;
    }

    private static boolean isSelfTransfer(List<Integer> rows, Map<Integer, TransactionRecord> recordsByRow,
                                          String subject, Set<String> selfAccounts) {
        if (rows.isEmpty()) return false;
        for (Integer row : rows) {
            TransactionRecord record = recordsByRow.get(row);
            if (record == null) return false;
            String counterparty = DataFilterUtil.normalizePersonName(record.counterpartyClean);
            String account = record.counterpartyAccountClean;
            if (!subject.equals(counterparty) && (account == null || !selfAccounts.contains(account))) return false;
        }
        return true;
    }
}
