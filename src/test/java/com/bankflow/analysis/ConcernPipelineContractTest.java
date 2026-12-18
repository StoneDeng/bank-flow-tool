package com.bankflow.analysis;

import com.bankflow.model.BurstPeriod;
import com.bankflow.model.DataSourceKey;
import com.bankflow.model.DataSourceStatus;
import com.bankflow.model.TransactionRecord;
import com.bankflow.risk.concern.ConcernContext;
import com.bankflow.risk.concern.ConcernDataStatus;
import com.bankflow.risk.concern.ConcernItem;
import com.bankflow.risk.concern.ConcernLevel;
import com.bankflow.risk.concern.ConcernMetrics;
import com.bankflow.risk.concern.ConcernResult;
import com.bankflow.risk.concern.ConcernRuleEngine;
import com.bankflow.risk.concern.ConcernStatus;
import com.bankflow.risk.concern.DefaultConcernRules;
import com.bankflow.risk.concern.EvidenceType;
import com.bankflow.risk.concern.MetricValue;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 契约测试：真实 assembler 产出的 ConcernMetrics 直接喂规则引擎。
 * <p>
 * 覆盖装配 → 规则的整条口径链路，断言 7 条规则的 id/顺序、status、dataStatus 与关键证据键，
 * 不校验文案全文（文案调整不应导致本测试变红）。
 */
class ConcernPipelineContractTest {

    private static final String SUBJECT = "张三";

    @Test
    void assembledMetricsDriveAllSevenRulesWithCompleteEvidence() {
        ConcernInput input = fullInput();
        ConcernMetrics metrics = ConcernMetricsAssembler.assemble(input);

        // 装配结果本身是规则可判定的（防止装配层悄悄降级成 MISSING）
        assertEquals(100, metrics.originalTotalTransactionCount);
        assertEquals(new BigDecimal("2000000"), metrics.positiveGapTotal);

        ConcernResult result = evaluate(metrics, input);

        assertEquals(7, result.getItems().size());
        assertEquals(Arrays.asList("A1", "A2", "A3", "A4", "B1", "B2", "B3"), ruleIds(result));
        for (ConcernItem item : result.getItems()) {
            assertEquals(ConcernStatus.HIT, item.getStatus(), item.getId() + " 应为已触发");
            assertEquals(ConcernDataStatus.COMPLETE, item.getDataStatus(), item.getId() + " 应为已判断");
        }
        assertEquals(ConcernLevel.KEY, result.getOverallLevel());

        // 关键证据键：每条规则必须能穿透到对应数据源/字段
        assertEvidence(result, "A1", EvidenceType.INCOME_GAP, "incomeGap");
        assertEvidence(result, "A2", EvidenceType.SUMMARY_FLOW, "categorySummary");
        assertEvidence(result, "A3", EvidenceType.ANOMALY, "anomalyTransactions");
        assertEvidence(result, "A4", EvidenceType.ANOMALY, "anomalyTransactions");
        assertEvidence(result, "B1", EvidenceType.ANOMALY, "anomalyTransactions");
        assertEvidence(result, "B2", EvidenceType.SUMMARY_FLOW, "burstPeriods");
        assertEvidence(result, "B3", EvidenceType.ASSET_PROFILE, "assetRecords");
        assertEvidence(result, "B3", EvidenceType.TAX, "taxIncomeRecords");

        // 关键实际值字段：规则消费的指标必须来自装配输出，而不是规则内部兜底 0
        assertMetricFields(result, "A1", "positiveGapTotal", "periodIncomeNet", "positiveGapRatio");
        assertMetricFields(result, "A2", "concentrationTop1Rate", "concentrationCompositeRate");
        assertMetricFields(result, "A3", "splittingDensity", "splittingTransactionCount");
        assertMetricFields(result, "A4", "cashDepositTotal", "cashDepositCount");
        assertMetricFields(result, "B1", "nightCountRatio", "nightCount");
        assertMetricFields(result, "B2", "burstPeriods.inflowTotal");
        assertMetricFields(result, "B3", "propertyUnitCount", "vehicleUnitCount", "periodTaxIncome");
    }

