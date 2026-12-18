package com.bankflow.risk;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PathRiskScorer 表驱动测试（第 0 期 0-8）：
 * 空路径 / 单节点小额 / 有环路（回流）/ 深路径+大额+回流 组合
 */
class PathRiskScorerTest {

    /** 测试用 StepInfo 桩 */
    private static PathRiskScorer.StepInfo step(LocalDateTime time, String tradeType,
                                                boolean merged, int mergedCount) {
        return new PathRiskScorer.StepInfo() {
            @Override public LocalDateTime getTime() { return time; }
            @Override public String getTradeType() { return tradeType; }
            @Override public boolean isMerged() { return merged; }
            @Override public int getMergedCount() { return mergedCount; }
        };
    }

    /** 测试用 PathRiskInput 桩 */
    private static PathRiskScorer.PathRiskInput path(List<PathRiskScorer.StepInfo> steps,
                                                     String totalAmount, boolean circular) {
        BigDecimal total = totalAmount == null ? null : new BigDecimal(totalAmount);
        return new PathRiskScorer.PathRiskInput() {
            @Override public List<? extends PathRiskScorer.StepInfo> getSteps() { return steps; }
            @Override public BigDecimal getTotalAmount() { return total; }
            @Override public boolean isCircular() { return circular; }
        };
    }

