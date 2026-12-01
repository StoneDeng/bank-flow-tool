package com.bankflow.risk.concern;

import com.bankflow.model.BurstPeriod;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class DefaultConcernRules {
    private static final BigDecimal FIFTY_WAN = new BigDecimal("500000");
    private static final BigDecimal ONE_MILLION = new BigDecimal("1000000");
    private static final BigDecimal THREE_MILLION = new BigDecimal("3000000");
    private static final BigDecimal SHARE_30 = new BigDecimal("0.30");
    private static final BigDecimal SHARE_70 = new BigDecimal("0.70");
    private static final BigDecimal SHARE_50 = new BigDecimal("0.50");
    private static final BigDecimal SPLIT_DENSITY = new BigDecimal("0.006");
    private static final BigDecimal NIGHT_COUNT_RATIO = new BigDecimal("0.025");
    private static final BigDecimal FAST_OUT_DAY = new BigDecimal("0.60");
    private static final BigDecimal FAST_OUT_3_DAY = new BigDecimal("0.75");
    private static final BigDecimal ASSET_INCOME_RATIO = new BigDecimal("5.0");

    private DefaultConcernRules() {
    }

    public static List<ConcernRule> defaults() {
        return Arrays.<ConcernRule>asList(
                new A1Rule(), new A2Rule(), new A3Rule(), new A4Rule(),
                new B1Rule(), new B2Rule(), new B3Rule());
    }

    private static ConcernItem unknown(ConcernItem item, String reason) {
        return item.status(ConcernStatus.UNKNOWN)
                .dataStatus(ConcernDataStatus.MISSING)
                .unknownReason(reason);
    }

    private static ConcernItem notHit(ConcernItem item) {
        return item.status(ConcernStatus.NOT_HIT)
                .dataStatus(ConcernDataStatus.COMPLETE);
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static String amount(BigDecimal value) {
        return nz(value).toPlainString();
    }

    private static String percent(BigDecimal ratio) {
        return nz(ratio).multiply(new BigDecimal("100"))
                .setScale(2, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    /** 卡片统一万元口径，保留两位小数 */
    private static String wan(BigDecimal value) {
        return nz(value).movePointLeft(4).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static EvidenceRef evidence(EvidenceType type, String label, String person,
                                        String sourceKey, String filterKey, Object filterValue) {
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put(filterKey, filterValue);
        return new EvidenceRef(type, label, filters, Collections.<Integer>emptyList(), person, sourceKey);
    }

    private static EvidenceRef evidence(EvidenceType type, String label, String person,
                                        String sourceKey, Map<String, Object> filters) {
        return new EvidenceRef(type, label, filters, Collections.<Integer>emptyList(), person, sourceKey);
    }

    private static final class A1Rule implements ConcernRule {
        public String getId() { return "A1"; }
        public String getName() { return "年度负结余（缺口）"; }
        public ConcernLevel getLevel() { return ConcernLevel.KEY; }
        public int getDisplayOrder() { return 1; }

        public ConcernItem evaluate(ConcernMetrics m, ConcernContext c) {
            ConcernItem item = new ConcernItem(getId(), getName(), getLevel(), getDisplayOrder())
                    .triggerCondition("相邻两年负结余（缺口）合计 ≥ 该两年收入类净额合计 30%；"
                            + "或单年负结余（缺口）≥100 万元且 ≥当年收入类净额 70%")
                    .basisNote("GAP_V4：年度结余 = 收入类净额 − 消费类净支出 − 理财类净投入；"
                            + "结余为负的年份取绝对值作为缺口；贷款类（放款/本金/利息）、资金往来、待核实单列参考，不进缺口；"
                            + "判定分母为收入类净额（相邻两年用该两年合计、单年用当年），申报收入仅作卡片对照，不参与任何判定；"
                            + "金额单位统一为万元（与收支缺口页签一致）");
            // 只有年度结余序列本身为空才「无法判断」；申报收入缺失不影响判定
            if (m.positiveGapYears == null
                    || (m.positiveGapYears.isEmpty() && m.yearlyBalanceCount <= 0)) {
                return unknown(item, "年度结余序列为空（缺口无数据），无法判断");
            }
            List<ConcernMetrics.PositiveGapYear> years = new ArrayList<>(m.positiveGapYears);
            years.sort(Comparator.comparingInt(row -> row.year));

            // 相邻两年：缺口合计 ≥ 该两年收入类净额合计 30%
            boolean adjacentHit = false;
            for (int i = 1; i < years.size(); i++) {
                ConcernMetrics.PositiveGapYear previous = years.get(i - 1);
                ConcernMetrics.PositiveGapYear current = years.get(i);
                if (current.year != previous.year + 1) continue;
                if (previous.gap.signum() <= 0 || current.gap.signum() <= 0) continue;
                BigDecimal base = nz(previous.incomeNet).add(nz(current.incomeNet));
                if (base.signum() <= 0) continue;
                BigDecimal total = previous.gap.add(current.gap);
                if (total.compareTo(base.multiply(SHARE_30)) >= 0) {
                    adjacentHit = true;
                    break;
                }
            }
            // 单年：缺口 ≥100 万元且 ≥当年收入类净额 70%
            boolean singleHit = false;
            for (ConcernMetrics.PositiveGapYear row : years) {
                if (row.gap.compareTo(ONE_MILLION) < 0) continue;
                BigDecimal base = nz(row.incomeNet);
                if (base.signum() <= 0) continue;
                if (row.gap.compareTo(base.multiply(SHARE_70)) >= 0) {
                    singleHit = true;
                    break;
                }
            }

            boolean hit = adjacentHit || singleHit;
            String branch;
            if (adjacentHit && singleHit) {
                branch = "相邻两年缺口 ≥ 收入类净额 30%；单年缺口 ≥100 万元且 ≥ 当年收入类净额 70%";
            } else if (adjacentHit) {
                branch = "相邻两年缺口 ≥ 该两年收入类净额合计 30%";
            } else if (singleHit) {
                branch = "单年缺口 ≥100 万元且 ≥ 当年收入类净额 70%";
            } else {
                branch = "相邻两年30%、单年100万/70% 均未满足";
            }
            item.status(hit ? ConcernStatus.HIT : ConcernStatus.NOT_HIT)
                    .dataStatus(m.positiveGapTotal != null && m.positiveGapRatio != null
                            ? ConcernDataStatus.COMPLETE : ConcernDataStatus.PARTIAL)
                    .actualValue(MetricValue.number("负结余（缺口）合计", nz(m.positiveGapTotal), "元", "positiveGapTotal"))
                    .actualValue(MetricValue.number("覆盖期收入类净额合计", nz(m.periodIncomeNet), "元", "periodIncomeNet"))
                    .actualValue(MetricValue.number("负结余（缺口）占收入类净额", nz(m.positiveGapRatio), "", "positiveGapRatio"))
                    .actualValue(MetricValue.number("负结余（缺口）年份数", BigDecimal.valueOf(years.size()), "年", "positiveGapYears"))
                    .actualValue(MetricValue.text("命中分支", branch, "positiveGapYears"));
            if (m.periodTaxIncome != null) {
                item.actualValue(MetricValue.number("同期申报收入（仅对照）", m.periodTaxIncome, "元", "periodTaxIncome"));
            } else {
                item.actualValue(MetricValue.text("同期申报收入", "未采集（不参与判定）", "periodTaxIncome"));
            }
            if (!years.isEmpty()) {
                List<String> yearDetails = new ArrayList<>();
                for (int i = 0; i < years.size() && i < 5; i++) {
                    ConcernMetrics.PositiveGapYear row = years.get(i);
                    BigDecimal base = nz(row.incomeNet);
                    String rowRatio = base.signum() > 0
                            ? percent(row.gap.divide(base, 4, RoundingMode.HALF_UP)) : "—";
                    yearDetails.add(row.year + " 年结余 " + wan(row.balance)
                            + " 万元（缺口 " + wan(row.gap)
                            + " 万元；消费类 " + wan(row.consumeNet)
                            + " 万元 · 理财类 " + wan(row.wealthNet)
                            + " 万元 · 收入类 " + wan(row.incomeNet)
                            + " 万元，缺口占收入类 " + rowRatio
                            + " / 申报 " + wan(row.taxIncome)
                            + " 万元仅对照 · 贷款类参考 " + wan(row.loanNet) + " 万元）");
                }
                item.actualValue(MetricValue.text("年度负结余明细", String.join("；", yearDetails), "positiveGapYears"));
            }
            item.evidence(evidence(EvidenceType.INCOME_GAP, "查看年度负结余（缺口）构成", c.getSubject(),
                            "incomeGap", "coverageStartYear", c.getCoverageStartYear()));
            return item;
        }
    }

    private static final class A2Rule implements ConcernRule {
        public String getId() { return "A2"; }
        public String getName() { return "支出高度集中"; }
        public ConcernLevel getLevel() { return ConcernLevel.KEY; }
        public int getDisplayOrder() { return 2; }

        public ConcernItem evaluate(ConcernMetrics m, ConcernContext c) {
            ConcernItem item = new ConcernItem(getId(), getName(), getLevel(), getDisplayOrder())
                    .triggerCondition("top1 ≥30%，或 0.6×top3 + 0.4×top1 ≥50%")
                    .basisNote("分母为有名对手方全部转出，含理财申购、保费；不含本人对划和对手方缺失；分子剔除自有理财申赎与保费");
            if (m.concentrationStatus == MetricStatus.COLLECTED_EMPTY) {
                return notHit(item).actualValue(MetricValue.number("top1 占比", BigDecimal.ZERO, "", "concentrationTop1Rate"))
                        .actualValue(MetricValue.number("top3 占比", BigDecimal.ZERO, "", "concentrationTop3Rate"))
                        .actualValue(MetricValue.number("对外支出分母", BigDecimal.ZERO, "元", "concentrationDenominator"));
            }
            if (m.concentrationStatus == MetricStatus.MISSING || m.concentrationStatus == MetricStatus.INVALID
                    || m.concentrationDenominator == null || m.concentrationDenominator.signum() <= 0
                    || m.concentrationTop1Rate == null || m.concentrationCompositeRate == null) {
                return unknown(item, "集中度比率或对外支出分母缺失");
            }
            boolean hit = m.concentrationTop1Rate.compareTo(SHARE_30) >= 0
                    || m.concentrationCompositeRate.compareTo(SHARE_50) >= 0;
            boolean detailsComplete = m.concentrationTop3Rate != null && !m.concentrationTopParties.isEmpty();
            item.status(hit ? ConcernStatus.HIT : ConcernStatus.NOT_HIT)
                    .dataStatus(detailsComplete ? ConcernDataStatus.COMPLETE : ConcernDataStatus.PARTIAL)
                    .actualValue(MetricValue.number("top1 占比", m.concentrationTop1Rate, "", "concentrationTop1Rate"))
                    .actualValue(MetricValue.number("top3 占比", nz(m.concentrationTop3Rate), "", "concentrationTop3Rate"))
                    .actualValue(MetricValue.number("合成占比", m.concentrationCompositeRate, "", "concentrationCompositeRate"))
                    .actualValue(MetricValue.number("对外支出分母", m.concentrationDenominator, "元", "concentrationDenominator"))
                    .actualValue(MetricValue.text("分母口径",
                            "不含本人对划、不含对手方缺失；已剔除自有理财申赎与保费",
                            "concentrationDenominator"));
            if (!m.concentrationTopParties.isEmpty()) {
                List<String> parties = new ArrayList<>();
                for (ConcernMetrics.ConcentrationParty party : m.concentrationTopParties) {
                    parties.add(party.name + " 支出 " + party.expense.movePointLeft(4).setScale(2, RoundingMode.HALF_UP)
                            .toPlainString() + " 万元（占比 " + party.share.multiply(new BigDecimal("100"))
                            .setScale(2, RoundingMode.HALF_UP).toPlainString() + "%，收入 "
                            + nz(party.income).movePointLeft(4).setScale(2, RoundingMode.HALF_UP).toPlainString()
                            + " 万元，" + party.count + " 笔" + (party.twoWay ? "，双向往来" : "") + "）");
                }
                item.actualValue(MetricValue.text("前三支出对手方", String.join("；", parties), "concentrationTopParties"));
            }
            Map<String, Object> flowFilters = new LinkedHashMap<>();
            flowFilters.put("direction", "转出");
            if (!m.concentrationTopParties.isEmpty()) {
                flowFilters.put("counterparty", m.concentrationTopParties.get(0).name);
            }
            item.evidence(evidence(EvidenceType.SUMMARY_FLOW, "查看支出对手方", c.getSubject(),
                    "categorySummary", flowFilters));
            return item;
        }
    }

    private static final class A3Rule implements ConcernRule {
        public String getId() { return "A3"; }
        public String getName() { return "疑似拆分规避"; }
        public ConcernLevel getLevel() { return ConcernLevel.KEY; }
        public int getDisplayOrder() { return 3; }

        public ConcernItem evaluate(ConcernMetrics m, ConcernContext c) {
            ConcernItem item = new ConcernItem(getId(), getName(), getLevel(), getDisplayOrder())
                    .triggerCondition("跨组去重后的拆分交易笔数 ÷ 原始总笔数 ≥0.60%")
                    .basisNote("本人互转组不计入分子；检测口径为同账户、同一对手方、同方向、配置时间内 ≥2 笔且超过配置金额阈值");
            if (m.splittingStatus == MetricStatus.MISSING || m.splittingStatus == MetricStatus.INVALID
                    || m.splittingTransactionCount == null || m.originalTotalTransactionCount == null
                    || m.originalTotalTransactionCount <= 0 || m.splittingDensity == null) {
                return unknown(item, "拆分去重笔数、原始总笔数或密度字段缺失");
            }
            if (m.splittingStatus == MetricStatus.COLLECTED_EMPTY
                    || (m.splittingEligibleGroupCount != null && m.splittingEligibleGroupCount == 0)) {
                return notHit(item).actualValue(MetricValue.number("可判断拆分组数", BigDecimal.ZERO, "组", "splittingEligibleGroupCount"))
                        .actualValue(MetricValue.number("拆分交易笔数", BigDecimal.ZERO, "笔", "splittingTransactionCount"))
                        .actualValue(MetricValue.number("拆分密度", BigDecimal.ZERO, "", "splittingDensity"));
            }
            boolean hit = m.splittingDensity.compareTo(SPLIT_DENSITY) >= 0;
            item.status(hit ? ConcernStatus.HIT : ConcernStatus.NOT_HIT)
                    .dataStatus(!m.splittingGroups.isEmpty() ? ConcernDataStatus.COMPLETE : ConcernDataStatus.PARTIAL)
                    .actualValue(MetricValue.number("检测组数", BigDecimal.valueOf(nzInt(m.splittingGroupCount)), "组", "splittingGroupCount"))
                    .actualValue(MetricValue.number("可判断组数", BigDecimal.valueOf(nzInt(m.splittingEligibleGroupCount)), "组", "splittingEligibleGroupCount"))
                    .actualValue(MetricValue.number("本人互转组数", BigDecimal.valueOf(nzInt(m.splittingSelfTransferGroupCount)), "组", "splittingSelfTransferGroupCount"))
                    .actualValue(MetricValue.number("去重交易笔数", BigDecimal.valueOf(m.splittingTransactionCount), "笔", "splittingTransactionCount"))
                    .actualValue(MetricValue.number("组均笔数", nz(m.splittingGroupAverage), "笔", "splittingGroupAverage"))
                    .actualValue(MetricValue.number("拆分密度", m.splittingDensity, "", "splittingDensity"))
                    .evidence(evidence(EvidenceType.ANOMALY, "查看拆分组明细", c.getSubject(),
                            "anomalyTransactions", "anomalyType", "拆分交易"));
            return item;
        }
    }

    private static final class A4Rule implements ConcernRule {
        public String getId() { return "A4"; }
        public String getName() { return "大额现金脱管"; }
        public ConcernLevel getLevel() { return ConcernLevel.KEY; }
        public int getDisplayOrder() { return 4; }

        public ConcernItem evaluate(ConcernMetrics m, ConcernContext c) {
            ConcernItem item = new ConcernItem(getId(), getName(), getLevel(), getDisplayOrder())
                    .triggerCondition("存现 ≥100 万元，或取现 ≥300 万元")
                    .basisNote("现金识别统一使用异常检测口径；存现率=存现/分类口径总流入，取现率=取现/分类口径总流入"
                            + "（与综合概览、六大类一致）；异常检测现金口径覆盖全部现金流水，"
                            + "六大类「现金存取」子类只落识别为现金存取的部分，卡片单列两者差额");
            if (m.cashStatus == MetricStatus.MISSING || m.cashStatus == MetricStatus.INVALID
                    || m.cashDepositTotal == null || m.cashWithdrawTotal == null) {
                return unknown(item, "现金存取金额字段缺失");
            }
            if (m.cashStatus == MetricStatus.COLLECTED_EMPTY) {
                return notHit(item).actualValue(MetricValue.number("存现", BigDecimal.ZERO, "元", "cashDepositTotal"))
                        .actualValue(MetricValue.number("取现", BigDecimal.ZERO, "元", "cashWithdrawTotal"))
                        .actualValue(MetricValue.number("存现笔数", BigDecimal.ZERO, "笔", "cashDepositCount"))
                        .actualValue(MetricValue.number("取现笔数", BigDecimal.ZERO, "笔", "cashWithdrawCount"));
            }
            boolean hit = m.cashDepositTotal.compareTo(ONE_MILLION) >= 0
                    || m.cashWithdrawTotal.compareTo(THREE_MILLION) >= 0;
            item.status(hit ? ConcernStatus.HIT : ConcernStatus.NOT_HIT)
                    .dataStatus(m.cashDepositCount != null && m.cashWithdrawCount != null && m.cashMaxItem != null
                            ? ConcernDataStatus.COMPLETE : ConcernDataStatus.PARTIAL)
                    .actualValue(MetricValue.number("存现", m.cashDepositTotal, "元", "cashDepositTotal"))
                    .actualValue(MetricValue.number("取现", m.cashWithdrawTotal, "元", "cashWithdrawTotal"))
                    .actualValue(MetricValue.number("存现笔数", BigDecimal.valueOf(nzInt(m.cashDepositCount)), "笔", "cashDepositCount"))
                    .actualValue(MetricValue.number("取现笔数", BigDecimal.valueOf(nzInt(m.cashWithdrawCount)), "笔", "cashWithdrawCount"))
                    .actualValue(MetricValue.number("最大单笔现金", m.cashMaxItem == null ? BigDecimal.ZERO : nz(m.cashMaxItem.amount), "元", "cashMaxItem.amount"))
                    .actualValue(MetricValue.number("存现率", nz(m.depositRate), "", "depositRate"))
                    .actualValue(MetricValue.number("取现率", nz(m.withdrawRate), "", "withdrawRate"))
                    .actualValue(MetricValue.number("分类口径总流入（分母）", nz(m.classifiedTotalInflow), "元", "classifiedTotalInflow"))
                    .actualValue(MetricValue.number("六大类现金存取-存现", nz(m.cashClassifiedDeposit), "元", "cashClassifiedDeposit"))
                    .actualValue(MetricValue.number("六大类现金存取-取现", nz(m.cashClassifiedWithdraw), "元", "cashClassifiedWithdraw"))
                    .actualValue(MetricValue.text("现金口径差额",
                            "存现差 " + wan(m.cashDepositDiff) + " 万元；取现差 " + wan(m.cashWithdrawDiff)
                                    + " 万元（" + c.getCoverageStartYear() + "–" + c.getCoverageEndYear()
                                    + " 口径，异常检测现金口径 − 六大类「现金存取」子类；"
                                    + "此前 199.32/304.95 为截至 2025 年口径，不含 2026 年现金存取）",
                            "cashDepositDiff"))
                    .evidence(evidence(EvidenceType.ANOMALY, "查看现金交易明细", c.getSubject(),
                            "anomalyTransactions", "anomalyType", "现金交易"));
            return item;
        }
    }

    private static final class B1Rule implements ConcernRule {
        public String getId() { return "B1"; }
        public String getName() { return "夜间大额进出"; }
        public ConcernLevel getLevel() { return ConcernLevel.SUGGESTED; }
        public int getDisplayOrder() { return 6; }

        public ConcernItem evaluate(ConcernMetrics m, ConcernContext c) {
            ConcernItem item = new ConcernItem(getId(), getName(), getLevel(), getDisplayOrder())
                    .triggerCondition("夜间大额异常 ≥3 笔、金额 ≥50 万元且笔数占比 ≥2.5%；或最大单笔 ≥100 万元")
                    .basisNote("夜间范围为 22:00–次日 06:00；当前统计的是带金额门槛的夜间大额异常，不是全部夜间交易");
            if (m.nightStatus == MetricStatus.MISSING || m.nightStatus == MetricStatus.INVALID
                    || m.nightCount == null || m.nightAmount == null) {
                return unknown(item, "夜间笔数或金额字段缺失");
            }
            if (m.nightStatus == MetricStatus.COLLECTED_EMPTY || m.nightCount == 0) {
                return notHit(item).actualValue(MetricValue.number("夜间大额异常笔数", BigDecimal.ZERO, "笔", "nightCount"))
                        .actualValue(MetricValue.number("夜间大额异常金额", BigDecimal.ZERO, "元", "nightAmount"));
            }
            boolean firstDecidable = m.nightCount < 3 || m.nightAmount.compareTo(FIFTY_WAN) < 0
                    || m.nightCountRatio != null;
            boolean firstHit = m.nightCount >= 3 && m.nightAmount.compareTo(FIFTY_WAN) >= 0
                    && m.nightCountRatio != null && m.nightCountRatio.compareTo(NIGHT_COUNT_RATIO) >= 0;
            boolean secondHit = m.nightMaxItem != null && m.nightMaxItem.amount != null
                    && m.nightMaxItem.amount.compareTo(ONE_MILLION) >= 0;
            if (!firstDecidable && !secondHit) {
                return unknown(item, "夜间笔数占比或最大单笔缺失，无法完成触发条件判断");
            }
            boolean hit = firstHit || secondHit;
            item.status(hit ? ConcernStatus.HIT : ConcernStatus.NOT_HIT)
                    .dataStatus(m.nightCountRatio != null && m.nightMaxItem != null
                            ? ConcernDataStatus.COMPLETE : ConcernDataStatus.PARTIAL)
                    .actualValue(MetricValue.number("夜间大额异常笔数", BigDecimal.valueOf(m.nightCount), "笔", "nightCount"))
                    .actualValue(MetricValue.number("夜间大额异常金额", m.nightAmount, "元", "nightAmount"))
                    .actualValue(MetricValue.number("其中夜间流入", nz(m.nightInflowAmount), "元", "nightInflowAmount"))
                    .actualValue(MetricValue.number("其中夜间流出", nz(m.nightOutflowAmount), "元", "nightOutflowAmount"))
                    .actualValue(MetricValue.number("笔数占比", nz(m.nightCountRatio), "", "nightCountRatio"))
                    .actualValue(MetricValue.number("最大单笔", m.nightMaxItem == null ? BigDecimal.ZERO : nz(m.nightMaxItem.amount), "元", "nightMaxItem.amount"))
                    .evidence(evidence(EvidenceType.ANOMALY, "查看夜间大额异常", c.getSubject(),
                            "anomalyTransactions", "anomalyType", "非常规时间交易"));
            return item;
        }
    }

    private static final class B2Rule implements ConcernRule {
        public String getId() { return "B2"; }
        public String getName() { return "快进快出"; }
        public ConcernLevel getLevel() { return ConcernLevel.SUGGESTED; }
        public int getDisplayOrder() { return 7; }

        public ConcernItem evaluate(ConcernMetrics m, ConcernContext c) {
            ConcernItem item = new ConcernItem(getId(), getName(), getLevel(), getDisplayOrder())
                    .triggerCondition("爆发期转入 ≥100 万元，且当天转出率 ≥60% 或 3 日转出率 ≥75%")
                    .basisNote("爆发期由现有 FundBurstAnalyzer 一次生成并落库，规则层不重跑");
            if (m.burstStatus == MetricStatus.MISSING || m.burstStatus == MetricStatus.INVALID
                    || m.burstPeriods == null) {
                return unknown(item, "资金爆发期结果未落库");
            }
            if (m.burstStatus == MetricStatus.COLLECTED_EMPTY || m.burstPeriods.isEmpty()) {
                return notHit(item).actualValue(MetricValue.number("爆发期数量", BigDecimal.ZERO, "个", "burstPeriods"));
            }
            BurstPeriod hitPeriod = null;
            for (BurstPeriod period : m.burstPeriods) {
                if (period == null || period.getInflowTotal().compareTo(ONE_MILLION) < 0) continue;
                if (BigDecimal.valueOf(period.getFastOutSameDayRatio()).compareTo(FAST_OUT_DAY) >= 0
                        || BigDecimal.valueOf(period.getFastOut3DayRatio()).compareTo(FAST_OUT_3_DAY) >= 0) {
                    hitPeriod = period;
                    break;
                }
            }
            boolean hit = hitPeriod != null;
            boolean outflowObserved = false;
            for (BurstPeriod period : m.burstPeriods) {
                if (period != null && period.getOutflowTotal() != null && period.getOutflowTotal().signum() > 0) {
                    outflowObserved = true;
                    break;
                }
            }
            item.status(hit ? ConcernStatus.HIT : ConcernStatus.NOT_HIT)
                    .dataStatus(outflowObserved ? ConcernDataStatus.COMPLETE : ConcernDataStatus.PARTIAL)
                    .actualValue(MetricValue.number("爆发期数量", BigDecimal.valueOf(m.burstPeriods.size()), "个", "burstPeriods"));
            if (hitPeriod != null) {
                item.actualValue(MetricValue.number("命中爆发期转入", hitPeriod.getInflowTotal(), "元", "burstPeriods.inflowTotal"))
                        .actualValue(MetricValue.number("当天转出率", BigDecimal.valueOf(hitPeriod.getFastOutSameDayRatio()), "", "burstPeriods.fastOutSameDayRatio"))
                        .actualValue(MetricValue.number("3 日转出率", BigDecimal.valueOf(hitPeriod.getFastOut3DayRatio()), "", "burstPeriods.fastOut3DayRatio"));
                int burstYear = hitPeriod.getStart() != null ? hitPeriod.getStart().getYear()
                        : (hitPeriod.getEnd() != null ? hitPeriod.getEnd().getYear() : 0);
                boolean inCoverage = c.getCoverageStartYear() > 0 && c.getCoverageEndYear() > 0
                        && burstYear >= c.getCoverageStartYear() && burstYear <= c.getCoverageEndYear();
                item.actualValue(MetricValue.text("命中期区间",
                        (hitPeriod.getStart() == null ? "—" : hitPeriod.getStart().toString())
                                + " 至 " + (hitPeriod.getEnd() == null ? "—" : hitPeriod.getEnd().toString())
                                + "（" + (burstYear > 0 ? burstYear + " 年，" : "")
                                + (inCoverage ? "在" : "不在") + "申报覆盖期 "
                                + c.getCoverageStartYear() + "–" + c.getCoverageEndYear() + " 内）",
                        "burstPeriods.range"));
            }
            Map<String, Object> burstFilters = new LinkedHashMap<>();
            burstFilters.put("burstPeriod", hit ? "命中" : "全部");
            if (hitPeriod != null) {
                if (hitPeriod.getStart() != null) burstFilters.put("burstStart", hitPeriod.getStart().toString());
                if (hitPeriod.getEnd() != null) burstFilters.put("burstEnd", hitPeriod.getEnd().toString());
            }
            item.evidence(evidence(EvidenceType.SUMMARY_FLOW, "查看爆发期流水", c.getSubject(),
                    "burstPeriods", burstFilters));
            return item;
        }
    }

    private static final class B3Rule implements ConcernRule {
        public String getId() { return "B3"; }
        public String getName() { return "登记资产与收入不匹配"; }
        public ConcernLevel getLevel() { return ConcernLevel.SUGGESTED; }
        public int getDisplayOrder() { return 8; }

        public ConcernItem evaluate(ConcernMetrics m, ConcernContext c) {
            ConcernItem item = new ConcernItem(getId(), getName(), getLevel(), getDisplayOrder())
                    .triggerCondition("房产 ≥3 套或房产+车辆 ≥4，且无申报收入或登记价 ≥申报收入 5 倍")
                    .basisNote("未导入申报数据属于无法判断，不等同于无收入；车辆按权利人 + 车架号/号牌去重");
            if (m.assetStatus == MetricStatus.MISSING || m.assetStatus == MetricStatus.INVALID
                    || m.propertyUnitCount == null) {
                return unknown(item, "房产去重数量缺失");
            }
            boolean propertyHit = m.propertyUnitCount >= 3;
            if (!propertyHit) {
                if (m.vehicleDedupStatus != MetricStatus.AVAILABLE || m.vehicleUnitCount == null) {
                    return unknown(item, "车辆去重不完整，房产与车辆合计数量无法确定");
                }
                if (m.propertyUnitCount + m.vehicleUnitCount < 4) {
                    return notHit(item).actualValue(MetricValue.number("房产", BigDecimal.valueOf(m.propertyUnitCount), "套", "propertyUnitCount"))
                            .actualValue(MetricValue.number("车辆", BigDecimal.valueOf(m.vehicleUnitCount), "辆", "vehicleUnitCount"));
                }
            }
            if (m.taxDataStatus == MetricStatus.MISSING || m.taxDataStatus == MetricStatus.INVALID
                    || !m.hasTaxData || m.periodTaxIncome == null) {
                return unknown(item, "个税申报数据未采集或未落库");
            }
            ConcernDataStatus assetDataStatus = m.vehicleDedupStatus == MetricStatus.AVAILABLE
                    ? ConcernDataStatus.COMPLETE : ConcernDataStatus.PARTIAL;
            if (m.periodTaxIncome.signum() == 0) {
                item.status(ConcernStatus.HIT).dataStatus(assetDataStatus);
            } else {
                if (m.registeredAssetValue == null) return unknown(item, "房产登记价缺失，无法计算资产收入倍数");
                BigDecimal ratio = m.registeredAssetValue.divide(m.periodTaxIncome, 6, RoundingMode.HALF_UP);
                boolean hit = ratio.compareTo(ASSET_INCOME_RATIO) >= 0;
                item.status(hit ? ConcernStatus.HIT : ConcernStatus.NOT_HIT)
                        .dataStatus(assetDataStatus)
                        .actualValue(MetricValue.number("登记价/申报收入", ratio, "", "registeredAssetValue/periodTaxIncome"));
            }
            MetricValue vehicleValue = m.vehicleDedupStatus == MetricStatus.AVAILABLE && m.vehicleUnitCount != null
                    ? MetricValue.number("车辆", BigDecimal.valueOf(m.vehicleUnitCount), "辆", "vehicleUnitCount")
                    : MetricValue.text("车辆", "无法判断", "vehicleUnitCount");
            Map<String, Object> taxFilters = new LinkedHashMap<>();
            taxFilters.put("person", c.getSubject());
            if (m.coverageStartYear != null) taxFilters.put("year", m.coverageStartYear);
            return item.actualValue(MetricValue.number("房产", BigDecimal.valueOf(m.propertyUnitCount), "套", "propertyUnitCount"))
                    .actualValue(vehicleValue)
                    .actualValue(MetricValue.number("申报收入", m.periodTaxIncome, "元", "periodTaxIncome"))
                    .actualValue(MetricValue.number("房产登记价", nz(m.registeredAssetValue), "元", "registeredAssetValue"))
                    .evidence(evidence(EvidenceType.ASSET_PROFILE, "查看登记资产", c.getSubject(),
                            "assetRecords", "owner", c.getSubject()))
                    .evidence(evidence(EvidenceType.TAX, "查看个税申报", c.getSubject(),
                            "taxIncomeRecords", taxFilters));
        }
    }

    private static int nzInt(Integer value) {
        return value == null ? 0 : value;
    }
}
