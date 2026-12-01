package com.bankflow.risk.concern;

import com.bankflow.model.BurstPeriod;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConcernRuleEngineTest {

    private final ConcernRuleEngine engine = new ConcernRuleEngine(DefaultConcernRules.defaults());
    private final ConcernContext context = new ConcernContext("张三", 2020, 2024,
            Collections.emptyMap(), "run-1", "rules-v1", "metrics-v1");

    @Test
    void a1SupportsAdjacentYearAndSingleYearRules() {
        ConcernMetrics metrics = incomeMetrics("1000000");
        metrics.positiveGapTotal = new BigDecimal("300000");
        metrics.positiveGapRatio = new BigDecimal("0.30");
        metrics.positiveGapYears.add(gapYear(2020, "150000", "0", "500000"));
        metrics.positiveGapYears.add(gapYear(2021, "150000", "0", "500000"));
        assertEquals(ConcernStatus.HIT, item(engine.evaluate(metrics, context), "A1").getStatus());

        metrics.positiveGapYears.clear();
        metrics.positiveGapYears.add(gapYear(2020, "1000000", "0", "1400000"));
        assertEquals(ConcernStatus.HIT, item(engine.evaluate(metrics, context), "A1").getStatus());

        metrics.positiveGapYears.get(0).gap = new BigDecimal("999999");
        assertEquals(ConcernStatus.NOT_HIT, item(engine.evaluate(metrics, context), "A1").getStatus());
    }

    @Test
    void a1EmptyBalanceSeriesIsUnknownNotNotHit() {
        ConcernMetrics metrics = incomeMetrics("1000000");
        metrics.yearlyBalanceCount = 0;
        assertEquals(ConcernStatus.UNKNOWN, item(engine.evaluate(metrics, context), "A1").getStatus());

        // 有逐年结余、只是全部为正：才是真正的未触发
        metrics.yearlyBalanceCount = 8;
        assertEquals(ConcernStatus.NOT_HIT, item(engine.evaluate(metrics, context), "A1").getStatus());
    }

    @Test
    void a1WithoutTaxDataStillJudgesOnIncomeNet() {
        ConcernMetrics metrics = new ConcernMetrics();
        metrics.incomeStatus = MetricStatus.AVAILABLE;
        metrics.periodTaxIncome = null;
        metrics.yearlyBalanceCount = 3;
        metrics.positiveGapTotal = new BigDecimal("1200000");
        metrics.positiveGapRatio = new BigDecimal("0.80");
        // 单年缺口 120 万 ≥ 收入类净额 150 万的 70%（105 万），命中
        metrics.positiveGapYears.add(gapYear(2023, "1200000", "0", "1500000"));

        ConcernItem item = item(engine.evaluate(metrics, context), "A1");
        // 申报收入缺失不再导致 UNKNOWN，阈值分母为收入类净额
        assertEquals(ConcernStatus.HIT, item.getStatus());
        assertEquals(ConcernDataStatus.COMPLETE, item.getDataStatus());
    }

    @Test
    void a1WithoutTaxDataUsesIncomeNetAndNeverUnknown() {
        ConcernMetrics metrics = new ConcernMetrics();
        metrics.incomeStatus = MetricStatus.AVAILABLE;
        metrics.periodTaxIncome = null;
        metrics.yearlyBalanceCount = 4;
        metrics.positiveGapTotal = new BigDecimal("900000");
        metrics.positiveGapRatio = new BigDecimal("0.225");
        // 相邻两年缺口 90 万 < 该两年收入类净额 400 万的 30%（120 万），不命中
        metrics.positiveGapYears.add(gapYear(2022, "500000", "0", "2000000"));
        metrics.positiveGapYears.add(gapYear(2023, "400000", "0", "2000000"));

        ConcernItem item = item(engine.evaluate(metrics, context), "A1");
        assertEquals(ConcernStatus.NOT_HIT, item.getStatus());
    }

    @Test
    void a4RatesUseClassifiedTotalInflowAndShowCashGap() {
        ConcernMetrics metrics = new ConcernMetrics();
        metrics.cashStatus = MetricStatus.AVAILABLE;
        metrics.cashDepositTotal = new BigDecimal("2018604.51");
        metrics.cashWithdrawTotal = new BigDecimal("3074544.91");
        metrics.cashDepositCount = 10;
        metrics.cashWithdrawCount = 20;
        metrics.cashMaxItem = new ConcernMetrics.CashItem();
        metrics.cashMaxItem.amount = new BigDecimal("500000");
        metrics.classifiedTotalInflow = new BigDecimal("90416031.72");
        metrics.depositRate = new BigDecimal("0.022326");
        metrics.withdrawRate = new BigDecimal("0.034004");
        metrics.cashClassifiedDeposit = new BigDecimal("71782.93");
        metrics.cashClassifiedWithdraw = new BigDecimal("96376.75");
        metrics.cashDepositDiff = metrics.cashDepositTotal.subtract(metrics.cashClassifiedDeposit);
        metrics.cashWithdrawDiff = metrics.cashWithdrawTotal.subtract(metrics.cashClassifiedWithdraw);

        ConcernItem item = item(engine.evaluate(metrics, context), "A4");
        assertEquals(ConcernStatus.HIT, item.getStatus());
        assertTrue(item.getActualValues().stream().anyMatch(v ->
                "分类口径总流入（分母）".equals(v.getName())));
        assertTrue(item.getActualValues().stream().anyMatch(v ->
                "现金口径差额".equals(v.getName())
                        && v.getTextValue().contains("194.68")
                        && v.getTextValue().contains("297.82")));
    }

    @Test
    void a2CardStatesDenominatorScope() {
        ConcernMetrics metrics = new ConcernMetrics();
        metrics.concentrationStatus = MetricStatus.AVAILABLE;
        metrics.concentrationDenominator = new BigDecimal("100142207.11");
        metrics.concentrationTop1Rate = new BigDecimal("0.27184556");
        metrics.concentrationTop3Rate = new BigDecimal("0.45504291");
        metrics.concentrationCompositeRate = new BigDecimal("0.38176397");
        ConcernItem item = item(engine.evaluate(metrics, context), "A2");
        assertTrue(item.getActualValues().stream().anyMatch(v ->
                "分母口径".equals(v.getName()) && v.getTextValue().contains("不含本人对划")
                        && v.getTextValue().contains("不含对手方缺失")));
    }

    @Test
    void b2HitPeriodOutsideCoverageIsAnnotated() {
        ConcernMetrics metrics = new ConcernMetrics();
        metrics.burstStatus = MetricStatus.AVAILABLE;
        BurstPeriod period = new BurstPeriod(LocalDate.of(2013, 7, 16), LocalDate.of(2013, 7, 19));
        period.addInflow(new BigDecimal("3008276.45"));
        period.setFastOutSameDayRatio(0.0);
        period.setFastOut3DayRatio(0.80);
        metrics.burstPeriods.add(period);

        ConcernItem item = item(engine.evaluate(metrics, context), "B2");
        assertEquals(ConcernStatus.HIT, item.getStatus());
        assertTrue(item.getActualValues().stream().anyMatch(v ->
                "命中期区间".equals(v.getName())
                        && v.getTextValue().contains("2013")
                        && v.getTextValue().contains("不在申报覆盖期")));
    }

    @Test
    void a2UsesTop1OrCompositeAndDistinguishesEmptyOutflow() {
        ConcernMetrics metrics = new ConcernMetrics();
        metrics.concentrationStatus = MetricStatus.AVAILABLE;
        metrics.concentrationDenominator = new BigDecimal("1000000");
        metrics.concentrationTop1Rate = new BigDecimal("0.30");
        metrics.concentrationTop3Rate = new BigDecimal("0.50");
        metrics.concentrationCompositeRate = new BigDecimal("0.42");
        assertEquals(ConcernStatus.HIT, item(engine.evaluate(metrics, context), "A2").getStatus());

        metrics.concentrationTop1Rate = new BigDecimal("0.29");
        assertEquals(ConcernStatus.NOT_HIT, item(engine.evaluate(metrics, context), "A2").getStatus());

        metrics.concentrationStatus = MetricStatus.COLLECTED_EMPTY;
        assertEquals(ConcernStatus.NOT_HIT, item(engine.evaluate(metrics, context), "A2").getStatus());
    }

    @Test
    void a3ThresholdAndMissingDensitySemantics() {
        ConcernMetrics metrics = new ConcernMetrics();
        metrics.splittingStatus = MetricStatus.AVAILABLE;
        metrics.splittingEligibleGroupCount = 1;
        metrics.splittingTransactionCount = 600;
        metrics.originalTotalTransactionCount = 100000;
        metrics.splittingDensity = new BigDecimal("0.006");
        assertEquals(ConcernStatus.HIT, item(engine.evaluate(metrics, context), "A3").getStatus());

        metrics.splittingDensity = null;
        assertEquals(ConcernStatus.UNKNOWN, item(engine.evaluate(metrics, context), "A3").getStatus());
    }

    @Test
    void a4CashThresholdsAreInclusive() {
        ConcernMetrics metrics = new ConcernMetrics();
        metrics.cashStatus = MetricStatus.AVAILABLE;
        metrics.cashDepositTotal = new BigDecimal("1000000");
        metrics.cashWithdrawTotal = BigDecimal.ZERO;
        assertEquals(ConcernStatus.HIT, item(engine.evaluate(metrics, context), "A4").getStatus());

        metrics.cashDepositTotal = BigDecimal.ZERO;
        metrics.cashWithdrawTotal = new BigDecimal("3000000");
        assertEquals(ConcernStatus.HIT, item(engine.evaluate(metrics, context), "A4").getStatus());
    }

    @Test
    void b1MissingRatioIsUnknownUnlessMaximumItemAlreadyHits() {
        ConcernMetrics metrics = nightMetrics(3, "500000", null, "999999");
        assertEquals(ConcernStatus.UNKNOWN, item(engine.evaluate(metrics, context), "B1").getStatus());

        metrics.nightMaxItem.amount = new BigDecimal("1000000");
        assertEquals(ConcernStatus.HIT, item(engine.evaluate(metrics, context), "B1").getStatus());

        metrics.nightCountRatio = new BigDecimal("0.02");
        metrics.nightMaxItem.amount = new BigDecimal("999999");
        assertEquals(ConcernStatus.NOT_HIT, item(engine.evaluate(metrics, context), "B1").getStatus());
    }

    @Test
    void b2BurstThresholdIsInclusive() {
        ConcernMetrics metrics = new ConcernMetrics();
        metrics.burstStatus = MetricStatus.AVAILABLE;
        BurstPeriod period = burst("1000000", 0.60, 0.70);
        metrics.burstPeriods.add(period);
        assertEquals(ConcernStatus.HIT, item(engine.evaluate(metrics, context), "B2").getStatus());

        period.addInflow(new BigDecimal("-1"));
        assertEquals(ConcernStatus.NOT_HIT, item(engine.evaluate(metrics, context), "B2").getStatus());
    }

    @Test
    void b3PropertyThresholdDoesNotRequireVehicleData() {
        ConcernMetrics metrics = assets(3, null, MetricStatus.MISSING, "0");
        metrics.hasTaxData = true;
        metrics.taxDataStatus = MetricStatus.AVAILABLE;
        assertEquals(ConcernStatus.HIT, item(engine.evaluate(metrics, context), "B3").getStatus());

        metrics.propertyUnitCount = 0;
        assertEquals(ConcernStatus.UNKNOWN, item(engine.evaluate(metrics, context), "B3").getStatus());
    }

    @Test
    void b3MissingTaxDataIsUnknownAfterAssetThresholdIsMet() {
        ConcernMetrics metrics = assets(3, 1, MetricStatus.AVAILABLE, "1000000");
        assertEquals(ConcernStatus.UNKNOWN, item(engine.evaluate(metrics, context), "B3").getStatus());
    }

    @Test
    void b3CombinedAssetCountAndIncomeRatioBoundaries() {
        ConcernMetrics metrics = assets(1, 3, MetricStatus.AVAILABLE, "1000000");
        metrics.hasTaxData = true;
        metrics.taxDataStatus = MetricStatus.AVAILABLE;
        metrics.registeredAssetValue = new BigDecimal("4999999");
        assertEquals(ConcernStatus.NOT_HIT, item(engine.evaluate(metrics, context), "B3").getStatus());

        metrics.registeredAssetValue = new BigDecimal("5000000");
        assertEquals(ConcernStatus.HIT, item(engine.evaluate(metrics, context), "B3").getStatus());
    }

    @Test
    void b3ZeroDeclarationHitsButVehicleGapDowngradesDataStatus() {
        ConcernMetrics metrics = assets(3, null, MetricStatus.MISSING, "0");
        metrics.hasTaxData = true;
        metrics.taxDataStatus = MetricStatus.AVAILABLE;

        ConcernItem item = item(engine.evaluate(metrics, context), "B3");
        assertEquals(ConcernStatus.HIT, item.getStatus());
        assertEquals(ConcernDataStatus.PARTIAL, item.getDataStatus());

        metrics.vehicleDedupStatus = MetricStatus.AVAILABLE;
        metrics.vehicleUnitCount = 1;
        assertEquals(ConcernDataStatus.COMPLETE, item(engine.evaluate(metrics, context), "B3").getDataStatus());
    }

    @Test
    void missingDetailEvidenceDowngradesA2ToPartial() {
        ConcernMetrics a3 = new ConcernMetrics();
        a3.concentrationStatus = MetricStatus.AVAILABLE;
        a3.concentrationDenominator = new BigDecimal("1000000");
        a3.concentrationTop1Rate = new BigDecimal("0.30");
        a3.concentrationTop3Rate = null;
        a3.concentrationCompositeRate = new BigDecimal("0.42");
        assertEquals(ConcernDataStatus.PARTIAL, item(engine.evaluate(a3, context), "A2").getDataStatus());
    }

    @Test
    void b2WithoutObservedOutflowIsPartial() {
        ConcernMetrics metrics = new ConcernMetrics();
        metrics.burstStatus = MetricStatus.AVAILABLE;
        metrics.burstPeriods.add(burst("1000000", 0.60, 0.70));

        assertEquals(ConcernDataStatus.PARTIAL, item(engine.evaluate(metrics, context), "B2").getDataStatus());
    }

    @Test
    void engineIsolatesRuleFailureAndSortsResults() {
        ConcernRule broken = new ConcernRule() {
            public String getId() { return "X"; }
            public String getName() { return "异常规则"; }
            public ConcernLevel getLevel() { return ConcernLevel.KEY; }
            public int getDisplayOrder() { return 0; }
            public ConcernItem evaluate(ConcernMetrics metrics, ConcernContext context) {
                throw new IllegalStateException("test");
            }
        };
        ConcernRuleEngine isolated = new ConcernRuleEngine(Arrays.asList(broken,
                DefaultConcernRules.defaults().get(0)));
        ConcernResult result = isolated.evaluate(new ConcernMetrics(), context);
        assertEquals(ConcernStatus.UNKNOWN, result.getItems().get(0).getStatus());
        assertTrue(result.getItems().get(0).getUnknownReason().contains("规则执行失败"));
    }

    private static ConcernMetrics incomeMetrics(String tax) {
        ConcernMetrics metrics = new ConcernMetrics();
        metrics.incomeStatus = MetricStatus.AVAILABLE;
        metrics.periodTaxIncome = new BigDecimal(tax);
        return metrics;
    }

    private static ConcernMetrics.PositiveGapYear gapYear(int year, String gap, String tax) {
        return gapYear(year, gap, tax, "0");
    }

    private static ConcernMetrics.PositiveGapYear gapYear(int year, String gap, String tax, String incomeNet) {
        ConcernMetrics.PositiveGapYear row = new ConcernMetrics.PositiveGapYear();
        row.year = year;
        row.gap = new BigDecimal(gap);
        row.taxIncome = new BigDecimal(tax);
        row.incomeNet = new BigDecimal(incomeNet);
        return row;
    }

    private static ConcernMetrics nightMetrics(int count, String amount, String ratio, String max) {
        ConcernMetrics metrics = new ConcernMetrics();
        metrics.nightStatus = MetricStatus.AVAILABLE;
        metrics.nightCount = count;
        metrics.nightAmount = new BigDecimal(amount);
        metrics.nightCountRatio = ratio == null ? null : new BigDecimal(ratio);
        metrics.nightMaxItem = new ConcernMetrics.NightItem();
        metrics.nightMaxItem.amount = new BigDecimal(max);
        return metrics;
    }

    private static BurstPeriod burst(String inflow, double sameDay, double threeDay) {
        BurstPeriod period = new BurstPeriod(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 3));
        period.addInflow(new BigDecimal(inflow));
        period.setFastOutSameDayRatio(sameDay);
        period.setFastOut3DayRatio(threeDay);
        return period;
    }

    private static ConcernMetrics assets(int properties, Integer vehicles, MetricStatus vehicleStatus, String tax) {
        ConcernMetrics metrics = new ConcernMetrics();
        metrics.assetStatus = MetricStatus.AVAILABLE;
        metrics.vehicleDedupStatus = vehicleStatus;
        metrics.propertyUnitCount = properties;
        metrics.vehicleUnitCount = vehicles;
        metrics.periodTaxIncome = new BigDecimal(tax);
        metrics.registeredAssetValue = BigDecimal.ZERO;
        return metrics;
    }

    private static ConcernItem item(ConcernResult result, String id) {
        for (ConcernItem item : result.getItems()) {
            if (id.equals(item.getId())) return item;
        }
        throw new AssertionError("缺少关注点 " + id);
    }
}
