package com.bankflow.analysis;

import com.bankflow.config.AppConfig;
import com.bankflow.model.BurstPeriod;
import com.bankflow.model.CompanyRegistration;
import com.bankflow.model.TransactionRecord;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 壳指数：100 分制评估「有流水、无经营」的空壳/过账嫌疑。
 * <p>
 * 五个维度（权重写死于 {@link AppConfig}）：
 * 刚性支出覆盖（面板已按关键词统计命中类数，作为参数传入）、
 * 快进快出（爆发期 3 日配对转出率均值）、注册资本÷年流水、
 * 实收资本是否为空/0、首笔流水距成立日期。
 * 分档：≥60 高度疑似壳；30-59 关注；&lt;30 正常。
 */
public final class ShellIndexCalculator {

    private ShellIndexCalculator() {}

    public static final class Result {
        private int score;
        private String level = "正常";
        private final List<String> detailLines = new ArrayList<>();
        private boolean registrationMissing;

        public int getScore() { return score; }
        public String getLevel() { return level; }
        public List<String> getDetailLines() { return detailLines; }
        /** 未导入登记信息：资本与成立日期维度按 0 计 */
        public boolean isRegistrationMissing() { return registrationMissing; }
    }

    /**
     * @param txs           当前主体本方流水
     * @param reg           企业登记信息，可为 null
     * @param rigidHitCount 刚性支出命中类数（0-6，口径见 CompanyOperationMetrics）
     */
    public static Result calculate(List<TransactionRecord> txs, CompanyRegistration reg, int rigidHitCount) {
        Result r = new Result();
        if (txs == null) txs = new ArrayList<>();

        // 流水基础量：流入合计、首末日期
        BigDecimal inSum = BigDecimal.ZERO;
        LocalDate first = null, last = null;
        for (TransactionRecord t : txs) {
            if (t == null) continue;
            BigDecimal amt = t.getAbsoluteAmount();
            if (amt != null && "进".equals(t.getDebitCredit())) inSum = inSum.add(amt);
            if (t.getTime() != null) {
                LocalDate day = t.getTime().toLocalDate();
                if (first == null || day.isBefore(first)) first = day;
                if (last == null || day.isAfter(last)) last = day;
            }
        }

        if (reg == null) {
            r.registrationMissing = true;
            r.detailLines.add("未导入该企业登记信息，注册资本 / 实收资本 / 成立日期维度按 0 计");
        }

        // 1) 刚性支出覆盖
        int rigidScore;
        if (rigidHitCount <= 0) rigidScore = AppConfig.SHELL_RIGID_HIT_0;
        else if (rigidHitCount <= 2) rigidScore = AppConfig.SHELL_RIGID_HIT_1_2;
        else if (rigidHitCount <= 4) rigidScore = AppConfig.SHELL_RIGID_HIT_3_4;
        else rigidScore = 0;
        r.score += rigidScore;
        r.detailLines.add("刚性支出覆盖：命中 " + Math.max(0, rigidHitCount) + " / 6 类（"
                + (rigidHitCount <= 0 ? "0 类 +" + AppConfig.SHELL_RIGID_HIT_0
                : rigidHitCount <= 2 ? "1-2 类 +" + AppConfig.SHELL_RIGID_HIT_1_2
                : rigidHitCount <= 4 ? "3-4 类 +" + AppConfig.SHELL_RIGID_HIT_3_4 : "5-6 类 +0")
                + "）　+" + rigidScore);

        // 2) 快进快出：爆发期 3 日配对转出率均值（默认 50 万大额口径）
        List<BurstPeriod> periods = FundBurstAnalyzer.analyze(txs);
        int fastScore = 0;
        if (periods.isEmpty()) {
            r.detailLines.add("快进快出：未识别出资金爆发期　+0");
        } else {
            double sum = 0;
            for (BurstPeriod p : periods) sum += p.getMatchedFastOutRatio();
            double avg = sum / periods.size();
            if (avg >= AppConfig.SHELL_FASTOUT_RATIO_HIGH) fastScore = AppConfig.SHELL_FASTOUT_HIGH;
            else if (avg >= AppConfig.SHELL_FASTOUT_RATIO_MID) fastScore = AppConfig.SHELL_FASTOUT_MID;
            r.score += fastScore;
            r.detailLines.add("快进快出：" + periods.size() + " 段爆发期 3 日配对转出率均值 "
                    + Math.round(avg * 100) + "%（≥80% +" + AppConfig.SHELL_FASTOUT_HIGH
                    + "，50-80% +" + AppConfig.SHELL_FASTOUT_MID + "）　+" + fastScore);
        }

        // 3) 注册资本 ÷ 年流水（登记口径注册资本单位为万元）
        BigDecimal regCapWan = parseNumber(reg != null ? reg.getRegCapital() : null);
        int capScore = 0;
        if (regCapWan == null) {
            r.detailLines.add("注册资本÷年流水：" + (r.registrationMissing ? "无登记数据" : "注册资本缺失或不可解析") + "　+0");
        } else if (inSum.signum() <= 0 || first == null) {
            r.detailLines.add("注册资本÷年流水：无有效流入流水　+0");
        } else {
            long days = ChronoUnit.DAYS.between(first, last) + 1;
            // 不满一年按实际流入计，不做年化放大
            BigDecimal annual = days >= 365
                    ? inSum.multiply(new BigDecimal("365")).divide(new BigDecimal(days), 2, RoundingMode.HALF_UP)
                    : inSum;
            BigDecimal capYuan = regCapWan.multiply(new BigDecimal("10000"));
            double ratio = capYuan.doubleValue() / annual.doubleValue();
            if (ratio < AppConfig.SHELL_CAPITAL_RATIO_LOW) capScore = AppConfig.SHELL_CAPITAL_LOW;
            else if (ratio < AppConfig.SHELL_CAPITAL_RATIO_MID) capScore = AppConfig.SHELL_CAPITAL_MID;
            r.score += capScore;
            r.detailLines.add("注册资本÷年流水：" + fmtWan(capYuan) + " ÷ " + fmtWan(annual)
                    + " ≈ " + String.format("%.2f", ratio * 100) + "%（<1% +" + AppConfig.SHELL_CAPITAL_LOW
                    + "，1-10% +" + AppConfig.SHELL_CAPITAL_MID + "）　+" + capScore);
        }

        // 4) 实收资本：空或 0 加分
        String paidRaw = reg != null ? reg.getPaidInCapital() : null;
        BigDecimal paid = parseNumber(paidRaw);
        int paidScore = 0;
        if (paidRaw == null || paidRaw.trim().isEmpty() || (paid != null && paid.signum() == 0)) {
            paidScore = AppConfig.SHELL_PAIDIN_EMPTY;
            r.detailLines.add("实收资本：未缴或为 0　+" + paidScore);
        } else if (paid == null) {
            paidScore = AppConfig.SHELL_PAIDIN_EMPTY;
            r.detailLines.add("实收资本：文本不可解析（按未缴计）　+" + paidScore);
        } else {
            r.detailLines.add("实收资本：" + fmtWan(paid.multiply(new BigDecimal("10000"))) + "　+0");
        }
        r.score += paidScore;

        // 5) 首笔流水距成立日期
        LocalDate est = parseDate(reg != null ? reg.getEstablishDate() : null);
        int earlyScore = 0;
        if (est == null) {
            r.detailLines.add("首笔流水距成立：" + (r.registrationMissing ? "无登记数据" : "成立日期缺失或不可解析") + "　+0");
        } else if (first == null) {
            r.detailLines.add("首笔流水距成立：无流水日期　+0");
        } else {
            long gap = ChronoUnit.DAYS.between(est, first);
            if (gap <= AppConfig.SHELL_EARLY_DAYS_90) earlyScore = AppConfig.SHELL_EARLY_90;
            else if (gap <= AppConfig.SHELL_EARLY_DAYS_365) earlyScore = AppConfig.SHELL_EARLY_365;
            r.score += earlyScore;
            r.detailLines.add("首笔流水距成立：" + gap + " 天（≤90 天 +" + AppConfig.SHELL_EARLY_90
                    + "，≤1 年 +" + AppConfig.SHELL_EARLY_365 + "）　+" + earlyScore
                    + (gap < 0 ? "（流水早于成立日期，需重点核实）" : ""));
        }

        r.score = Math.min(100, r.score);
        r.level = r.score >= AppConfig.SHELL_LEVEL_HIGH ? "高度疑似壳"
                : r.score >= AppConfig.SHELL_LEVEL_WATCH ? "关注" : "正常";
        r.detailLines.add("分档口径：≥" + AppConfig.SHELL_LEVEL_HIGH + " 高度疑似壳；"
                + AppConfig.SHELL_LEVEL_WATCH + "-" + (AppConfig.SHELL_LEVEL_HIGH - 1) + " 关注；<"
                + AppConfig.SHELL_LEVEL_WATCH + " 正常");
        return r;
    }

