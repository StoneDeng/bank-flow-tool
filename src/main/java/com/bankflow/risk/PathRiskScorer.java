package com.bankflow.risk;

import com.bankflow.util.BankFlowLogger;
import com.bankflow.config.ConfigUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 路径风险统一评分器
 * 
 * 将原 FundFlowAnalyzer.evaluatePathRisk() 的硬编码逻辑提取为独立组件：
 * - 阈值从 application.properties 的 risk.path.* 读取，支持运行时调整
 * - 评分归一化到 0-100，与 RiskLevel.fromScore() 使用统一等级判定
 * - FundFlowAnalyzer 和 FundFlowResultEvaluator 共享同一评分标准
 */
public final class PathRiskScorer {

    private static final BankFlowLogger logger = BankFlowLogger.getLogger(PathRiskScorer.class);

    // ====== 可配置阈值（从 application.properties 的 risk.path.* 读取，带默认值）======
    
    // 路径长度阈值
    private static final int PATH_DEPTH_LONG;      // 默认 5
    private static final int PATH_DEPTH_MEDIUM;     // 默认 3
    private static final int SCORE_DEPTH_LONG;      // 默认 15
    private static final int SCORE_DEPTH_MEDIUM;    // 默认 8

    // 金额阈值（元）
    private static final double AMOUNT_HIGH;        // 默认 1000000 (100万)
    private static final double AMOUNT_MEDIUM;      // 默认 500000 (50万)
    private static final double AMOUNT_LOW;         // 默认 100000 (10万)
    private static final int SCORE_AMOUNT_HIGH;    // 默认 35
    private static final int SCORE_AMOUNT_MEDIUM;  // 默认 20
    private static final int SCORE_AMOUNT_LOW;     // 默认 10

    // 快速流转阈值
    private static final int FAST_HOURS;            // 默认 24
    private static final int FAST_STEPS;            // 默认 4
    private static final int MODERATE_HOURS;        // 默认 72
    private static final int SCORE_FAST;            // 默认 18
    private static final int SCORE_MODERATE;        // 默认 10

    // 合并交易阈值
    private static final int MERGED_HIGH;           // 默认 5
    private static final int MERGED_MEDIUM;         // 默认 3
    private static final int SCORE_MERGED_HIGH;    // 默认 15
    private static final int SCORE_MERGED_MEDIUM;  // 默认 8

    // 固定分值
    private static final int SCORE_CIRCULAR;        // 默认 5
    private static final int SCORE_CASH;            // 默认 12
    private static final int SCORE_INVESTMENT;      // 默认 6

    // 路径风险专属等级阈值（不归一化到 RiskLevel.fromScore，因为路径评分分布与整体风险评估不同）
    private static int PATH_HIGH_THRESHOLD;       // 默认 30分=高风险
    private static int PATH_MEDIUM_THRESHOLD;     // 默认 15分=中风险
    private static int PATH_CRITICAL_THRESHOLD;   // 默认 45分=严重风险

    static {
        // 从配置加载，读不到则用默认值
        PATH_DEPTH_LONG = getInt("risk.path.depth.long", 5);
        PATH_DEPTH_MEDIUM = getInt("risk.path.depth.medium", 3);
        SCORE_DEPTH_LONG = getInt("risk.path.score.depth.long", 15);
        SCORE_DEPTH_MEDIUM = getInt("risk.path.score.depth.medium", 8);

        AMOUNT_HIGH = getDouble("risk.path.amount.high", 1000000);
        AMOUNT_MEDIUM = getDouble("risk.path.amount.medium", 500000);
        AMOUNT_LOW = getDouble("risk.path.amount.low", 100000);
        SCORE_AMOUNT_HIGH = getInt("risk.path.score.amount.high", 35);
        SCORE_AMOUNT_MEDIUM = getInt("risk.path.score.amount.medium", 20);
        SCORE_AMOUNT_LOW = getInt("risk.path.score.amount.low", 10);

        FAST_HOURS = getInt("risk.path.fast.hours", 24);
        FAST_STEPS = getInt("risk.path.fast.steps", 4);
        MODERATE_HOURS = getInt("risk.path.moderate.hours", 72);
        SCORE_FAST = getInt("risk.path.score.fast", 18);
        SCORE_MODERATE = getInt("risk.path.score.moderate", 10);

        MERGED_HIGH = getInt("risk.path.merged.high", 5);
        MERGED_MEDIUM = getInt("risk.path.merged.medium", 3);
        SCORE_MERGED_HIGH = getInt("risk.path.score.merged.high", 15);
        SCORE_MERGED_MEDIUM = getInt("risk.path.score.merged.medium", 8);

        SCORE_CIRCULAR = getInt("risk.path.score.circular", 5);
        SCORE_CASH = getInt("risk.path.score.cash", 12);
        SCORE_INVESTMENT = getInt("risk.path.score.investment", 6);

        PATH_HIGH_THRESHOLD = getInt("risk.path.threshold.high", 30);
        PATH_MEDIUM_THRESHOLD = getInt("risk.path.threshold.medium", 15);
        PATH_CRITICAL_THRESHOLD = getInt("risk.path.threshold.critical", 45);

        logger.info("PathRiskScorer 配置加载完成, 阈值: HIGH=" + PATH_HIGH_THRESHOLD + ", MEDIUM=" + PATH_MEDIUM_THRESHOLD + ", CRITICAL=" + PATH_CRITICAL_THRESHOLD);
    }

