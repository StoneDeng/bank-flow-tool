package com.bankflow.analysis;

import com.bankflow.model.PersonnelRecord;
import com.bankflow.model.PersonnelRecord.ResumeEntry;
import com.bankflow.model.TenureProfile;
import com.bankflow.model.TenureProfile.KpiType;
import com.bankflow.model.TenureProfile.OverlayItem;
import com.bankflow.model.TenureProfile.OverlayMode;
import com.bankflow.model.TenureProfile.OverlayResult;
import com.bankflow.model.TenureProfile.Segment;
import com.bankflow.model.TenureProfile.SegmentRisk;
import com.bankflow.model.TenureProfile.Stats;
import com.bankflow.model.TenureProfile.WatchlistHit;
import com.bankflow.model.TransactionRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TenureAnalyzerTest {

    private static final BigDecimal LARGE = new BigDecimal("100000");

    private final TenureAnalyzer analyzer = new TenureAnalyzer();

    // ==================== 任期统计 ====================

    @Test
    void statsInsideRangeAndBoundaries() {
        ResumeEntry entry = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", entry);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(tx("张三", "李四", "100000", "进", "2020-01-31 10:00"));   // 起始月，计入
        all.add(tx("张三", "王五", "20000", "出", "2020-12-01 09:00"));    // 结束月，计入
        all.add(tx("张三", "赵六", "9999", "进", "2021-01-01 00:10"));     // 区间外

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE);
        assertEquals(1, profile.getSegments().size());

        Stats stats = profile.getSegments().get(0).stats;
        assertEquals(2, stats.recordCount);
        assertEquals(0, stats.income.compareTo(new BigDecimal("100000")));
        assertEquals(0, stats.expense.compareTo(new BigDecimal("20000")));
        assertEquals(0, stats.netInflow().compareTo(new BigDecimal("80000")));
        assertEquals(1, stats.largeCount);
        assertEquals(2, stats.activeMonths);
        assertEquals(2, stats.counterpartyCount);
        assertEquals(1, profile.getOutOfRangeStats().recordCount);
        assertEquals(0, profile.getOutOfRangeStats().income.compareTo(new BigDecimal("9999")));
    }

    @Test
    void timeMissingOwnTransactionsAreCounted() {
        ResumeEntry entry = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", entry);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(tx("张三", "李四", "1000", "进", "2020-03-01 10:00"));
        // 本人但缺交易时间：不进任期统计，但必须单独计数
        all.add(TransactionRecord.builder()
                .name("张三").counterparty("李四").amount(new BigDecimal("2000"))
                .debitCredit("进").build());
        // 非本人且缺时间：不计入
        all.add(TransactionRecord.builder()
                .name("李四").counterparty("张三").amount(new BigDecimal("3000"))
                .debitCredit("进").build());

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE);
        assertEquals(1, profile.getSegments().get(0).stats.recordCount);
        assertEquals(1, profile.getTimeMissingCount());
    }

    @Test
    void selfTransferKeepsBothLegsAndNetIsZero() {
        ResumeEntry entry = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", entry);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(tx("张三", "张三", "50000", "进", "2020-03-01 10:00"));
        all.add(tx("张三", "张三", "50000", "出", "2020-03-01 10:01"));

        Stats stats = analyzer.analyze(record, all, "张三", LARGE).getSegments().get(0).stats;
        assertEquals(2, stats.recordCount);
        assertEquals(0, stats.income.compareTo(new BigDecimal("50000")));
        assertEquals(0, stats.expense.compareTo(new BigDecimal("50000")));
        assertEquals(0, stats.netInflow().compareTo(BigDecimal.ZERO));
        // 本人不算对手方
        assertEquals(0, stats.counterpartyCount);
        assertEquals(1, stats.activeMonths);
    }

    @Test
    void ongoingEntryHasOpenEnd() {
        ResumeEntry entry = entry(2020, 1, null, null, true);
        PersonnelRecord record = record("张三", entry);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(tx("张三", "李四", "1000", "进", "2030-05-06 10:00"));

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE);
        assertEquals(1, profile.getSegments().get(0).stats.recordCount);
        assertEquals(0, profile.getOutOfRangeStats().recordCount);
    }

    @Test
    void nameMismatchProducesEmptyProfile() {
        ResumeEntry entry = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", entry);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(tx("李四", "王五", "100000", "进", "2020-03-01 10:00"));

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE);
        assertTrue(profile.getOwnRecords().isEmpty());
        assertTrue(profile.getSegments().get(0).stats.isEmpty());
        assertEquals(0, profile.getOutOfRangeStats().recordCount);
    }

    @Test
    void nameNormalizationIgnoresWhitespaceAndAnnotation() {
        ResumeEntry entry = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三（曾用名）", entry);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(tx("张 三", "李四", "1000", "进", "2020-03-01 10:00"));

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE);
        assertEquals(1, profile.getSegments().get(0).stats.recordCount);
        assertEquals("张三", profile.getPerson());
    }

    // ==================== 叠加层 ====================

    @Test
    void overlayLargeSplitsInRangeAndOutOfRange() {
        ResumeEntry entry = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", entry);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(tx("张三", "李四", "150000", "进", "2020-06-01 10:00"));
        all.add(tx("张三", "王五", "200000", "出", "2021-06-01 10:00"));
        all.add(tx("张三", "赵六", "50000", "进", "2020-07-01 10:00"));

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE);
        OverlayResult overlay = analyzer.overlay(profile, OverlayMode.LARGE, null, null);

        assertEquals(1, overlay.inRangeCount());
        assertEquals(1, overlay.outOfRangeCount());
        assertEquals(0, overlay.outOfRange.get(0).amount.compareTo(new BigDecimal("200000")));
        assertNotNull(overlay.segment(entry));
    }

    @Test
    void overlayCounterpartyKeyword() {
        ResumeEntry entry = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", entry);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(tx("张三", "某建筑工程公司", "150000", "进", "2020-06-01 10:00"));
        all.add(tx("张三", "李四", "200000", "出", "2020-06-02 10:00"));

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE);
        OverlayResult overlay = analyzer.overlay(profile, OverlayMode.COUNTERPARTY, "建筑", null);

        assertEquals(1, overlay.inRangeCount());
        assertEquals("某建筑工程公司", overlay.segment(entry).get(0).counterparty);
    }

    @Test
    void overlayTradeTypeMatchesSummaryAsWell() {
        ResumeEntry entry = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", entry);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(TransactionRecord.builder()
                .name("张三").counterparty("李四").amount(new BigDecimal("200000"))
                .debitCredit("进").time(LocalDateTime.parse("2020-06-01T10:00"))
                .tradeType("转账").summary("工程款").build());
        all.add(TransactionRecord.builder()
                .name("张三").counterparty("王五").amount(new BigDecimal("1000"))
                .debitCredit("进").time(LocalDateTime.parse("2020-06-02T10:00"))
                .tradeType("消费").summary("超市").build());

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE);
        OverlayResult overlay = analyzer.overlay(profile, OverlayMode.TRADE_TYPE, "工程", null);

        assertEquals(1, overlay.inRangeCount());
    }

    @Test
    void overlayAnomalyFiltersOtherPeopleAndKeepsOriginalRow() {
        ResumeEntry entry = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", entry);

        List<AnomalyDetector.AnomalyTransaction> anomalies = new ArrayList<>();
        AnomalyDetector.AnomalyTransaction mine = new AnomalyDetector.AnomalyTransaction();
        mine.setName("张三");
        mine.setTime(LocalDateTime.parse("2020-06-01T10:00"));
        mine.setAmount(new BigDecimal("150000"));
        mine.setAnomalyType("大额交易");
        mine.setRiskLevel("高");
        mine.setOriginalRow(List.of("张三", "李四", "150000"));
        anomalies.add(mine);

        AnomalyDetector.AnomalyTransaction other = new AnomalyDetector.AnomalyTransaction();
        other.setName("李四");
        other.setTime(LocalDateTime.parse("2020-06-02T10:00"));
        anomalies.add(other);

        TenureProfile profile = analyzer.analyze(record, new ArrayList<>(), "张三", LARGE);
        OverlayResult overlay = analyzer.overlay(profile, OverlayMode.ANOMALY, null, anomalies);

        assertEquals(1, overlay.inRangeCount());
        OverlayItem item = overlay.segment(entry).get(0);
        assertTrue(item.badge.contains("大额交易"));
        assertTrue(item.hasOriginalRow());
        assertEquals(3, item.originalRow.size());
    }

    @Test
    void overlayAnomalyHighRiskOnlyFoldsLowAndMedium() {
        ResumeEntry entry = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", entry);

        List<AnomalyDetector.AnomalyTransaction> anomalies = new ArrayList<>();
        anomalies.add(anomaly("张三", "2020-06-01T10:00", "高"));
        anomalies.add(anomaly("张三", "2020-07-01T10:00", "中"));
        anomalies.add(anomaly("张三", "2021-06-01T10:00", "低"));

        TenureProfile profile = analyzer.analyze(record, new ArrayList<>(), "张三", LARGE);
        OverlayResult overlay = analyzer.overlay(profile, OverlayMode.ANOMALY, null, anomalies, true);

        assertEquals(1, overlay.inRangeCount());
        assertEquals(1, overlay.folded(entry));
        assertEquals(0, overlay.outOfRangeCount());
        assertEquals(1, overlay.foldedOutOfRange);
        assertEquals(2, overlay.foldedCount());
    }

    @Test
    void overlayItemsSortedByTimeDescending() {
        ResumeEntry entry = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", entry);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(tx("张三", "李四", "150000", "进", "2020-02-01 10:00"));
        all.add(tx("张三", "王五", "160000", "进", "2020-09-01 10:00"));

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE);
        List<OverlayItem> items = analyzer.overlay(profile, OverlayMode.LARGE, null, null).segment(entry);

        assertEquals(2, items.size());
        assertTrue(items.get(0).time.isAfter(items.get(1).time));
    }

    @Test
    void noEntriesMeansAllRecordsOutOfRange() {
        PersonnelRecord record = record("张三");
        List<TransactionRecord> all = new ArrayList<>();
        all.add(tx("张三", "李四", "1000", "进", "2020-03-01 10:00"));

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE);
        assertTrue(profile.getSegments().isEmpty());
        assertEquals(1, profile.getOutOfRangeStats().recordCount);
        Segment none = profile.segmentFor(new ResumeEntry());
        assertNull(none);
    }

    // ==================== 时间容错 / 口径 / 身份绑定 ====================

    @Test
    void missingEndWithoutOngoingIsTimeUnknownAndDoesNotSwallowLaterEntries() {
        ResumeEntry unknown = new ResumeEntry();
        unknown.start = YearMonth.of(2020, 1);
        unknown.periodText = "2020.01-";
        ResumeEntry later = entry(2021, 1, 2021, 12, false);
        PersonnelRecord record = record("张三", unknown, later);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(tx("张三", "李四", "1000", "进", "2021-06-01 10:00"));

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE);
        assertTrue(profile.getSegments().get(0).timeUnknown);
        assertTrue(profile.getSegments().get(0).stats.isEmpty());
        assertEquals(1, profile.getSegments().get(1).stats.recordCount);
        assertEquals(0, profile.getOutOfRangeStats().recordCount);
        assertTrue(profile.getWarnings().stream().anyMatch(w -> w.contains("结束时间无法识别")));
    }

    @Test
    void reversedPeriodIsTimeUnknownAndOverlayItemGoesOutOfRange() {
        ResumeEntry reversed = new ResumeEntry();
        reversed.start = YearMonth.of(2021, 6);
        reversed.end = YearMonth.of(2021, 1);
        reversed.periodText = "2021.06-2021.01";
        PersonnelRecord record = record("张三", reversed);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(tx("张三", "李四", "150000", "进", "2021-03-01 10:00"));

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE);
        assertTrue(profile.getSegments().get(0).timeUnknown);
        assertTrue(profile.getWarnings().stream().anyMatch(w -> w.contains("结束时间早于起始时间")));

        OverlayResult overlay = analyzer.overlay(profile, OverlayMode.LARGE, null, null);
        assertEquals(0, overlay.inRangeCount());
        assertEquals(1, overlay.outOfRangeCount());
    }

    @Test
    void overlappingAndGapEntriesProduceWarnings() {
        ResumeEntry a = entry(2020, 1, 2020, 12, false);
        ResumeEntry overlap = entry(2020, 6, 2020, 8, false);
        ResumeEntry gap = entry(2021, 3, 2021, 5, false);
        PersonnelRecord record = record("张三", a, overlap, gap);

        TenureProfile profile = analyzer.analyze(record, new ArrayList<>(), "张三", LARGE);
        assertTrue(profile.getWarnings().stream().anyMatch(w -> w.contains("重叠")));
        assertTrue(profile.getWarnings().stream().anyMatch(w -> w.contains("空档")));
    }

    @Test
    void externalAmountsExcludeSelfTransferLegs() {
        ResumeEntry entry = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", entry);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(tx("张三", "张三", "50000", "进", "2020-03-01 10:00"));
        all.add(tx("张三", "李四", "30000", "进", "2020-03-02 10:00"));
        all.add(tx("张三", "王五", "20000", "出", "2020-03-03 10:00"));
        all.add(tx("张三", "张三", "50000", "出", "2020-03-04 10:00"));

        Stats stats = analyzer.analyze(record, all, "张三", LARGE).getSegments().get(0).stats;
        assertEquals(0, stats.income.compareTo(new BigDecimal("80000")));
        assertEquals(0, stats.expense.compareTo(new BigDecimal("70000")));
        assertEquals(0, stats.externalIncome.compareTo(new BigDecimal("30000")));
        assertEquals(0, stats.externalExpense.compareTo(new BigDecimal("20000")));
        assertEquals(0, stats.externalNetInflow().compareTo(new BigDecimal("10000")));
        assertEquals(2, stats.counterpartyCount);
    }

    @Test
    void cashInAndCashOutAreCounted() {
        ResumeEntry entry = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", entry);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(TransactionRecord.builder()
                .name("张三").counterparty("李四").amount(new BigDecimal("10000"))
                .debitCredit("进").time(LocalDateTime.parse("2020-03-01T10:00"))
                .cashFlag("现金交易").build());
        all.add(TransactionRecord.builder()
                .name("张三").counterparty("ATM").amount(new BigDecimal("5000"))
                .debitCredit("出").time(LocalDateTime.parse("2020-03-02T10:00"))
                .cashType("取款").build());
        all.add(tx("张三", "王五", "7000", "进", "2020-03-03 10:00"));

        Stats stats = analyzer.analyze(record, all, "张三", LARGE).getSegments().get(0).stats;
        assertEquals(0, stats.cashIn.compareTo(new BigDecimal("10000")));
        assertEquals(0, stats.cashOut.compareTo(new BigDecimal("5000")));
    }

    @Test
    void accountBindingExcludesSameNameOtherAccounts() {
        ResumeEntry entry = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", entry);
        record.setIdCard("110101199001011234");

        List<TransactionRecord> all = new ArrayList<>();
        all.add(TransactionRecord.builder()
                .name("张三").counterparty("李四").amount(new BigDecimal("1000"))
                .debitCredit("进").time(LocalDateTime.parse("2020-03-01T10:00"))
                .account("6222 001").build());   // 本人账户（含空格，归一化后命中）
        all.add(TransactionRecord.builder()
                .name("张三").counterparty("王五").amount(new BigDecimal("2000"))
                .debitCredit("进").time(LocalDateTime.parse("2020-03-02T10:00"))
                .account("6222002").build());    // 同名他人账户 → 排除
        all.add(TransactionRecord.builder()
                .name("张三").counterparty("赵六").amount(new BigDecimal("3000"))
                .debitCredit("进").time(LocalDateTime.parse("2020-03-03T10:00"))
                .account("6222999").build());    // 未知账户 → 安全保留
        all.add(TransactionRecord.builder()
                .name("").counterparty("钱七").amount(new BigDecimal("4000"))
                .debitCredit("进").time(LocalDateTime.parse("2020-03-04T10:00"))
                .account("6222001").build());    // 名称为空但命中本人账户 → 保留

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE,
                new java.util.HashSet<>(List.of("6222001")),
                new java.util.HashSet<>(List.of("6222002")));
        Stats stats = profile.getSegments().get(0).stats;
        assertEquals(3, stats.recordCount);
        assertEquals(0, stats.income.compareTo(new BigDecimal("8000")));
        assertEquals(3, profile.getOwnRecords().size());
    }

    // ==================== 场景闭环（关注名单 / 风险 / 首次对手方） ====================

    @Test
    void firstSeenCounterpartiesOnlyAppearInTheirFirstTenure() {
        ResumeEntry first = entry(2020, 1, 2020, 12, false);
        ResumeEntry second = entry(2021, 1, 2021, 12, false);
        PersonnelRecord record = record("张三", first, second);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(tx("张三", "李四", "1000", "进", "2020-03-01 10:00"));
        all.add(tx("张三", "李四", "1000", "进", "2021-03-01 10:00"));
        all.add(tx("张三", "王五", "1000", "进", "2021-04-01 10:00"));

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE);
        List<String> firstNew = profile.getSegments().get(0).firstSeenCounterparties;
        List<String> secondNew = profile.getSegments().get(1).firstSeenCounterparties;

        assertTrue(firstNew.contains("李四"));
        assertFalse(secondNew.contains("李四"));
        assertTrue(secondNew.contains("王五"));
    }

    @Test
    void watchlistSummaryCountsMatchesPerTenure() {
        ResumeEntry first = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", first);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(tx("张三", "李四", "1000", "进", "2020-03-01 10:00"));
        all.add(tx("张三", "某某建筑工程有限公司", "2000", "出", "2020-04-01 10:00"));
        all.add(tx("张三", "王五", "3000", "进", "2020-05-01 10:00"));

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE);
        WatchlistHit hit = analyzer.summarizeWatchlist(profile, List.of("李四", "建筑工程"))
                .get(first);

        assertEquals(2, hit.count);
        assertEquals(0, hit.amount.compareTo(new BigDecimal("3000")));
        assertEquals(2, hit.matchedNames.size());
    }

    @Test
    void segmentRiskAggregatesAnomaliesByTenure() {
        ResumeEntry first = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", first);

        List<TransactionRecord> all = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            all.add(tx("张三", "李四", "1000", "进", "2020-03-" + (i < 10 ? "0" + i : i) + " 10:00"));
        }

        List<AnomalyDetector.AnomalyTransaction> anomalies = new ArrayList<>();
        anomalies.add(anomaly("张三", "2020-03-01 10:00", "高"));
        anomalies.add(anomaly("张三", "2020-04-01 10:00", "低"));

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE);
        SegmentRisk risk = analyzer.assessSegmentRisks(profile, anomalies).get(first);

        assertEquals(2, risk.anomalyCount);
        assertTrue(risk.densityPercent > 0);
        assertNotNull(risk.level);
    }

    @Test
    void anomalyOverlayCarriesDebitCreditDirection() {
        ResumeEntry first = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", first);

        AnomalyDetector.AnomalyTransaction anomaly = anomaly("张三", "2020-03-01 10:00", "高");

        TenureProfile profile = analyzer.analyze(record, new ArrayList<>(), "张三", LARGE);
        OverlayResult overlay = analyzer.overlay(profile, OverlayMode.ANOMALY, null,
                List.of(anomaly));

        assertEquals(1, overlay.inRangeCount());
        assertEquals("进", overlay.segment(first).get(0).debitCredit);
    }

    @Test
    void overlayItemCarriesCashFlag() {
        ResumeEntry first = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", first);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(TransactionRecord.builder()
                .name("张三").counterparty("李四").amount(new BigDecimal("150000"))
                .debitCredit("进").time(LocalDateTime.parse("2020-03-01T10:00"))
                .cashFlag("现金").build());

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE);
        OverlayResult overlay = analyzer.overlay(profile, OverlayMode.LARGE, null, null);

        assertEquals(1, overlay.inRangeCount());
        assertTrue(overlay.segment(first).get(0).cash);
    }

    // ==================== KPI 下钻 ====================

    @Test
    void kpiRecordsMatchStatsAndExcludeSelfTransfer() {
        ResumeEntry entry = entry(2020, 1, 2020, 12, false);
        PersonnelRecord record = record("张三", entry);

        List<TransactionRecord> all = new ArrayList<>();
        all.add(tx("张三", "李四", "100000", "进", "2020-03-01 10:00"));  // 外部大额进
        all.add(tx("张三", "王五", "20000", "出", "2020-04-01 10:00"));   // 外部出（非大额）
        all.add(tx("张三", "赵六", "120000", "出", "2020-06-01 10:00"));  // 外部大额出
        all.add(tx("张三", "张三", "50000", "进", "2020-05-01 10:00"));   // 自转，不计入

        TenureProfile profile = analyzer.analyze(record, all, "张三", LARGE);
        Segment segment = profile.getSegments().get(0);

        List<TransactionRecord> in = TenureAnalyzer.kpiRecords(profile, segment, KpiType.NET_INCOME);
        List<TransactionRecord> out = TenureAnalyzer.kpiRecords(profile, segment, KpiType.NET_EXPENSE);
        List<TransactionRecord> large = TenureAnalyzer.kpiRecords(profile, segment, KpiType.LARGE_NET);

        assertEquals(1, in.size());
        assertEquals(0, in.get(0).amount.compareTo(new BigDecimal("100000")));
        assertEquals(2, out.size());
        // 大额净转入包含进、出两侧（自转剔除，各自≥阈值），净额应等于 stats.largeNetInflow
        assertEquals(2, large.size());
        BigDecimal largeNet = large.stream()
                .map(t -> "进".equals(t.debitCredit) ? t.amount : t.amount.negate())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, largeNet.compareTo(segment.stats.largeNetInflow));

        List<TenureAnalyzer.CounterpartySummary> suspicious =
                TenureAnalyzer.suspiciousCounterparties(profile, segment);
        assertEquals(segment.stats.suspiciousCounterpartyCount, suspicious.size());
        assertTrue(suspicious.stream().noneMatch(s -> "张三".equals(s.name)));
    }

    // ==================== 构造辅助 ====================

    private static ResumeEntry entry(int startYear, int startMonth,
                                     Integer endYear, Integer endMonth, boolean ongoing) {
        ResumeEntry e = new ResumeEntry();
        e.start = YearMonth.of(startYear, startMonth);
        if (ongoing) {
            e.ongoing = true;
        } else if (endYear != null && endMonth != null) {
            e.end = YearMonth.of(endYear, endMonth);
        }
        e.periodText = ongoing
                ? startYear + "." + String.format("%02d", startMonth) + "-今"
                : startYear + "." + String.format("%02d", startMonth) + "-"
                        + endYear + "." + String.format("%02d", endMonth);
        return e;
    }

    private static PersonnelRecord record(String name, ResumeEntry... entries) {
        PersonnelRecord record = new PersonnelRecord();
        record.setName(name);
        for (ResumeEntry e : entries) {
            record.getResumeEntries().add(e);
        }
        return record;
    }

    private static TransactionRecord tx(String name, String counterparty, String amount,
                                        String debitCredit, String time) {
        return TransactionRecord.builder()
                .name(name)
                .counterparty(counterparty)
                .amount(new BigDecimal(amount))
                .debitCredit(debitCredit)
                .time(LocalDateTime.parse(time.replace(' ', 'T')))
                .build();
    }

    private static AnomalyDetector.AnomalyTransaction anomaly(String name, String time, String risk) {
        AnomalyDetector.AnomalyTransaction anomaly = new AnomalyDetector.AnomalyTransaction();
        anomaly.setName(name);
        anomaly.setTime(LocalDateTime.parse(time.replace(' ', 'T')));
        anomaly.setRiskLevel(risk);
        anomaly.setAnomalyType("测试异常");
        anomaly.setAmount(new BigDecimal("1000"));
        anomaly.setDebitCredit("进");
        return anomaly;
    }
}
