package com.bankflow.analysis;

import com.bankflow.model.AnalysisResultStore;
import com.bankflow.model.TransactionRecord;
import com.bankflow.risk.concern.ConcernMetrics;
import com.bankflow.risk.concern.MetricStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ConcernMetricsAssemblerTest {

    @Test
    void assemblesCashNightAndCrossGroupDeduplicatedSplittingMetrics() {
        AnalysisResultStore store = new AnalysisResultStore();
        store.setTargetPerson("张三");
        store.setOriginalTotalTransactionCount(10);
        store.setTotalIncome(new BigDecimal("1000000"));
        store.setTotalExpense(new BigDecimal("800000"));
        store.setAnomalyAnalysisComplete(true);
        store.setAnomalyTransactions(Arrays.asList(
                anomaly("现金交易", "100", "进", 1, Collections.emptyList()),
                anomaly("现金交易", "200", "出", 2, Collections.emptyList()),
                anomaly("非常规时间交易", "300", "进", 3, Collections.emptyList()),
                anomaly("拆分交易", "400", "出", 1, Arrays.asList(1, 2)),
                anomaly("拆分交易", "500", "出", 2, Arrays.asList(2, 3)),
                anomaly("拆分交易", "600", "出", 4, Collections.singletonList(4))));

        ConcernMetrics metrics = ConcernMetricsAssembler.assemble(store, Arrays.asList(
                record(1, "李四"), record(2, "王五"), record(3, "赵六"), record(4, "张三")));

        assertEquals(new BigDecimal("100"), metrics.cashDepositTotal);
        assertEquals(new BigDecimal("200"), metrics.cashWithdrawTotal);
        assertEquals(1, metrics.cashDepositCount);
        assertEquals(1, metrics.cashWithdrawCount);
        assertEquals(1, metrics.nightCount);
        assertEquals(new BigDecimal("300"), metrics.nightAmount);
        assertEquals(3, metrics.splittingGroupCount);
        assertEquals(2, metrics.splittingEligibleGroupCount);
        assertEquals(1, metrics.splittingSelfTransferGroupCount);
        assertEquals(3, metrics.splittingTransactionCount);
        assertEquals(new BigDecimal("0.30000000"), metrics.splittingDensity);
    }

    @Test
    void splittingWithoutSourceRowsIsUnknownInsteadOfZeroDensity() {
        AnalysisResultStore store = new AnalysisResultStore();
        store.setTargetPerson("张三");
        store.setOriginalTotalTransactionCount(10);
        store.setAnomalyAnalysisComplete(true);
        store.setAnomalyTransactions(Collections.singletonList(
                anomaly("拆分交易", "400", "出", -1, Collections.singletonList(-1))));

        ConcernMetrics metrics = ConcernMetricsAssembler.assemble(store, Collections.emptyList());

        assertEquals(MetricStatus.MISSING, metrics.splittingStatus);
        assertNull(metrics.splittingDensity);
    }

    @Test
    void collectedEmptyAnomalyResultsAreNotMissing() {
        AnalysisResultStore store = new AnalysisResultStore();
        store.setTargetPerson("张三");
        store.setOriginalTotalTransactionCount(10);
        store.setAnomalyAnalysisComplete(true);

        ConcernMetrics metrics = ConcernMetricsAssembler.assemble(store, Collections.emptyList());

        assertEquals(MetricStatus.COLLECTED_EMPTY, metrics.cashStatus);
        assertEquals(MetricStatus.COLLECTED_EMPTY, metrics.nightStatus);
        assertEquals(MetricStatus.COLLECTED_EMPTY, metrics.splittingStatus);
    }

    @Test
    void missingIncomeGapDoesNotFallbackTaxIncomeToZero() {
        AnalysisResultStore store = new AnalysisResultStore();
        store.setTargetPerson("张三");
        store.setIncomeGapResult(null);

        ConcernMetrics metrics = ConcernMetricsAssembler.assemble(store, Collections.emptyList());

        assertNull(metrics.periodTaxIncome);
        assertEquals(MetricStatus.MISSING, metrics.incomeStatus);
    }

    @Test
    void failedAnomalyDetectionKeepsAnomalyMetricsMissing() {
        AnalysisResultStore store = new AnalysisResultStore();
        store.setTargetPerson("张三");
        store.setOriginalTotalTransactionCount(10);
        store.setAnomalyAnalysisSucceeded(false);
        store.setAnomalyAnalysisComplete(false);
        store.setAnomalyTransactions(Collections.singletonList(
                anomaly("现金交易", "100", "进", 1, Collections.emptyList())));

        ConcernMetrics metrics = ConcernMetricsAssembler.assemble(store, Collections.emptyList());

        assertEquals(MetricStatus.MISSING, metrics.cashStatus);
        assertEquals(MetricStatus.MISSING, metrics.nightStatus);
        assertEquals(MetricStatus.MISSING, metrics.splittingStatus);
    }

    @Test
    void burstMetricsOnlyReadPrecomputedStoreResult() {
        AnalysisResultStore store = new AnalysisResultStore();
        store.setTargetPerson("张三");

        ConcernMetrics missing = ConcernMetricsAssembler.assemble(store, Collections.emptyList());
        assertEquals(MetricStatus.MISSING, missing.burstStatus);

        store.setBurstPeriods(Collections.emptyList());
        ConcernMetrics empty = ConcernMetricsAssembler.assemble(store, Collections.emptyList());
        assertEquals(MetricStatus.COLLECTED_EMPTY, empty.burstStatus);

        com.bankflow.model.BurstPeriod period =
                new com.bankflow.model.BurstPeriod(java.time.LocalDate.of(2024, 1, 1),
                        java.time.LocalDate.of(2024, 1, 3));
        store.setBurstPeriods(Collections.singletonList(period));
        ConcernMetrics available = ConcernMetricsAssembler.assemble(store, Collections.emptyList());
        assertEquals(MetricStatus.AVAILABLE, available.burstStatus);
        assertEquals(1, available.burstPeriods.size());
    }

    @Test
    void nightAmountSplitsInflowAndOutflow() {
        AnalysisResultStore store = new AnalysisResultStore();
        store.setTargetPerson("张三");
        store.setOriginalTotalTransactionCount(10);
        store.setAnomalyAnalysisComplete(true);
        store.setAnomalyTransactions(Arrays.asList(
                anomaly("非常规时间交易", "300", "进", 1, Collections.emptyList()),
                anomaly("非常规时间交易", "200", "出", 2, Collections.emptyList())));

        ConcernMetrics metrics = ConcernMetricsAssembler.assemble(store, Collections.emptyList());

        assertEquals(new BigDecimal("300"), metrics.nightInflowAmount);
        assertEquals(new BigDecimal("200"), metrics.nightOutflowAmount);
    }

    private static AnomalyDetector.AnomalyTransaction anomaly(String type, String amount, String direction,
                                                               int sourceRow, java.util.List<Integer> relatedRows) {
        AnomalyDetector.AnomalyTransaction anomaly = new AnomalyDetector.AnomalyTransaction();
        anomaly.setAnomalyType(type);
        anomaly.setAmount(new BigDecimal(amount));
        anomaly.setDebitCredit(direction);
        anomaly.setSourceRowIndex(sourceRow);
        anomaly.setRelatedSourceRowIndices(relatedRows);
        return anomaly;
    }

    private static TransactionRecord record(int sourceRow, String counterparty) {
        TransactionRecord record = new TransactionRecord();
        record.setSourceRowIndex(sourceRow);
        record.setName("张三");
        record.setAccount("ACCOUNT-1");
        record.accountClean = "ACCOUNT-1";
        record.setCounterparty(counterparty);
        record.counterpartyClean = counterparty;
        record.setAmount(new BigDecimal("100"));
        record.setTime(LocalDateTime.of(2024, 1, 1, 12, 0));
        return record;
    }
}