    private PathRiskScorer() {}

    /**
     * 对单条资金路径评分
     * 
     * @param path 资金路径（需包含 steps、totalAmount、isCircular 等信息）
     * @return 评分结果（0-100），包含分数、等级、原因
     */
    public static PathRiskResult score(PathRiskInput path) {
        List<? extends StepInfo> steps = path.getSteps();
        if (steps == null || steps.isEmpty()) {
            return new PathRiskResult(0, RiskLevel.LOW, "");
        }

        int rawScore = 0;
        StringBuilder reasons = new StringBuilder();

        // 1. 路径长度
        int depth = steps.size();
        if (depth >= PATH_DEPTH_LONG) {
            rawScore += SCORE_DEPTH_LONG;
            reasons.append("路径过长(").append(depth).append("层)");
        } else if (depth >= PATH_DEPTH_MEDIUM) {
            rawScore += SCORE_DEPTH_MEDIUM;
            reasons.append("路径较长(").append(depth).append("层)");
        }

        // 2. 金额
        BigDecimal totalAmount = path.getTotalAmount();
        if (totalAmount != null) {
            double amount = totalAmount.doubleValue();
            if (amount >= AMOUNT_HIGH) {
                rawScore += SCORE_AMOUNT_HIGH;
                appendReason(reasons, "大额交易(" + formatAmount(totalAmount) + ")");
            } else if (amount >= AMOUNT_MEDIUM) {
                rawScore += SCORE_AMOUNT_MEDIUM;
                appendReason(reasons, "较大金额(" + formatAmount(totalAmount) + ")");
            } else if (amount >= AMOUNT_LOW) {
                rawScore += SCORE_AMOUNT_LOW;
                appendReason(reasons, "中等金额(" + formatAmount(totalAmount) + ")");
            }
        }

        // 3. 循环路径
        if (path.isCircular()) {
            rawScore += SCORE_CIRCULAR;
            appendReason(reasons, "资金回流（循环路径）");
        }

        // 4. 快速流转
        if (steps.size() >= 2) {
            LocalDateTime firstTime = steps.get(0).getTime();
            LocalDateTime lastTime = steps.get(steps.size() - 1).getTime();
            if (firstTime != null && lastTime != null) {
                long hoursBetween = java.time.Duration.between(firstTime, lastTime).toHours();
                if (hoursBetween <= FAST_HOURS && steps.size() >= FAST_STEPS) {
                    rawScore += SCORE_FAST;
                    appendReason(reasons, "快速流转(" + hoursBetween + "小时内" + steps.size() + "次交易)");
                } else if (hoursBetween <= MODERATE_HOURS && steps.size() >= FAST_STEPS) {
                    rawScore += SCORE_MODERATE;
                    appendReason(reasons, "较快流转(" + hoursBetween + "小时内" + steps.size() + "次交易)");
                }
            }
        }

        // 5. 合并交易
        int mergedCount = 0;
        for (StepInfo t : steps) {
            if (t.isMerged() && t.getMergedCount() >= MERGED_MEDIUM) {
                mergedCount += t.getMergedCount();
            }
        }
        if (mergedCount >= MERGED_HIGH) {
            rawScore += SCORE_MERGED_HIGH;
            appendReason(reasons, "合并交易(" + mergedCount + "笔)");
        } else if (mergedCount >= MERGED_MEDIUM) {
            rawScore += SCORE_MERGED_MEDIUM;
            appendReason(reasons, "多笔交易(" + mergedCount + "笔)");
        }

        // 6. 现金交易
        boolean hasCash = false;
        for (StepInfo t : steps) {
            String tt = t.getTradeType();
            if (tt != null) {
                String lower = tt.toLowerCase();
                if (lower.contains("现金") || lower.contains("取现") || lower.contains("存现") ||
                    lower.contains("cash") || lower.contains("atm")) {
                    hasCash = true;
                    break;
                }
            }
        }
        if (hasCash) {
            rawScore += SCORE_CASH;
            appendReason(reasons, "涉及现金交易");
        }

        // 7. 投资理财关键词
        boolean hasInvestment = false;
        for (StepInfo t : steps) {
            String tt = t.getTradeType();
            if (tt != null) {
                String lower = tt.toLowerCase();
                if (lower.contains("投资") || lower.contains("理财") || lower.contains("证券") ||
                    lower.contains("保险") || lower.contains("基金") || lower.contains("股票")) {
                    hasInvestment = true;
                    break;
                }
            }
        }
        if (hasInvestment) {
            rawScore += SCORE_INVESTMENT;
            appendReason(reasons, "涉及投资理财");
        }

        // 使用路径风险专属阈值判定等级（不归一化，直接用原始分）
        RiskLevel level;
        if (rawScore >= PATH_CRITICAL_THRESHOLD) {
            level = RiskLevel.CRITICAL;
        } else if (rawScore >= PATH_HIGH_THRESHOLD) {
            level = RiskLevel.HIGH;
        } else if (rawScore >= PATH_MEDIUM_THRESHOLD) {
            level = RiskLevel.MEDIUM;
        } else {
            level = RiskLevel.LOW;
        }

        return new PathRiskResult(rawScore, level, reasons.toString());
    }