    private static List<PathRiskScorer.StepInfo> steps(int n) {
        List<PathRiskScorer.StepInfo> list = new ArrayList<>();
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 10, 0);
        for (int i = 0; i < n; i++) {
            // 每步间隔 24 小时，总跨度 >72h，避免触发快速流转加分
            list.add(step(base.plusHours((i + 1L) * 24), "转账", false, 0));
        }
        return list;
    }

    @Test
    void empty_path_scores_zero_low() {
        PathRiskScorer.PathRiskResult r = PathRiskScorer.score(path(Collections.emptyList(), null, false));
        assertEquals(0, r.getScore());
        assertEquals(RiskLevel.LOW, r.getLevel());
    }

    @Test
    void single_step_small_amount_is_low() {
        PathRiskScorer.PathRiskResult r = PathRiskScorer.score(path(steps(1), "5000", false));
        assertEquals(0, r.getScore());
        assertEquals(RiskLevel.LOW, r.getLevel());
    }

    @Test
    void circular_path_gets_backflow_score_and_reason() {
        // 环路固定 +5 分（默认 risk.path.score.circular=5），且原因含"回流"
        PathRiskScorer.PathRiskResult r = PathRiskScorer.score(path(steps(1), "5000", true));
        assertEquals(5, r.getScore());
        assertEquals(RiskLevel.LOW, r.getLevel());
        assertTrue(r.getReasons().contains("回流"), "环路路径原因应包含回流: " + r.getReasons());
    }

    @Test
    void deep_large_circular_path_is_critical() {
        // 5层深路径(+15) + 100万大额(+35) + 回流(+5) = 55 ≥ 45 → CRITICAL
        PathRiskScorer.PathRiskResult r = PathRiskScorer.score(path(steps(5), "1500000", true));
        assertEquals(55, r.getScore());
        assertEquals(RiskLevel.CRITICAL, r.getLevel());
    }

    @Test
    void medium_depth_medium_amount_is_high() {
        // 3层路径(+8) + 50万(+20) = 28 → MEDIUM（15~29）；6层(+15)+50万(+20)=35 → HIGH
        PathRiskScorer.PathRiskResult medium = PathRiskScorer.score(path(steps(3), "500000", false));
        assertEquals(28, medium.getScore());
        assertEquals(RiskLevel.MEDIUM, medium.getLevel());

        PathRiskScorer.PathRiskResult high = PathRiskScorer.score(path(steps(6), "500000", false));
        assertEquals(35, high.getScore());
        assertEquals(RiskLevel.HIGH, high.getLevel());
    }

    // ==================== 等级阈值精确边界 ====================

    @Test
    void levelThresholds_areInclusiveOnExactScore() {
        // 15 分恰好命中 MEDIUM 下限（5 层 +15，无金额、无回流）
        PathRiskScorer.PathRiskResult atMedium = PathRiskScorer.score(path(steps(5), null, false));
        assertEquals(15, atMedium.getScore());
        assertEquals(RiskLevel.MEDIUM, atMedium.getLevel(), "15 分应判为中风险（含边界）");

        // 14 分差 1 分仍为 LOW（3 层 +8，理财 +6）
        PathRiskScorer.PathRiskResult belowMedium = PathRiskScorer.score(
                path(typedSteps(3, "基金申购"), null, false));
        assertEquals(14, belowMedium.getScore());
        assertEquals(RiskLevel.LOW, belowMedium.getLevel(), "14 分应判为低风险");

        // 30 分恰好命中 HIGH 下限（5 层 +15，10 万 +10，回流 +5）
        PathRiskScorer.PathRiskResult atHigh = PathRiskScorer.score(path(steps(5), "100000", true));
        assertEquals(30, atHigh.getScore());
        assertEquals(RiskLevel.HIGH, atHigh.getLevel(), "30 分应判为高风险（含边界）");

        // 45 分恰好命中 CRITICAL 下限（5 层 +15，快速 +18，现金 +12）
        PathRiskScorer.PathRiskResult atCritical = PathRiskScorer.score(
                path(typedSteps(5, "现金取款", 5), null, false));
        assertEquals(45, atCritical.getScore());
        assertEquals(RiskLevel.CRITICAL, atCritical.getLevel(), "45 分应判为严重风险（含边界）");
    }

    // ==================== 金额阈值精确边界 ====================

    @Test
    void amountThresholds_areInclusiveOnExactValue() {
        // 10 万整：+10；少 1 分不加分
        assertEquals(10, baseFiveStepsWithAmount("100000"));
        assertEquals(0, baseFiveStepsWithAmount("99999.99"));
        // 50 万整：+20；少 1 分仍是 +10
        assertEquals(20, baseFiveStepsWithAmount("500000"));
        assertEquals(10, baseFiveStepsWithAmount("499999.99"));
        // 100 万整：+35；少 1 分仍是 +20
        assertEquals(35, baseFiveStepsWithAmount("1000000"));
        assertEquals(20, baseFiveStepsWithAmount("999999.99"));
    }

    @Test
    void nullTotalAmountAddsNoAmountScore() {
        PathRiskScorer.PathRiskResult r = PathRiskScorer.score(path(steps(5), null, false));
        assertEquals(15, r.getScore(), "金额为 null 时只计路径长度分");
        assertFalse(r.getReasons().contains("金额"), "金额为 null 不应输出金额原因: " + r.getReasons());
    }

    // ==================== 快速流转时间窗口边界 ====================

    @Test
    void fastFlowWindow_boundaryAt24And72Hours() {
        // 4 步、跨度 24 小时整 → 快速 +18（另有 4 层 +8）
        assertEquals(26, scoreOf(spanSteps(24), null, false));
        // 跨度 25 小时 → 降为较快 +10
        assertEquals(18, scoreOf(spanSteps(25), null, false));
        // 跨度 72 小时整 → 仍在较快窗口内
        assertEquals(18, scoreOf(spanSteps(72), null, false));
        // 跨度 73 小时 → 超出窗口，只剩 4 层 +8
        assertEquals(8, scoreOf(spanSteps(73), null, false));
    }

    @Test
    void fastFlowRequiresAtLeastFourSteps() {
        // 3 步即使 1 小时内完成也不加快速流转分，只计 3 层 +8
        assertEquals(8, scoreOf(spanSteps(1, 3), null, false));
        // 4 步同样 1 小时内 → +18
        assertEquals(26, scoreOf(spanSteps(1, 4), null, false));
    }

    @Test
    void fastFlowNeedsBothStepTimes() {
        List<PathRiskScorer.StepInfo> steps = new ArrayList<>();
        steps.add(step(null, "转账", false, 0));
        steps.add(step(null, "转账", false, 0));
        steps.add(step(null, "转账", false, 0));
        steps.add(step(null, "转账", false, 0));
        assertEquals(8, scoreOf(steps, null, false), "缺少时间时不应误判快速流转");
    }

    // ==================== 合并交易边界 ====================

    @Test
    void mergedCountBoundaries() {
        // 合并 3 笔：达到中等下限 +8
        assertEquals(8, scoreOf(mergedSteps(3), null, false));
        // 2 笔不达阈值，不加分
        assertEquals(0, scoreOf(mergedSteps(2), null, false));
        // 5 笔：达到高等下限 +15
        assertEquals(15, scoreOf(mergedSteps(5), null, false));
        // 跨步骤累加：3 + 3 = 6 笔 → 高等 +15
        List<PathRiskScorer.StepInfo> twoSteps = new ArrayList<>();
        twoSteps.add(step(LocalDateTime.of(2026, 1, 1, 0, 0), "转账", true, 3));
        twoSteps.add(step(LocalDateTime.of(2026, 1, 3, 0, 0), "转账", true, 3));
        assertEquals(15, scoreOf(twoSteps, null, false));
    }

    // ==================== 现金 / 投资关键词 ====================

    @Test
    void cashAndInvestmentKeywordRecognition() {
        assertEquals(12, scoreOf(typedSteps(2, "ATM取现"), null, false), "取现应识别为现金");
        assertEquals(12, scoreOf(typedSteps(2, "CASH OUT"), null, false), "英文大写现金词应识别");
        assertEquals(6, scoreOf(typedSteps(2, "基金申购"), null, false), "基金应识别为投资理财");
        assertEquals(0, scoreOf(typedSteps(2, "跨行转账"), null, false), "普通转账不应命中现金/理财");
    }

    // ==================== 辅助方法 ====================

    /** 5 层路径在给定金额下的总分（无回流，24 小时间隔，不触发快速流转） */
    private static int baseFiveStepsWithAmount(String amount) {
        return scoreOf(steps(5), amount, false) - 15;
    }

    private static int scoreOf(List<PathRiskScorer.StepInfo> steps, String amount, boolean circular) {
        return PathRiskScorer.score(path(steps, amount, circular)).getScore();
    }

    /** 统一交易类型、按固定间隔排布的路径 */
    private static List<PathRiskScorer.StepInfo> typedSteps(int n, String tradeType) {
        return typedSteps(n, tradeType, 24);
    }

    private static List<PathRiskScorer.StepInfo> typedSteps(int n, String tradeType, long stepHours) {
        List<PathRiskScorer.StepInfo> list = new ArrayList<>();
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 0, 0);
        for (int i = 0; i < n; i++) {
            list.add(step(base.plusHours(i * stepHours), tradeType, false, 0));
        }
        return list;
    }

    /** 首尾跨度固定为 spanHours 的 4 步路径 */
    private static List<PathRiskScorer.StepInfo> spanSteps(long spanHours) {
        return spanSteps(spanHours, 4);
    }

    private static List<PathRiskScorer.StepInfo> spanSteps(long spanHours, int n) {
        List<PathRiskScorer.StepInfo> list = new ArrayList<>();
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 0, 0);
        for (int i = 0; i < n; i++) {
            long hours = n <= 1 ? 0 : Math.round(spanHours * (double) i / (n - 1));
            list.add(step(base.plusHours(hours), "转账", false, 0));
        }
        return list;
    }

    private static List<PathRiskScorer.StepInfo> mergedSteps(int mergedCount) {
        List<PathRiskScorer.StepInfo> list = new ArrayList<>();
        list.add(step(LocalDateTime.of(2026, 1, 1, 0, 0), "转账", true, mergedCount));
        return list;
    }
}
