package com.bankflow.analysis.result;

import java.math.BigDecimal;

/**
 * 单人收支总量口径：由 StatisticsCalculator 一次算出，用于 Store 回填与按人快照构建，
 * 避免两边各读一遍字段导致口径漂移。
 */
public final class Totals {

    public final BigDecimal totalIncome;
    public final BigDecimal totalExpense;
    public final BigDecimal totalAmount;
    public final int transactionCount;
    public final BigDecimal originalTotalAmount;
    public final int originalTransactionCount;

    public Totals(BigDecimal totalIncome, BigDecimal totalExpense, BigDecimal totalAmount,
                  int transactionCount, BigDecimal originalTotalAmount, int originalTransactionCount) {
        this.totalIncome = totalIncome;
        this.totalExpense = totalExpense;
        this.totalAmount = totalAmount;
        this.transactionCount = transactionCount;
        this.originalTotalAmount = originalTotalAmount;
        this.originalTransactionCount = originalTransactionCount;
    }
}
