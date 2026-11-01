package com.bankflow.util;

import com.bankflow.model.TransactionRecord;

import java.math.BigDecimal;

/**
 * 流水方向与现金交易的统一判定口径。
 * <p>
 * 各分析组件统一调用这里，避免各自维护关键字集合导致口径漂移。
 */
public final class TransactionClassifier {

    private TransactionClassifier() {}

    /** 借贷标志（优先使用预处理清洗后的字段） */
    public static String debitCreditOf(TransactionRecord t) {
        if (t == null) return "";
        if (t.debitCreditClean != null) return t.debitCreditClean;
        return t.debitCredit != null ? t.debitCredit.trim() : "";
    }

    /** 资金流入关键词：进 / 收入 / 转入 / 贷 / 存 */
    private static final String[] INFLOW_KEYWORDS = {"进", "收入", "转入", "贷", "存"};
    /** 资金流出关键词：出 / 支出 / 转出 / 借 / 取 */
    private static final String[] OUTFLOW_KEYWORDS = {"出", "支出", "转出", "借", "取"};

    /** 资金流入：进 / 收入 / 转入 / 贷 / 存 */
    public static boolean isInflow(TransactionRecord t) {
        return isInflow(debitCreditOf(t));
    }

    /** 资金流出：出 / 支出 / 转出 / 借 / 取 */
    public static boolean isOutflow(TransactionRecord t) {
        return isOutflow(debitCreditOf(t));
    }

    /** 借贷标志文本是否表示资金流入（供纯字符串调用方复用同一口径） */
    public static boolean isInflow(String debitCredit) {
        String dc = debitCredit != null ? debitCredit.trim() : "";
        for (String kw : INFLOW_KEYWORDS) {
            if (dc.contains(kw)) return true;
        }
        return false;
    }

    /** 借贷标志文本是否表示资金流出（供纯字符串调用方复用同一口径） */
    public static boolean isOutflow(String debitCredit) {
        String dc = debitCredit != null ? debitCredit.trim() : "";
        for (String kw : OUTFLOW_KEYWORDS) {
            if (dc.contains(kw)) return true;
        }
        return false;
    }

    /** 现金交易：预处理标记 / 现金类型 / 现金标志 任一命中 */
    public static boolean isCash(TransactionRecord t) {
        if (t == null) return false;
        if (t.isCashTransaction) return true;
        if (t.cashType != null && !t.cashType.trim().isEmpty()) return true;
        String flag = t.cashFlag != null ? t.cashFlag.trim() : "";
        return flag.contains("现金") || flag.contains("是");
    }

    /** 交易金额绝对值（优先使用预处理字段） */
    public static BigDecimal amountAbs(TransactionRecord t) {
        if (t == null) return BigDecimal.ZERO;
        if (t.amountAbs != null) return t.amountAbs;
        return t.amount != null ? t.amount.abs() : BigDecimal.ZERO;
    }
}
