package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;

import java.math.BigDecimal;
import java.util.List;

/**
 * 收入申报倍数：申报覆盖年份内，扣除工资代发、理财申赎、本人账户互转、保险后的
 * 其他流入 ÷ 同期申报收入。倍数越高风险越高；没有申报数据时计 0 分。
 */
public class IncomeDeclarationEvaluator extends ResultDrivenEvaluator {

    private static final double TIER_LOW = 1.5;
    private static final double TIER_MEDIUM = 2.0;
    private static final double TIER_HIGH = 3.0;
    private static final double TIER_EXTREME = 5.0;

    private static final int SCORE_LOW = 4;
    private static final int SCORE_MEDIUM = 7;
    private static final int SCORE_HIGH = 10;
    private static final int SCORE_EXTREME = 13;

    public IncomeDeclarationEvaluator() {
        super("收入申报倍数",
                ConfigUtils.getRiskEvaluatorWeight(AppConfig.RISK_EVAL_INCOME_DECLARATION,
                        AppConfig.RISK_EVAL_INCOME_DECLARATION_DEFAULT));
    }

    @Override
    public RiskFactorResult evaluate(AnalysisStatistics statistics) {
        BigDecimal otherInflow = statistics.getPeriodOtherInflow();
        BigDecimal taxIncome = statistics.getPeriodTaxIncome();
        double multiple = statistics.getIncomeMultiple();

        if (!statistics.isHasTaxData() || taxIncome == null || taxIncome.signum() <= 0 || multiple < 0) {
            return new RiskFactorResult(name, 0,
                    "未导入个税申报数据，无法与申报收入对比，本项计 0 分（不因缺少数据而得分）。");
        }

        if (otherInflow == null || otherInflow.signum() <= 0) {
            return new RiskFactorResult(name, 0,
                    "申报覆盖年份内没有申报之外的其他流入，不需要与申报收入对比，未达到关注门槛，本项计 0 分。");
        }

        List<AnalysisStatistics.IncomeYear> years = statistics.getIncomeYears();
        String range = yearRange(years);

        // 分子、分母、倍数、差额：一句话说清在比什么
        BigDecimal excess = otherInflow.subtract(taxIncome);
        StringBuilder base = new StringBuilder();
        base.append(range).append("合计，工资代发、理财赎回、本人账户互转和保险理赔以外的其他流入")
                .append(formatAmount(otherInflow)).append("元，同期申报的个人所得税收入")
                .append(formatAmount(taxIncome)).append("元，前者是后者的")
                .append(String.format("%.2f", multiple)).append(" 倍");
        if (excess.signum() > 0) {
            base.append("，多出").append(formatAmount(excess)).append("元");
        } else if (excess.signum() < 0) {
            base.append("，申报收入反而多出").append(formatAmount(excess.abs())).append("元");
        }

        String trend = yearTrendText(years);
        // 参照物：正常工薪收入扣掉工资、理财和互转后，应与申报收入大体相当
        String compare = "个税申报是收入的第一道账，正常工薪和经营所得都在里面；扣掉工资、理财赎回、本人账户互转和保险理赔后，银行进账应该和申报收入大体相当。";

        int score;
        String band;
        if (multiple >= TIER_EXTREME) {
            score = SCORE_EXTREME;
            band = "多出来的钱没有对应的申报记录，收入与申报严重不符，属于最严重一档。";
        } else if (multiple >= TIER_HIGH) {
            score = SCORE_HIGH;
            band = "多出来的钱没有对应的申报记录，收入与申报明显对不上，属于较高一档。";
        } else if (multiple >= TIER_MEDIUM) {
            score = SCORE_MEDIUM;
            band = "多出来的钱已经超出工资和理财往来的解释范围，属于中等一档。";
        } else if (multiple >= TIER_LOW) {
            score = SCORE_LOW;
            band = "多出来的钱还不多，但已经值得核实，属于较轻一档。";
        } else {
            return new RiskFactorResult(name, 0,
                    base + (trend.isEmpty() ? "。" : "。" + trend + "。")
                            + "倍数不到 1.5 倍，银行进账和申报收入大体相当，未达到关注门槛。");
        }

        String desc = base + (trend.isEmpty() ? "。" : "。" + trend + "。") + compare + band;
        return new RiskFactorResult(name, score, desc, (int) Math.min(multiple, 99));
    }

    private static String yearRange(List<AnalysisStatistics.IncomeYear> years) {
        if (years == null || years.isEmpty()) {
            return "申报覆盖年份";
        }
        int start = years.get(0).getYear();
        int end = years.get(years.size() - 1).getYear();
        return start == end ? start + " 年" : start + "–" + end + " 年";
    }

    /** 逐年高低：只列年份，不把 8 个数字堆在句子里 */
    private static String yearTrendText(List<AnalysisStatistics.IncomeYear> years) {
        if (years == null || years.isEmpty()) {
            return "";
        }
        StringBuilder up = new StringBuilder();
        StringBuilder down = new StringBuilder();
        StringBuilder flat = new StringBuilder();
        for (AnalysisStatistics.IncomeYear row : years) {
            int sign = row.getDiff().signum();
            if (sign > 0) {
                appendYear(up, row.getYear());
            } else if (sign < 0) {
                appendYear(down, row.getYear());
            } else {
                appendYear(flat, row.getYear());
            }
        }
        StringBuilder sb = new StringBuilder("分年度看，");
        boolean first = true;
        if (up.length() > 0) {
            sb.append(up).append(" 年高于申报");
            first = false;
        }
        if (down.length() > 0) {
            sb.append(first ? "" : "，").append(down).append(" 年低于申报");
            first = false;
        }
        if (flat.length() > 0) {
            sb.append(first ? "" : "，").append(flat).append(" 年与申报持平");
        }
        return sb.toString();
    }

    private static void appendYear(StringBuilder sb, int year) {
        if (sb.length() > 0) {
            sb.append("、");
        }
        sb.append(year);
    }
}
