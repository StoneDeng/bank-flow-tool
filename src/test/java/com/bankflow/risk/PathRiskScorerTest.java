package com.bankflow.risk;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
}
