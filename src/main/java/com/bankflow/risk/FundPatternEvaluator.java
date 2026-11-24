package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;
import com.bankflow.model.BurstPeriod;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 资金形态异常：取各资金爆发期内已算好的 0-1 比例，
 * 综合快出率、三日转出率、整万金额与进账集中度，不依赖绝对金额。
 * 回流已删除（理财赎回、朋友周转、本人互转居多，噪音大于信号）。
 */
public class FundPatternEvaluator extends ResultDrivenEvaluator {

    private static final double TIER_LOW = 0.25;
    private static final double TIER_MEDIUM = 0.45;
    private static final double TIER_HIGH = 0.60;
    private static final double TIER_EXTREME = 0.75;

    private static final int SCORE_LOW = 5;
    private static final int SCORE_MEDIUM = 9;
    private static final int SCORE_HIGH = 12;
    private static final int SCORE_EXTREME = 16;

    /** 回流删除后，按原相对重要性等比放大：0.35/0.20/0.15/0.10 ÷ 0.80 */
    private static final double W_MATCHED = 0.45;
    private static final double W_FAST_OUT_3D = 0.25;
    private static final double W_ROUND = 0.18;
    private static final double W_HHI = 0.12;

    public FundPatternEvaluator() {
        super("资金形态异常",
                ConfigUtils.getRiskEvaluatorWeight(AppConfig.RISK_EVAL_FUND_PATTERN,
                        AppConfig.RISK_EVAL_FUND_PATTERN_DEFAULT));
    }

    @Override
    public RiskFactorResult evaluate(AnalysisStatistics statistics) {
        if (statistics.getBurstPeriodCount() <= 0) {
            return new RiskFactorResult(name, 0,
                    "未识别出资金爆发期（个人流水未形成大额集中进出区间），资金形态无法判断");
        }

        double matched = statistics.getBurstMatchedFastOutRatio();
        double fastOut3 = statistics.getBurstFastOut3DayRatio();
        double round = statistics.getBurstRoundAmountRatio();
        double hhi = statistics.getBurstTopInflowHhi();

        double composite = W_MATCHED * matched + W_FAST_OUT_3D * fastOut3
                + W_ROUND * round + W_HHI * hhi;

        String base = statistics.getBurstPeriodCount() + " 个资金集中爆发的时段里，钱到账当天就转走的占"
                + percent(matched) + "，三天内转走的占" + percent(fastOut3)
                + "，整万整万的金额占" + percent(round) + "；" + inflowSourceText(hhi) + "。";
        String burstYears = burstYearText(statistics);

        int score;
        String band;
        if (composite >= TIER_EXTREME) {
            score = SCORE_EXTREME;
            band = "正常账户的钱到账后会留在账上还贷、缴费、过日子，不会当天整笔转走；钱进来就原样出去，更像拿账户当过账通道，属于最严重一档。";
        } else if (composite >= TIER_HIGH) {
            score = SCORE_HIGH;
            band = "正常账户的钱到账后会在账上停留一段时间；这里快进快出的痕迹很清楚，不像正常过日子用钱，属于较高一档。";
        } else if (composite >= TIER_MEDIUM) {
            score = SCORE_MEDIUM;
            band = "正常账户多少会有一些钱留在账上；这里已经能看到快进快出的痕迹，属于中等一档。";
        } else if (composite >= TIER_LOW) {
            score = SCORE_LOW;
            band = "钱大多还是会在账上停留，只有少量当天转出，属于较轻一档。";
        } else {
            return new RiskFactorResult(name, 0,
                    base + burstYears + "正常账户的钱到账后会在账上停留，用来还贷、缴费和日常开销，这些特征程度很轻，未达到关注门槛。");
        }

        return new RiskFactorResult(name, score, base + burstYears + band,
                statistics.getBurstPeriodCount());
    }

    /** 点名爆发集中的年份：按爆发期起始年归并，取区间内转入最大的前三年，只读已有结果 */
    private String burstYearText(AnalysisStatistics statistics) {
        List<BurstPeriod> periods = statistics.getBurstPeriods();
        if (periods == null || periods.isEmpty()) return "";

        Map<Integer, BigDecimal> inflowByYear = new TreeMap<>();
        Map<Integer, Integer> countByYear = new TreeMap<>();
        for (BurstPeriod period : periods) {
            if (period == null || period.getStart() == null) continue;
            int year = period.getStart().getYear();
            inflowByYear.merge(year, period.getInflowTotal() != null
                    ? period.getInflowTotal() : BigDecimal.ZERO, BigDecimal::add);
            int count = period.getLargeCount() > 0 ? period.getLargeCount() : period.getTransactionCount();
            countByYear.merge(year, Math.max(1, count), Integer::sum);
        }
        if (inflowByYear.isEmpty()) return "";

        List<Integer> years = new ArrayList<>(inflowByYear.keySet());
        years.sort((a, b) -> inflowByYear.get(b).compareTo(inflowByYear.get(a)));
        List<String> items = new ArrayList<>();
        for (int i = 0; i < Math.min(3, years.size()); i++) {
            int year = years.get(i);
            items.add(year + " 年（区间内转入 " + formatAmount(inflowByYear.get(year))
                    + "元、" + countByYear.get(year) + " 笔）");
        }
        return "爆发集中在" + String.join("、", items) + "。";
    }

    /** 把进账集中度翻译成“钱主要来自几个人”的直观说法 */
    private static String inflowSourceText(double hhi) {
        if (hhi >= 0.80) {
            return "每个时段几乎只有一个人在往里打钱";
        }
        if (hhi >= 0.50) {
            return "每个时段的进账集中在一两个人身上";
        }
        return "每个时段的进账来源比较分散";
    }

    private static String percent(double ratio) {
        return String.format("%.1f%%", ratio * 100);
    }
}
