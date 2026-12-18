package com.bankflow.analysis.result;

import com.bankflow.analysis.AccountProfileService;
import com.bankflow.model.IncomeExpenseResult;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 单人收支明细口径：收支来源图、对手方统计、账户画像与主体集中度。
 * 由统计计算一次产出，Store 回填与按人快照共用同一份结果。
 */
public final class IncomeExpenseBundle {

    public final Map<String, BigDecimal> expenseMap;
    public final Map<String, IncomeExpenseResult.CounterpartyStats> incomeStatsMap;
    public final Map<String, IncomeExpenseResult.CounterpartyStats> expenseStatsMap;
    public final List<List<String>> accountProfileSheet;
    public final AccountProfileService.SubjectConcentration concentration;

    public IncomeExpenseBundle(Map<String, BigDecimal> expenseMap,
                               Map<String, IncomeExpenseResult.CounterpartyStats> incomeStatsMap,
                               Map<String, IncomeExpenseResult.CounterpartyStats> expenseStatsMap,
                               List<List<String>> accountProfileSheet,
                               AccountProfileService.SubjectConcentration concentration) {
        this.expenseMap = expenseMap;
        this.incomeStatsMap = incomeStatsMap;
        this.expenseStatsMap = expenseStatsMap;
        this.accountProfileSheet = accountProfileSheet;
        this.concentration = concentration;
    }
}