    @Test
    void missingSourcesYieldUnknownRulesInsteadOfFalseNegatives() {
        ConcernInput input = ConcernInput.builder().subject(SUBJECT).build();
        ConcernMetrics metrics = ConcernMetricsAssembler.assemble(input);

        ConcernResult result = evaluate(metrics, input);

        assertEquals(7, result.getItems().size());
        for (ConcernItem item : result.getItems()) {
            assertEquals(ConcernStatus.UNKNOWN, item.getStatus(), item.getId() + " 无数据时应为无法判断");
            assertEquals(ConcernDataStatus.MISSING, item.getDataStatus(), item.getId() + " 无数据时应为无法判断");
        }
        assertEquals(0, result.getKeyCount());
        assertEquals(0, result.getSuggestedCount());
        assertEquals(7, result.getUnknownCount());
    }

    private static ConcernResult evaluate(ConcernMetrics metrics, ConcernInput input) {
        ConcernContext context = new ConcernContext(SUBJECT, 2023, 2023, input.dataSourceStatuses,
                "run-contract-1", "RULESET-CONTRACT", "METRIC-CONTRACT");
        return new ConcernRuleEngine(DefaultConcernRules.defaults()).evaluate(metrics, context);
    }

    private static List<String> ruleIds(ConcernResult result) {
        List<String> ids = new ArrayList<>();
        for (ConcernItem item : result.getItems()) {
            ids.add(item.getId());
        }
        return ids;
    }

    private static void assertEvidence(ConcernResult result, String ruleId, EvidenceType type, String sourceKey) {
        ConcernItem item = item(result, ruleId);
        boolean matched = false;
        for (com.bankflow.risk.concern.EvidenceRef evidence : item.getEvidence()) {
            if (evidence.getType() == type && sourceKey.equals(evidence.getSourceKey())) {
                matched = true;
                break;
            }
        }
        assertTrue(matched, ruleId + " 缺少证据键 " + type + "/" + sourceKey);
    }

    private static void assertMetricFields(ConcernResult result, String ruleId, String... sourceFields) {
        ConcernItem item = item(result, ruleId);
        List<String> present = new ArrayList<>();
        for (MetricValue value : item.getActualValues()) {
            present.add(value.getSourceField());
        }
        for (String field : sourceFields) {
            assertTrue(present.contains(field), ruleId + " 缺少实际值字段 " + field + "，实际为 " + present);
        }
    }

    private static ConcernItem item(ConcernResult result, String ruleId) {
        for (ConcernItem item : result.getItems()) {
            if (ruleId.equals(item.getId())) return item;
        }
        throw new AssertionError("规则缺失: " + ruleId);
    }

    private static ConcernInput fullInput() {
        Map<DataSourceKey, DataSourceStatus> statuses = new LinkedHashMap<>();
        statuses.put(DataSourceKey.TAX, DataSourceStatus.collected(DataSourceKey.TAX, 1, 5));
        statuses.put(DataSourceKey.PROPERTY, DataSourceStatus.collected(DataSourceKey.PROPERTY, 1, 3));
        statuses.put(DataSourceKey.VEHICLE, DataSourceStatus.collected(DataSourceKey.VEHICLE, 1, 1));

        IncomeGapAnalyzer.Result gap = new IncomeGapAnalyzer.Result();
        gap.person = SUBJECT;
        gap.periodTaxIncome = new BigDecimal("100000");
        gap.coverageStartYear = 2023;
        gap.coverageEndYear = 2023;
        gap.hasTaxData = true;

        BurstPeriod burst = new BurstPeriod(LocalDate.of(2023, 1, 1), LocalDate.of(2023, 1, 3));
        burst.addInflow(new BigDecimal("1200000"));
        burst.addOutflow(new BigDecimal("800000"));
        burst.setFastOutSameDayRatio(0.7);

        return ConcernInput.builder()
                .subject(SUBJECT)
                .analysisRunId("run-contract-1")
                .dataSourceStatuses(statuses)
                .originalTotalTransactionCount(100)
                .totals(new BigDecimal("1000000"), new BigDecimal("800000"))
                .incomeGap(gap)
                .categorySummary(summaryWithYear(2023, new BigDecimal("1000000"), new BigDecimal("3000000")))
                .subjectConcentration(concentration())
                .propertyAssets(3, new BigDecimal("1000000"))
                .vehicleAssets(1, true)
                .anomaly(true, Arrays.asList(
                        anomaly("现金交易", "1500000", "进", 9),
                        anomaly("非常规时间交易", "200000", "出", 5),
                        anomaly("非常规时间交易", "200000", "出", 6),
                        anomaly("非常规时间交易", "100000", "出", 7),
                        anomaly("非常规时间交易", "100000", "出", 8),
                        splitting(3, Arrays.asList(1, 2, 3))))
                .personRecords(Arrays.asList(record(1), record(2), record(3)))
                .burstPeriods(Collections.singletonList(burst))
                .build();
    }