    /** 解析注册资本/实收资本文本（如 "1000.000000"、"1,000 万元"），返回数值（万元），无法解析返回 null */
    private static BigDecimal parseNumber(String raw) {
        if (raw == null) return null;
        String s = raw.trim().replace(",", "").replaceAll("[^0-9.\\-]", "");
        if (s.isEmpty() || "-".equals(s) || ".".equals(s)) return null;
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 容错解析成立日期：yyyy-MM-dd（主要口径）/ yyyy/M/d / yyyy年M月d日 / yyyyMMdd */
    public static LocalDate parseDate(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        if (s.length() >= 10 && s.substring(0, 10).matches("\\d{4}-\\d{2}-\\d{2}")) {
            s = s.substring(0, 10);
        }
        String[][] patterns = {
                {"-", "^\\d{4}-\\d{1,2}-\\d{1,2}$"},
                {"/", "^\\d{4}/\\d{1,2}/\\d{1,2}$"},
        };
        try {
            for (String[] p : patterns) {
                if (s.matches(p[1])) {
                    String[] parts = s.split(p[0].equals("-") ? "-" : "/");
                    return LocalDate.of(Integer.parseInt(parts[0]),
                            Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
                }
            }
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("^(\\d{4})年(\\d{1,2})月(\\d{1,2})日$").matcher(s);
            if (m.matches()) {
                return LocalDate.of(Integer.parseInt(m.group(1)),
                        Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
            }
            if (s.matches("^\\d{8}$")) {
                return LocalDate.of(Integer.parseInt(s.substring(0, 4)),
                        Integer.parseInt(s.substring(4, 6)), Integer.parseInt(s.substring(6, 8)));
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    private static String fmtWan(BigDecimal yuan) {
        if (yuan == null) return "—";
        BigDecimal abs = yuan.abs();
        if (abs.compareTo(new BigDecimal("100000000")) >= 0) {
            return yuan.divide(new BigDecimal("100000000"), 2, RoundingMode.HALF_UP)
                    .stripTrailingZeros().toPlainString() + " 亿";
        }
        if (abs.compareTo(new BigDecimal("10000")) >= 0) {
            return yuan.divide(new BigDecimal("10000"), 2, RoundingMode.HALF_UP)
                    .stripTrailingZeros().toPlainString() + " 万";
        }
        return yuan.setScale(0, RoundingMode.HALF_UP).toPlainString() + " 元";
    }
}
