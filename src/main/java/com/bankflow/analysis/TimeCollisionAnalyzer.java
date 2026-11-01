package com.bankflow.analysis;

import com.bankflow.model.BurstPeriod;
import com.bankflow.model.PersonnelRecord;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 人员履历与企业生命周期的时间碰撞分析。
 * <p>
 * 四条规则（面向「任上成立、离任后兑现」这类新型隐形腐败特征）：
 * <ul>
 *   <li>R1 任内成立：企业成立日落在该人的某段任职区间内</li>
 *   <li>R2 成立即爆发：企业成立后 180 天内出现首轮资金爆发</li>
 *   <li>R3 离职兑现：其最后一段任职结束（非"至今"）后 12 个月内出现资金爆发</li>
 *   <li>R4 任内活跃：任职区间与爆发期存在时间重叠</li>
 * </ul>
 * 纯计算，不涉及 UI。
 */
public final class TimeCollisionAnalyzer {

    public static final String R1 = "R1";
    public static final String R2 = "R2";
    public static final String R3 = "R3";
    public static final String R4 = "R4";

    /** R2 的时间上限（天） */
    private static final int R2_MAX_DAYS = 180;
    /** R3 的时间上限（天，约 12 个月） */
    private static final int R3_MAX_DAYS = 365;

    /** 一条命中的碰撞结论 */
    public static class Collision {
        private final String rule;
        private final String ruleName;
        private final String description;
        private final String strength;
        private final String detail;
        private final LocalDate anchor;
        private final int severity;
        /** 命中覆盖的时段（时间轴上用红框标出），与命中规则表一一对应 */
        private final LocalDate spanStart;
        private final LocalDate spanEnd;
        /** true 画在任职泳道，false 画在资金爆发泳道 */
        private final boolean tenureLane;
        /** 明细（多行，R4 列出任内每次爆发；其余规则为 null） */
        private final String breakdown;

        public Collision(String rule, String ruleName, String description, String strength,
                         String detail, LocalDate anchor, int severity,
                         LocalDate spanStart, LocalDate spanEnd, boolean tenureLane,
                         String breakdown) {
            this.rule = rule;
            this.ruleName = ruleName;
            this.description = description;
            this.strength = strength;
            this.detail = detail;
            this.anchor = anchor;
            this.severity = severity;
            this.spanStart = spanStart;
            this.spanEnd = spanEnd;
            this.tenureLane = tenureLane;
            this.breakdown = breakdown;
        }

        public String getRule() { return rule; }
        public String getRuleName() { return ruleName; }
        public String getDescription() { return description; }
        public String getStrength() { return strength; }
        public String getDetail() { return detail; }
        public LocalDate getAnchor() { return anchor; }
        /** 1 弱 / 2 中 / 3 强 */
        public int getSeverity() { return severity; }
        public LocalDate getSpanStart() { return spanStart; }
        public LocalDate getSpanEnd() { return spanEnd; }
        public boolean isTenureLane() { return tenureLane; }
        public String getBreakdown() { return breakdown; }
    }

    private TimeCollisionAnalyzer() {}