    private static AccountProfileService.SubjectConcentration concentration() {
        List<AccountProfileService.SubjectConcentration.Party> parties = new ArrayList<>();
        AccountProfileService.SubjectConcentration.Party party =
                new AccountProfileService.SubjectConcentration.Party();
        party.name = "李四";
        party.expense = new BigDecimal("500000");
        party.income = new BigDecimal("100000");
        party.count = 3;
        party.share = new BigDecimal("0.5");
        parties.add(party);
        return new AccountProfileService.SubjectConcentration(0.6, 0.5, 0.54,
                new BigDecimal("1000000"), parties);
    }

    private static TransactionCategoryAnalyzer.Summary summaryWithYear(int year,
                                                                       BigDecimal income, BigDecimal consume) {
        TransactionCategoryAnalyzer.Summary summary = new TransactionCategoryAnalyzer.Summary();
        summary.person = SUBJECT;
        summary.totalIncome = income;
        summary.totalExpense = consume;
        TransactionCategoryAnalyzer.PeriodStat stat = new TransactionCategoryAnalyzer.PeriodStat(year, 0);
        TransactionCategoryAnalyzer.CellStat incomeCell = new TransactionCategoryAnalyzer.CellStat();
        incomeCell.income = income;
        incomeCell.incomeCount = 10;
        TransactionCategoryAnalyzer.CellStat consumeCell = new TransactionCategoryAnalyzer.CellStat();
        consumeCell.expense = consume;
        consumeCell.expenseCount = 10;
        stat.majorCells.put(TransactionCategoryAnalyzer.MAJOR_INCOME, incomeCell);
        stat.majorCells.put(TransactionCategoryAnalyzer.MAJOR_CONSUME, consumeCell);
        summary.yearStats.add(stat);
        return summary;
    }

    private static AnomalyDetector.AnomalyTransaction anomaly(String type, String amount,
                                                              String direction, int sourceRow) {
        AnomalyDetector.AnomalyTransaction anomaly = new AnomalyDetector.AnomalyTransaction();
        anomaly.setAnomalyType(type);
        anomaly.setAmount(new BigDecimal(amount));
        anomaly.setDebitCredit(direction);
        anomaly.setSourceRowIndex(sourceRow);
        anomaly.setRelatedSourceRowIndices(Collections.<Integer>emptyList());
        return anomaly;
    }

    private static AnomalyDetector.AnomalyTransaction splitting(int sourceRow, List<Integer> rows) {
        AnomalyDetector.AnomalyTransaction anomaly = anomaly("拆分交易", "600000", "出", sourceRow);
        anomaly.setRelatedSourceRowIndices(rows);
        anomaly.setCounterparty("王五");
        return anomaly;
    }

    private static TransactionRecord record(int sourceRow) {
        TransactionRecord record = new TransactionRecord();
        record.setSourceRowIndex(sourceRow);
        record.setName(SUBJECT);
        record.setAccount("ACC-1");
        record.accountClean = "ACC-1";
        record.setCounterparty("王五");
        record.counterpartyClean = "王五";
        record.setAmount(new BigDecimal("200000"));
        record.setTime(LocalDateTime.of(2023, 1, 1, 12, 0));
        return record;
    }
}
