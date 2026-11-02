package com.bankflow.util;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;

/**
 * 金额格式化统一入口（第 0 期 0-5）。
 * 消除散落在各页签/评分器里的重复实现；null 输入一律返回 "—"。
 * 各 UI 私有 formatAmount 在第 1 期起逐步迁移到本类。
 */
public final class Formats {

    private static final BigDecimal WAN = new BigDecimal("10000");
    private static final BigDecimal YI = new BigDecimal("100000000");
    private static final double WAN_DOUBLE = 10000.0;
    private static final DecimalFormat INT_DF = new DecimalFormat("#,###");

    private Formats() {
    }

    /** 元，2 位小数，带千分位；null 返回 "—" */
    public static String money(BigDecimal amount) {
        if (amount == null) return "—";
        return amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /** 同 {@link #money(BigDecimal)} */
    public static String moneyYuan(BigDecimal amount) {
        return money(amount);
    }

    /** 万元，2 位小数；null 返回 "—" */
    public static String moneyWan(BigDecimal amount) {
        if (amount == null) return "—";
        return amount.divide(WAN, 2, RoundingMode.HALF_UP).toPlainString();
    }

    /** 带 +/- 前缀的元金额；null 返回 "—" */
    public static String signedMoney(BigDecimal amount) {
        if (amount == null) return "—";
        String sign = amount.signum() > 0 ? "+" : "";
        return sign + money(amount);
    }

    /** 自适应万/亿单位（原 TabUIHelper.formatAmount 行为，含 ¥ 前缀）；null 返回 "0" */
    public static String moneyAuto(BigDecimal amount) {
        if (amount == null) return "0";
        double yi = amount.abs().divide(YI).doubleValue();
        if (yi >= 1) {
            return String.format("¥%.2f亿", amount.divide(YI, 2, RoundingMode.HALF_UP).doubleValue());
        }
        double wan = amount.abs().divide(WAN).doubleValue();
        if (wan >= 1) {
            return String.format("¥%.2f万", amount.divide(WAN, 2, RoundingMode.HALF_UP).doubleValue());
        }
        return "¥" + INT_DF.format(amount);
    }

    /**
     * 万元/元自适应：绝对值 ≥ 1 万时用 "X.XX万"，否则原始纯数字；
     * null 返回 ""（原 FundFlowAnalyzer / PathRiskScorer 私有实现行为，输出逐字符一致）。
     */
    public static String moneyWanOrPlain(BigDecimal amount) {
        if (amount == null) return "";
        double value = amount.doubleValue();
        if (value >= WAN_DOUBLE) {
            return String.format("%.2f万", value / WAN_DOUBLE);
        }
        return amount.toPlainString();
    }

    /** 万元显示（原 TabUIHelper.formatAmountForDisplay 行为）；null 返回 "0万" */
    public static String moneyForDisplay(BigDecimal amount) {
        if (amount == null) return "0万";
        double value = amount.doubleValue();
        if (value >= WAN_DOUBLE) {
            return String.format("%.2f万", value / WAN_DOUBLE);
        }
        return String.format("%.2f元", value);
    }
}