    public static List<Collision> analyze(String person, List<PersonnelRecord.ResumeEntry> entries,
                                          LocalDate establish, List<BurstPeriod> bursts) {
        List<Collision> result = new ArrayList<>();
        if (entries == null || entries.isEmpty()) return result;
        LocalDate today = LocalDate.now();

        // ---------- R1 任内成立 ----------
        if (establish != null) {
            for (PersonnelRecord.ResumeEntry entry : entries) {
                LocalDate start = startDate(entry);
                LocalDate end = endDate(entry, today);
                if (start == null || end == null) continue;
                if (establish.isBefore(start) || establish.isAfter(end)) continue;
                long days = ChronoUnit.DAYS.between(start, establish);
                result.add(new Collision(R1, "任内成立",
                        "在「" + unitPosition(entry) + "」任内成立",
                        "距任期起 " + days + " 天",
                        "成立日 " + establish + " 落在任期 " + periodText(entry),
                        establish, days <= 180 ? 3 : 2,
                        start, end, true, null));
            }
        }

        if (bursts == null || bursts.isEmpty()) {
            return sort(result);
        }

        // ---------- R2 成立即爆发 ----------
        if (establish != null) {
            BurstPeriod first = bursts.get(0);
            long days = ChronoUnit.DAYS.between(establish, first.getStart());
            if (days >= 0 && days <= R2_MAX_DAYS) {
                result.add(new Collision(R2, "成立即爆发",
                        "成立后 " + days + " 天即出现首轮资金爆发",
                        "≤" + R2_MAX_DAYS + " 天",
                        "爆发期 " + first.getStart() + " ~ " + first.getEnd(),
                        first.getStart(), 3,
                        first.getStart(), first.getEnd(), false, null));
            }
        }

        // ---------- R3 离职兑现 ----------
        PersonnelRecord.ResumeEntry last = lastEntry(entries, today);
        if (last != null && !last.ongoing) {
            LocalDate lastEnd = endDate(last, today);
            if (lastEnd != null) {
                BurstPeriod nearest = null;
                long nearestDays = Long.MAX_VALUE;
                for (BurstPeriod b : bursts) {
                    long days = ChronoUnit.DAYS.between(lastEnd, b.getStart());
                    if (days < 0 || days > R3_MAX_DAYS) continue;
                    if (days < nearestDays) {
                        nearestDays = days;
                        nearest = b;
                    }
                }
                if (nearest != null) {
                    long months = Math.max(1, nearestDays / 30);
                    result.add(new Collision(R3, "离职兑现",
                            "离任后在「" + unitPosition(last) + "」期间无关联，离任后 "
                                    + months + " 个月出现资金爆发",
                            "≤12 个月",
                            "任期末 " + periodText(last) + "；爆发期 "
                                    + nearest.getStart() + " ~ " + nearest.getEnd(),
                            nearest.getStart(), 3,
                            nearest.getStart(), nearest.getEnd(), false, null));
                }
            }
        }

        // ---------- R4 任内活跃：按任期聚合成一条，明细列出任内每次爆发 ----------
        for (PersonnelRecord.ResumeEntry entry : entries) {
            LocalDate start = startDate(entry);
            LocalDate end = endDate(entry, today);
            if (start == null || end == null) continue;

            int count = 0;
            long totalOverlap = 0;
            int maxPct = 0;
            LocalDate firstFrom = null;
            LocalDate lastTo = null;
            StringBuilder breakdown = new StringBuilder();
            for (BurstPeriod b : bursts) {
                LocalDate from = start.isAfter(b.getStart()) ? start : b.getStart();
                LocalDate to = end.isBefore(b.getEnd()) ? end : b.getEnd();
                long overlap = ChronoUnit.DAYS.between(from, to) + 1;
                if (overlap <= 0) continue;
                long total = ChronoUnit.DAYS.between(b.getStart(), b.getEnd()) + 1;
                int pct = (int) Math.round(Math.min(1.0, (double) overlap / total) * 100);
                count++;
                totalOverlap += overlap;
                maxPct = Math.max(maxPct, pct);
                if (firstFrom == null || from.isBefore(firstFrom)) firstFrom = from;
                if (lastTo == null || to.isAfter(lastTo)) lastTo = to;
                breakdown.append("  ").append(count).append(") 爆发期 ")
                        .append(b.getStart()).append(" ~ ").append(b.getEnd())
                        .append("　任内重合 ").append(overlap).append(" 天（").append(pct).append("%）")
                        .append("，净流出率 ").append(Math.round(b.getNetOutflowRatio() * 100)).append("%\n");
            }
            if (count == 0) continue;

            result.add(new Collision(R4, "任内活跃",
                    "「" + unitPosition(entry) + "」任内爆发 " + count + " 次",
                    "重合 " + totalOverlap + " 天 / 最高 " + maxPct + "%",
                    "任期 " + periodText(entry) + "；任内爆发 " + count + " 次，累计重合 "
                            + totalOverlap + " 天（最高占爆发期 " + maxPct + "%）",
                    firstFrom, maxPct >= 50 ? 3 : (maxPct >= 20 ? 2 : 1),
                    firstFrom, lastTo, true, breakdown.toString()));
        }

        return sort(result);
    }

    private static List<Collision> sort(List<Collision> list) {
        list.sort(Comparator.comparingInt(Collision::getSeverity).reversed()
                .thenComparing(Collision::getAnchor, Comparator.nullsLast(Comparator.reverseOrder())));
        return list;
    }

    /** 任期起始日（取当月 1 日）；解析失败返回 null */
    public static LocalDate startDate(PersonnelRecord.ResumeEntry entry) {
        if (entry == null || entry.start == null) return null;
        return entry.start.atDay(1);
    }

    /** 任期结束日（取当月末）；"至今"或解析失败按下限处理 */
    public static LocalDate endDate(PersonnelRecord.ResumeEntry entry, LocalDate today) {
        if (entry == null) return null;
        if (entry.ongoing) return today;
        if (entry.end == null) return null;
        return entry.end.atEndOfMonth();
    }

    private static PersonnelRecord.ResumeEntry lastEntry(List<PersonnelRecord.ResumeEntry> entries,
                                                         LocalDate today) {
        PersonnelRecord.ResumeEntry last = null;
        LocalDate lastEnd = null;
        for (PersonnelRecord.ResumeEntry e : entries) {
            LocalDate end = endDate(e, today);
            if (end == null) continue;
            if (lastEnd == null || end.isAfter(lastEnd)) {
                lastEnd = end;
                last = e;
            }
        }
        return last;
    }

    private static String unitPosition(PersonnelRecord.ResumeEntry entry) {
        String unit = entry.unit == null ? "" : entry.unit.trim();
        String position = entry.position == null ? "" : entry.position.trim();
        if (unit.isEmpty() && position.isEmpty()) return "未标注单位";
        if (position.isEmpty()) return unit;
        if (unit.isEmpty()) return position;
        return unit + " · " + position;
    }

    private static String periodText(PersonnelRecord.ResumeEntry entry) {
        if (entry.periodText != null && !entry.periodText.trim().isEmpty()) return entry.periodText;
        if (entry.ongoing) return "至今";
        return "时间未标注";
    }
}