    // ====== 内部工具 ======

    private static void appendReason(StringBuilder sb, String reason) {
        if (sb.length() > 0) sb.append("；");
        sb.append(reason);
    }

    private static String formatAmount(BigDecimal amount) {
        if (amount == null) return "";
        double value = amount.doubleValue();
        if (value >= 10000) {
            return String.format("%.2f万", value / 10000);
        }
        return amount.toPlainString();
    }

    private static int getInt(String key, int defaultValue) {
        String val = ConfigUtils.getProperty(key);
        if (val == null) return defaultValue;
        try {
            return Integer.parseInt(val.trim());
        } catch (NumberFormatException e) {
            logger.warn("配置项 " + key + " 格式错误，使用默认值: " + defaultValue);
            return defaultValue;
        }
    }

    private static double getDouble(String key, double defaultValue) {
        String val = ConfigUtils.getProperty(key);
        if (val == null) return defaultValue;
        try {
            return Double.parseDouble(val.trim());
        } catch (NumberFormatException e) {
            logger.warn("配置项 " + key + " 格式错误，使用默认值: " + defaultValue);
            return defaultValue;
        }
    }

    // ====== 接口定义（解耦 FundFlowAnalyzer 内部类型）======

    /**
     * 路径输入接口 — FundPath 实现此接口即可评分
     */
    public interface PathRiskInput {
        List<? extends StepInfo> getSteps();
        BigDecimal getTotalAmount();
        boolean isCircular();
    }

    /**
     * 步骤信息接口 — Transaction 实现此接口即可
     */
    public interface StepInfo {
        LocalDateTime getTime();
        String getTradeType();
        boolean isMerged();
        int getMergedCount();
    }

    /**
     * 评分结果
     */
    public static class PathRiskResult {
        private final int score;
        private final RiskLevel level;
        private final String reasons;

        public PathRiskResult(int score, RiskLevel level, String reasons) {
            this.score = score;
            this.level = level;
            this.reasons = reasons;
        }

        public int getScore() { return score; }
        public RiskLevel getLevel() { return level; }
        public String getReasons() { return reasons; }
    }
}
