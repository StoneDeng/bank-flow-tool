package com.bankflow.analysis;

import com.bankflow.model.PersonnelRecord;
import com.bankflow.model.PersonnelRecord.ResumeEntry;
import com.bankflow.model.TenureProfile;
import com.bankflow.model.TenureProfile.KpiType;
import com.bankflow.model.TenureProfile.OverlayItem;
import com.bankflow.model.TenureProfile.OverlayMode;
import com.bankflow.model.TenureProfile.OverlayResult;
import com.bankflow.model.TenureProfile.Segment;
import com.bankflow.model.TenureProfile.SegmentRisk;
import com.bankflow.model.TenureProfile.Stats;
import com.bankflow.model.TenureProfile.WatchlistHit;
import com.bankflow.model.TransactionRecord;
import com.bankflow.risk.RiskLevel;
import com.bankflow.util.SalaryDetector;
import com.bankflow.util.TransactionClassifier;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 任期画像分析器：把"履历任期"变成分析维度。
 * <p>
 * 输入人事档案 + 全案件流水，输出每段任期的收支/对手方/大额/活跃月份统计，
 * 以及异常/大额/指定对手方/指定交易类型四种叠加层的筛选与归属结果。
 * UI 不参与任何统计计算。
 */
public class TenureAnalyzer {

    private static final Pattern WS_PATTERN = Pattern.compile("[\\s\\u3000\\u200B\\u200C\\u200D\\uFEFF]+");
    private static final Pattern ANNOTATION_PATTERN = Pattern.compile("[（(][^（()）]*[)）]");

    /**
     * 计算任期画像。
     *
     * @param record         人事档案（姓名 + 履历）
     * @param allRecords     全案件流水
     * @param targetName     目标人员（档案姓名为空时兜底）
     * @param largeThreshold 大额阈值；null 或 <=0 时不计大额
     */
    public TenureProfile analyze(PersonnelRecord record, List<TransactionRecord> allRecords,
                                 String targetName, BigDecimal largeThreshold) {
        return analyze(record, allRecords, targetName, largeThreshold,
                Collections.emptySet(), Collections.emptySet());
    }

    /**
     * 计算任期画像（带账户身份绑定）。
     * <p>
     * 同名账户按身份证号拆分后，命中"同名他人账户"的流水会被排除，
     * 避免同名不同人的流水混入目标人员的任期统计。
     *
     * @param ownAccounts           目标人员本人账户（已归一化账号）
     * @param otherSameNameAccounts 同名他人账户（已归一化账号）
     */
    public TenureProfile analyze(PersonnelRecord record, List<TransactionRecord> allRecords,
                                 String targetName, BigDecimal largeThreshold,
                                 Set<String> ownAccounts, Set<String> otherSameNameAccounts) {
        String person = resolvePerson(record, targetName);
        Set<String> ownAccountSet = normalizeAccounts(ownAccounts);
        Set<String> otherAccountSet = normalizeAccounts(otherSameNameAccounts);
        OwnRecords ownResult = filterOwnRecords(allRecords, person, ownAccountSet, otherAccountSet);
        List<TransactionRecord> own = ownResult.records;
        TreeMap<YearMonth, List<TransactionRecord>> buckets = groupByMonth(own);
        Map<String, LocalDateTime> firstSeen = buildFirstSeenMap(own, person);
        // 全量本人流水维度判定薪资对手方（保持与 FamilyAssetTab 一致的判定口径）
        Set<String> salaryCps = detectSalaryCounterparties(own, person);

        List<Segment> segments = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<YearMonth> covered = new HashSet<>();
        List<IndexedEntry> validEntries = new ArrayList<>();
        if (record != null) {
            int index = 0;
            for (ResumeEntry entry : record.getResumeEntries()) {
                index++;
                if (isTimeUnknown(entry)) {
                    warnings.add(timeUnknownMessage(index, entry));
                    // 时间不详：不统计、不占用月份，也不吞掉后续履历
                    segments.add(new Segment(entry, new ArrayList<>(), new Stats(), true));
                    continue;
                }
                validEntries.add(new IndexedEntry(index, entry));

                List<TransactionRecord> records = new ArrayList<>();
                boolean openEnd = entry.ongoing;
                SortedMap<YearMonth, List<TransactionRecord>> view = openEnd
                        ? buckets.tailMap(entry.start)
                        : buckets.subMap(entry.start, true, entry.end.plusMonths(1), false);
                for (Map.Entry<YearMonth, List<TransactionRecord>> bucket : view.entrySet()) {
                    covered.add(bucket.getKey());
                    records.addAll(bucket.getValue());
                }
                segments.add(new Segment(entry, records,
                        computeStats(records, person, largeThreshold, salaryCps),
                        false, firstSeenWithin(records, firstSeen, entry)));
            }
            warnings.addAll(overlapWarnings(validEntries));
            warnings.addAll(gapWarnings(validEntries));
        }

        // 不落入任何任期的月份 → 区间外
        List<TransactionRecord> outOfRange = new ArrayList<>();
        for (Map.Entry<YearMonth, List<TransactionRecord>> bucket : buckets.entrySet()) {
            if (!covered.contains(bucket.getKey())) outOfRange.addAll(bucket.getValue());
        }

        TenureProfile profile = new TenureProfile(person, segments, own, outOfRange,
                computeStats(outOfRange, person, largeThreshold, salaryCps), largeThreshold, warnings);
        profile.setTimeMissingCount(ownResult.timeMissing);
        profile.setSalaryCounterparties(salaryCps);
        return profile;
    }

    /**
     * 按叠加层筛选并归属到各任期。
     *
     * @param anomalies 异常交易池（仅 ANOMALY 模式使用），可为 null
     */
    public OverlayResult overlay(TenureProfile profile, OverlayMode mode, String keyword,
                                 List<AnomalyDetector.AnomalyTransaction> anomalies) {
        return overlay(profile, mode, keyword, anomalies, false);
    }

    /**
     * 按叠加层筛选并归属到各任期。
     *
     * @param highRiskOnly 仅 ANOMALY 模式生效：只保留高/极高风险，其余计入折叠数
     */
    public OverlayResult overlay(TenureProfile profile, OverlayMode mode, String keyword,
                                 List<AnomalyDetector.AnomalyTransaction> anomalies,
                                 boolean highRiskOnly) {
        OverlayResult result = new OverlayResult();
        if (profile == null || mode == null) return result;
        for (Segment s : profile.getSegments()) {
            result.bySegment.put(s.entry, new ArrayList<>());
        }

        String kw = keyword != null ? keyword.trim().toLowerCase(Locale.ROOT) : "";
        List<OverlayItem> items = new ArrayList<>();

        switch (mode) {
            case ANOMALY:
                if (anomalies != null) {
                    for (AnomalyDetector.AnomalyTransaction a : anomalies) {
                        if (a == null || a.getTime() == null) continue;
                        if (!belongsTo(a, profile.getPerson())) continue;
                        String risk = safe(a.getRiskLevel());
                        String type = safe(a.getAnomalyType());
                        StringBuilder badge = new StringBuilder("异常");
                        if (!type.isEmpty()) badge.append("·").append(type);
                        if (!risk.isEmpty()) badge.append("·").append(risk);
                        items.add(new OverlayItem(a.getTime(), a.getAmount(), a.getCounterparty(),
                                a.getDebitCredit(), badge.toString(), risk, a.getOriginalRow(),
                                safe(a.getAnomalyType()).contains("现金")));
                    }
                }
                break;
            case LARGE: {
                BigDecimal threshold = profile.getLargeThreshold();
                if (threshold != null && threshold.signum() > 0) {
                    for (TransactionRecord t : profile.getOwnRecords()) {
                        if (amountOf(t).compareTo(threshold) >= 0) {
                            items.add(toItem(t, "大额"));
                        }
                    }
                }
                break;
            }
            case COUNTERPARTY:
                if (!kw.isEmpty()) {
                    for (TransactionRecord t : profile.getOwnRecords()) {
                        if (counterpartyOf(t).toLowerCase(Locale.ROOT).contains(kw)) {
                            items.add(toItem(t, "往来"));
                        }
                    }
                }
                break;
            case TRADE_TYPE:
                if (!kw.isEmpty()) {
                    for (TransactionRecord t : profile.getOwnRecords()) {
                        String type = tradeTypeOf(t);
                        String summary = summaryOf(t);
                        if (type.toLowerCase(Locale.ROOT).contains(kw)
                                || summary.toLowerCase(Locale.ROOT).contains(kw)) {
                            items.add(toItem(t, type.isEmpty() ? "类型" : type));
                        }
                    }
                }
                break;
            default:
                break;
        }

        items.sort(Comparator.comparing((OverlayItem i) -> i.time).reversed());
        boolean foldLowRisk = highRiskOnly && mode == OverlayMode.ANOMALY;
        for (OverlayItem item : items) {
            boolean placed = false;
            boolean folded = foldLowRisk && !isHighRisk(item.riskLevel);
            for (Segment s : profile.getSegments()) {
                if (!inRange(s.entry, item.time)) continue;
                placed = true;
                if (folded) {
                    result.foldedBySegment.merge(s.entry, 1, Integer::sum);
                } else {
                    result.bySegment.get(s.entry).add(item);
                }
            }
            if (!placed) {
                if (folded) {
                    result.foldedOutOfRange++;
                } else {
                    result.outOfRange.add(item);
                }
            }
        }
        return result;
    }

    // ==================== 内部实现 ====================

    private static String resolvePerson(PersonnelRecord record, String targetName) {
        String person = record != null ? normalize(record.getName()) : "";
        return person.isEmpty() ? normalize(targetName) : person;
    }

    /**
     * 过滤本人流水；缺少交易时间的本人流水单独计数，供 UI 明确提示"未纳入统计"，
     * 避免静默丢弃造成统计口径不完整。
     */
    private static OwnRecords filterOwnRecords(List<TransactionRecord> allRecords, String person,
                                               Set<String> ownAccounts, Set<String> otherAccounts) {
        OwnRecords result = new OwnRecords();
        boolean accountBinding = !ownAccounts.isEmpty() || !otherAccounts.isEmpty();
        if (allRecords == null || (person.isEmpty() && !accountBinding)) return result;

        Map<String, Boolean> matchCache = new HashMap<>();
        for (TransactionRecord t : allRecords) {
            if (t == null) continue;
            String raw = t.nameClean != null && !t.nameClean.isEmpty()
                    ? t.nameClean
                    : (t.name != null ? t.name : "");
            Boolean matched = matchCache.get(raw);
            if (matched == null) {
                matched = !person.isEmpty() && person.equals(normalize(raw));
                matchCache.put(raw, matched);
            }
            boolean belongs;
            if (matched) {
                // 姓名一致，但账号命中了同名他人账户（且不是本人账户）→ 排除
                belongs = !(accountBinding && matchesAnyAccount(t, otherAccounts)
                        && !matchesAnyAccount(t, ownAccounts));
            } else {
                // 名称为空但账号命中本人账户 → 视为本人流水
                belongs = accountBinding && normalize(raw).isEmpty() && matchesAnyAccount(t, ownAccounts);
            }
            if (!belongs) continue;
            if (t.time == null) {
                result.timeMissing++;
                continue;
            }
            result.records.add(t);
        }
        return result;
    }

    /** 本人流水过滤结果：有效流水 + 无时间流水笔数 */
    private static final class OwnRecords {
        final List<TransactionRecord> records = new ArrayList<>();
        int timeMissing;
    }

    private static Set<String> normalizeAccounts(Set<String> accounts) {
        Set<String> normalized = new HashSet<>();
        if (accounts == null) return normalized;
        for (String account : accounts) {
            String s = AccountIdentityResolver.normalizeAccount(account);
            if (!s.isEmpty()) normalized.add(s);
        }
        return normalized;
    }

    private static boolean matchesAnyAccount(TransactionRecord t, Set<String> accounts) {
        if (accounts == null || accounts.isEmpty()) return false;
        String account = AccountIdentityResolver.normalizeAccount(
                t.accountClean != null ? t.accountClean : t.account);
        if (!account.isEmpty() && accounts.contains(account)) return true;
        String card = AccountIdentityResolver.normalizeAccount(
                t.cardClean != null ? t.cardClean : t.card);
        if (!card.isEmpty() && accounts.contains(card)) return true;
        if (t.previousAccounts != null) {
            for (String previous : t.previousAccounts) {
                String p = AccountIdentityResolver.normalizeAccount(previous);
                if (!p.isEmpty() && accounts.contains(p)) return true;
            }
        }
        return false;
    }

    /** 履历时间不详：起点缺失 / 非"至今"但终点缺失 / 终点早于起点 */
    private static boolean isTimeUnknown(ResumeEntry entry) {
        if (entry == null || entry.start == null) return true;
        if (!entry.ongoing && entry.end == null) return true;
        return entry.end != null && entry.end.isBefore(entry.start);
    }

    private static String timeUnknownMessage(int index, ResumeEntry entry) {
        String period = entry != null && entry.periodText != null && !entry.periodText.isEmpty()
                ? entry.periodText : "（原文为空）";
        String reason;
        if (entry == null || entry.start == null) {
            reason = "起始时间无法识别";
        } else if (entry.end != null && entry.end.isBefore(entry.start)) {
            reason = "结束时间早于起始时间";
        } else {
            reason = "结束时间无法识别";
        }
        return "第 " + index + " 段履历" + reason + "（" + period + "），按区间不详处理，未纳入统计";
    }

    private static List<String> overlapWarnings(List<IndexedEntry> entries) {
        List<String> warnings = new ArrayList<>();
        if (entries == null || entries.size() < 2) return warnings;
        List<IndexedEntry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator.comparing(e -> e.entry.start));
        for (int i = 0; i < sorted.size(); i++) {
            for (int j = i + 1; j < sorted.size(); j++) {
                IndexedEntry a = sorted.get(i);
                IndexedEntry b = sorted.get(j);
                if (!a.entry.ongoing && a.entry.end != null && b.entry.start.isAfter(a.entry.end)) {
                    continue;
                }
                warnings.add("履历时间重叠：第 " + a.index + " 段「" + periodText(a.entry)
                        + "」与第 " + b.index + " 段「" + periodText(b.entry) + "」");
            }
        }
        return warnings;
    }

    private static List<String> gapWarnings(List<IndexedEntry> entries) {
        List<String> warnings = new ArrayList<>();
        if (entries == null || entries.size() < 2) return warnings;
        List<IndexedEntry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator.comparing(e -> e.entry.start));
        for (int i = 1; i < sorted.size(); i++) {
            IndexedEntry prev = sorted.get(i - 1);
            IndexedEntry next = sorted.get(i);
            if (prev.entry.ongoing || prev.entry.end == null) continue;
            if (next.entry.start.isAfter(prev.entry.end.plusMonths(1))) {
                warnings.add("履历时间空档：第 " + prev.index + " 段「" + periodText(prev.entry)
                        + "」结束后至第 " + next.index + " 段「" + periodText(next.entry)
                        + "」开始前无履历记录");
            }
        }
        return warnings;
    }

    private static String periodText(ResumeEntry entry) {
        if (entry == null) return "";
        if (entry.periodText != null && !entry.periodText.isEmpty()) return entry.periodText;
        if (entry.start == null) return "时间不详";
        String start = entry.start.toString();
        if (entry.ongoing) return start + "-今";
        return entry.end != null ? start + "-" + entry.end : start + "-时间不详";
    }

    private static class IndexedEntry {
        final int index;
        final ResumeEntry entry;

        IndexedEntry(int index, ResumeEntry entry) {
            this.index = index;
            this.entry = entry;
        }
    }

    /** 每个对手方在本人流水中的最早出现时间 */
    private static Map<String, LocalDateTime> buildFirstSeenMap(List<TransactionRecord> own, String person) {
        Map<String, LocalDateTime> firstSeen = new HashMap<>();
        for (TransactionRecord t : own) {
            if (t == null || t.time == null) continue;
            String counterparty = normalize(counterpartyOf(t));
            if (counterparty.isEmpty() || counterparty.equals(person)) continue;
            LocalDateTime old = firstSeen.get(counterparty);
            if (old == null || t.time.isBefore(old)) firstSeen.put(counterparty, t.time);
        }
        return firstSeen;
    }

    /** 该任期内首次出现的对手方（按本段笔数降序，其次按名称） */
    private static List<String> firstSeenWithin(List<TransactionRecord> records,
                                                Map<String, LocalDateTime> firstSeen,
                                                ResumeEntry entry) {
        Map<String, Integer> counts = new HashMap<>();
        for (TransactionRecord t : records) {
            String counterparty = normalize(counterpartyOf(t));
            if (counterparty.isEmpty()) continue;
            LocalDateTime first = firstSeen.get(counterparty);
            if (first == null || !inRange(entry, first)) continue;
            counts.merge(counterparty, 1, Integer::sum);
        }
        List<String> names = new ArrayList<>(counts.keySet());
        names.sort(Comparator.comparing((String n) -> counts.get(n)).reversed()
                .thenComparing(n -> n));
        return names;
    }

    /**
     * 关注名单往来汇总：每段任期与关注对象（姓名/单位）的往来笔数与金额。
     * 匹配规则：对手方与关注项相等，或包含关注项（支持单位简称）。
     */
    public Map<ResumeEntry, WatchlistHit> summarizeWatchlist(TenureProfile profile,
                                                             Collection<String> watchlist) {
        Map<ResumeEntry, WatchlistHit> result = new LinkedHashMap<>();
        if (profile == null) return result;

        Map<String, String> watchNames = new LinkedHashMap<>();
        if (watchlist != null) {
            for (String raw : watchlist) {
                String key = normalize(raw);
                if (!key.isEmpty() && !watchNames.containsKey(key)) {
                    watchNames.put(key, safe(raw));
                }
            }
        }

        for (Segment segment : profile.getSegments()) {
            if (segment.timeUnknown || watchNames.isEmpty()) {
                result.put(segment.entry, new WatchlistHit(0, BigDecimal.ZERO, new ArrayList<>()));
                continue;
            }
            int count = 0;
            BigDecimal amount = BigDecimal.ZERO;
            Set<String> matched = new LinkedHashSet<>();
            for (TransactionRecord t : segment.records) {
                String counterparty = normalize(counterpartyOf(t));
                if (counterparty.isEmpty()) continue;
                for (Map.Entry<String, String> watch : watchNames.entrySet()) {
                    String key = watch.getKey();
                    if (counterparty.equals(key) || counterparty.contains(key)) {
                        count++;
                        amount = amount.add(amountOf(t));
                        matched.add(watch.getValue());
                        break;
                    }
                }
            }
            result.put(segment.entry, new WatchlistHit(count, amount, new ArrayList<>(matched)));
        }
        return result;
    }

    /**
     * 每段任期的风险汇总：异常笔数、异常密度与风险等级。
     * 分值 = 异常权重（按风险等级，复用 {@link RiskLevel} 层级）× 15 + 密度分（上限 30）。
     */
    public Map<ResumeEntry, SegmentRisk> assessSegmentRisks(
            TenureProfile profile, List<AnomalyDetector.AnomalyTransaction> anomalies) {
        Map<ResumeEntry, SegmentRisk> result = new LinkedHashMap<>();
        if (profile == null) return result;

        for (Segment segment : profile.getSegments()) {
            if (segment.timeUnknown) {
                result.put(segment.entry, new SegmentRisk(0, 0, 0,
                        RiskLevel.LOW.getDescription(), RiskLevel.LOW.getColor()));
                continue;
            }
            int count = 0;
            int highRiskCount = 0;
            int weighted = 0;
            if (anomalies != null) {
                for (AnomalyDetector.AnomalyTransaction anomaly : anomalies) {
                    if (anomaly == null || anomaly.getTime() == null) continue;
                    if (!belongsTo(anomaly, profile.getPerson())) continue;
                    if (!inRange(segment.entry, anomaly.getTime())) continue;
                    count++;
                    int weight = riskWeight(anomaly.getRiskLevel());
                    if (weight >= 3) highRiskCount++;
                    weighted += weight;
                }
            }
            double density = segment.stats.recordCount > 0
                    ? count * 100.0 / segment.stats.recordCount : 0;
            int densityScore = (int) Math.min(30, Math.round(density));
            int score = Math.min(100, weighted * 15 + densityScore);
            RiskLevel level = RiskLevel.fromScore(score);
            result.put(segment.entry, new SegmentRisk(count, highRiskCount, density, score,
                    level.getDescription(), level.getColor()));
        }
        return result;
    }

    /** 高/极高风险等级判定（与风险权重口径一致） */
    public static boolean isHighRisk(String riskLevel) {
        return riskWeight(riskLevel) >= 3;
    }

    /** 异常风险等级权重：低=1、中=2、高=3、极高/严重=4（UI 排序与高优判定统一复用） */
    public static int riskWeight(String riskLevel) {
        String risk = safe(riskLevel);
        if (risk.contains("极高") || risk.contains("严重") || risk.contains("CRITICAL")) return 4;
        if (risk.contains("高") || risk.contains("HIGH")) return 3;
        if (risk.contains("中") || risk.contains("MEDIUM")) return 2;
        return 1;
    }

    private static TreeMap<YearMonth, List<TransactionRecord>> groupByMonth(List<TransactionRecord> records) {
        TreeMap<YearMonth, List<TransactionRecord>> buckets = new TreeMap<>();
        for (TransactionRecord t : records) {
            buckets.computeIfAbsent(YearMonth.from(t.time), k -> new ArrayList<>()).add(t);
        }
        return buckets;
    }

    private static Stats computeStats(List<TransactionRecord> records, String person, BigDecimal largeThreshold,
                                      Set<String> salaryCps) {
        Stats stats = new Stats();
        Set<String> counterparties = new HashSet<>();
        Set<YearMonth> months = new HashSet<>();
        boolean countLarge = largeThreshold != null && largeThreshold.signum() > 0;

        for (TransactionRecord t : records) {
            if (t == null) continue;
            stats.recordCount++;
            BigDecimal amount = amountOf(t);
            String counterparty = normalize(counterpartyOf(t));
            boolean selfTransfer = !counterparty.isEmpty() && counterparty.equals(person);
            boolean inflow = isInflow(t);
            boolean outflow = isOutflow(t);
            if (inflow) {
                stats.income = stats.income.add(amount);
                if (!selfTransfer) {
                    stats.externalIncome = stats.externalIncome.add(amount);
                    if (salaryCps != null && salaryCps.contains(counterparty)) {
                        stats.salaryIncome = stats.salaryIncome.add(amount);
                    }
                    if (countLarge && amount.compareTo(largeThreshold) >= 0) {
                        stats.largeNetInflow = stats.largeNetInflow.add(amount);
                    }
                }
            } else if (outflow) {
                stats.expense = stats.expense.add(amount);
                if (!selfTransfer) {
                    stats.externalExpense = stats.externalExpense.add(amount);
                    if (countLarge && amount.compareTo(largeThreshold) >= 0) {
                        stats.largeNetInflow = stats.largeNetInflow.subtract(amount);
                    }
                }
            }
            if (isCash(t)) {
                if (inflow) stats.cashIn = stats.cashIn.add(amount);
                else if (outflow) stats.cashOut = stats.cashOut.add(amount);
            }
            if (!counterparty.isEmpty() && !selfTransfer) {
                counterparties.add(counterparty);
            }
            if (countLarge && amount.compareTo(largeThreshold) >= 0) {
                stats.largeCount++;
            }
            if (t.time != null) months.add(YearMonth.from(t.time));
        }
        stats.counterpartyCount = counterparties.size();
        stats.activeMonths = months.size();
        // 可疑对手方：排除薪资来源和支付通道（微信/支付宝等）
        for (String cp : counterparties) {
            if (salaryCps != null && salaryCps.contains(cp)) continue;
            if (SalaryDetector.isPaymentPlatform(cp)) continue;
            stats.suspiciousCounterpartyCount++;
        }
        return stats;
    }

    /**
     * 把某个 KPI 数值还原为具体流水，判定条件与 {@link #computeStats} 完全一致，
     * 保证弹窗内流水合计能对上 KPI 数字。
     *
     * @param profile 当前画像（提供本人姓名、薪资对手方、大额阈值）
     * @param segment 任期；null 或时间不详时返回空列表
     */
    public static List<TransactionRecord> kpiRecords(TenureProfile profile, Segment segment, KpiType type) {
        List<TransactionRecord> result = new ArrayList<>();
        if (profile == null || segment == null || segment.records == null || type == null) return result;
        String person = normalize(profile.getPerson());
        Set<String> salaryCps = profile.getSalaryCounterparties();
        Map<Integer, BigDecimal> classifiedSalary = profile.getClassifiedSalaryRows();
        BigDecimal threshold = profile.getLargeThreshold();
        boolean countLarge = threshold != null && threshold.signum() > 0;

        for (TransactionRecord t : segment.records) {
            if (t == null) continue;
            BigDecimal amount = amountOf(t);
            String counterparty = normalize(counterpartyOf(t));
            boolean selfTransfer = !counterparty.isEmpty() && counterparty.equals(person);
            boolean inflow = isInflow(t);
            boolean outflow = isOutflow(t);
            switch (type) {
                case NET_INCOME:
                    if (inflow && !selfTransfer) result.add(t);
                    break;
                case NET_EXPENSE:
                    if (outflow && !selfTransfer) result.add(t);
                    break;
                case SALARY:
                    if (classifiedSalary != null) {
                        // 分类口径：SUB_SALARY 已保证转入，且覆盖"空对手方+备注型工资"
                        if (t.sourceRowIndex >= 0 && classifiedSalary.containsKey(t.sourceRowIndex)) {
                            result.add(t);
                        }
                    } else if (inflow && !selfTransfer && salaryCps != null
                            && salaryCps.contains(counterparty)) {
                        result.add(t);
                    }
                    break;
                case CASH_IN:
                    if (isCash(t) && inflow) result.add(t);
                    break;
                case CASH_OUT:
                    if (isCash(t) && outflow) result.add(t);
                    break;
                case LARGE_NET:
                    if (countLarge && !selfTransfer && amount.compareTo(threshold) >= 0) result.add(t);
                    break;
                default:
                    break;
            }
        }
        return result;
    }

    /**
     * 用分类口径覆盖各任期与区间外的工资收入：仅当分类结果属于当前人员时生效。
     * 逐段按原始行号汇总，保证每段 KPI 与下钻明细都能对齐分类出口（含无对手方的备注型工资）。
     */
    public static void applyClassifiedSalary(TenureProfile profile, String person,
                                             TransactionCategoryAnalyzer.Summary summary) {
        if (profile == null || summary == null || person == null) return;
        String summaryPerson = summary.person;
        if (summaryPerson != null && !summaryPerson.trim().isEmpty()
                && !normalize(summaryPerson).equals(normalize(person))) {
            return;
        }
        Map<Integer, BigDecimal> salaryRows = new HashMap<>();
        for (TransactionCategoryAnalyzer.PeriodRecord pr : summary.periodRecords) {
            if (!TransactionCategoryAnalyzer.SUB_SALARY.equals(pr.sub) || !pr.income) continue;
            if (pr.record == null || pr.record.sourceRowIndex < 0) continue;
            BigDecimal amount = pr.amount != null ? pr.amount : BigDecimal.ZERO;
            salaryRows.merge(pr.record.sourceRowIndex, amount, BigDecimal::add);
        }
        profile.setClassifiedSalaryRows(salaryRows);
        for (Segment segment : profile.getSegments()) {
            if (segment == null || segment.timeUnknown || segment.stats == null) continue;
            segment.stats.salaryIncome = sumClassifiedSalary(segment.records, salaryRows);
        }
        Stats outStats = profile.getOutOfRangeStats();
        if (outStats != null) {
            outStats.salaryIncome = sumClassifiedSalary(profile.getOutOfRangeRecords(), salaryRows);
        }
    }

    private static BigDecimal sumClassifiedSalary(List<TransactionRecord> records,
                                                  Map<Integer, BigDecimal> salaryRows) {
        BigDecimal sum = BigDecimal.ZERO;
        if (records == null) return sum;
        for (TransactionRecord t : records) {
            if (t == null || t.sourceRowIndex < 0) continue;
            BigDecimal amount = salaryRows.get(t.sourceRowIndex);
            if (amount != null) sum = sum.add(amount);
        }
        return sum;
    }

    /** 可疑对手方名单：与疑似对手方计数同一口径，附笔数、转入、转出与该对手方的详情流水 */
    public static List<CounterpartySummary> suspiciousCounterparties(TenureProfile profile, Segment segment) {
        List<CounterpartySummary> result = new ArrayList<>();
        if (profile == null || segment == null || segment.records == null) return result;
        String person = normalize(profile.getPerson());
        Set<String> salaryCps = profile.getSalaryCounterparties();
        Map<String, CounterpartySummary> byName = new LinkedHashMap<>();

        for (TransactionRecord t : segment.records) {
            if (t == null) continue;
            String counterparty = normalize(counterpartyOf(t));
            if (counterparty.isEmpty() || counterparty.equals(person)) continue;
            if (salaryCps != null && salaryCps.contains(counterparty)) continue;
            if (SalaryDetector.isPaymentPlatform(counterparty)) continue;
            CounterpartySummary summary = byName.computeIfAbsent(counterparty, CounterpartySummary::new);
            summary.add(t);
        }
        result.addAll(byName.values());
        result.sort(Comparator.comparing((CounterpartySummary s) -> s.totalAmount()).reversed());
        return result;
    }

    /** 可疑对手方汇总：名单展示与二级流水下钻共用 */
    public static class CounterpartySummary {
        public final String name;
        public int count;
        public BigDecimal inAmount = BigDecimal.ZERO;
        public BigDecimal outAmount = BigDecimal.ZERO;
        public final List<TransactionRecord> records = new ArrayList<>();

        CounterpartySummary(String name) {
            this.name = name;
        }

        void add(TransactionRecord t) {
            count++;
            BigDecimal amount = amountOf(t);
            if (isInflow(t)) inAmount = inAmount.add(amount);
            else if (isOutflow(t)) outAmount = outAmount.add(amount);
            records.add(t);
        }

        public BigDecimal totalAmount() {
            return inAmount.add(outAmount);
        }
    }

    /**
     * 全量本人流水维度判定薪资对手方，供各任期与区间外统计复用。
     * <p>
     * 先用 SalaryDetector.isSalaryCandidateName 做名字预筛，再对候选对手方聚合统计后跑
     * {@link SalaryDetector#isSuspectedSalary}，最终拿到一组"薪资来源"对手方名。
     */
    private static Set<String> detectSalaryCounterparties(List<TransactionRecord> own, String person) {
        Map<String, long[]> counters = new HashMap<>();     // name -> [count, incomeCent, expenseCent]
        Map<String, Set<String>> monthsMap = new HashMap<>();
        for (TransactionRecord t : own) {
            if (t == null || t.time == null) continue;
            String counterparty = normalize(counterpartyOf(t));
            if (counterparty.isEmpty() || counterparty.equals(person)) continue;
            if (!SalaryDetector.isSalaryCandidateName(counterparty)) continue;
            long[] c = counters.computeIfAbsent(counterparty, k -> new long[3]);
            c[0]++;
            BigDecimal amt = amountOf(t);
            // 以分为单位累计，longValue() 直接截断会丢掉角分
            long amtCent = amt.movePointRight(2).longValue();
            if (isInflow(t)) c[1] += amtCent;
            else if (isOutflow(t)) c[2] += amtCent;
            String ym = t.time.getYear() + "-" + t.time.getMonthValue();
            monthsMap.computeIfAbsent(counterparty, k -> new HashSet<>()).add(ym);
        }
        Set<String> salary = new HashSet<>();
        for (Map.Entry<String, long[]> e : counters.entrySet()) {
            long[] c = e.getValue();
            // 分换算回元后交给薪资判定
            BigDecimal income = BigDecimal.valueOf(c[1]).movePointLeft(2);
            BigDecimal expense = BigDecimal.valueOf(c[2]).movePointLeft(2);
            if (SalaryDetector.isSuspectedSalary(e.getKey(), (int) c[0], income, expense, monthsMap.get(e.getKey()))) {
                salary.add(e.getKey());
            }
        }
        return salary;
    }

    /** 现金交易判定：统一口径见 {@link TransactionClassifier#isCash} */
    private static boolean isCash(TransactionRecord t) {
        return TransactionClassifier.isCash(t);
    }

    private static boolean inRange(ResumeEntry entry, java.time.LocalDateTime time) {
        if (entry == null || time == null || isTimeUnknown(entry)) return false;
        YearMonth ym = YearMonth.from(time);
        if (ym.isBefore(entry.start)) return false;
        if (!entry.ongoing && entry.end != null && ym.isAfter(entry.end)) return false;
        return true;
    }

    private static boolean belongsTo(AnomalyDetector.AnomalyTransaction anomaly, String person) {
        String name = normalize(anomaly.getName());
        // 异常若未带姓名，则视为目标人员自身（异常池本就按人员产出）
        return name.isEmpty() || name.equals(person);
    }

    private static OverlayItem toItem(TransactionRecord t, String badge) {
        return new OverlayItem(t.time, amountOf(t), counterpartyOf(t), debitCreditOf(t),
                badge, "", t.originalRow, isCash(t));
    }

    private static BigDecimal amountOf(TransactionRecord t) {
        return TransactionClassifier.amountAbs(t);
    }

    private static boolean isInflow(TransactionRecord t) {
        return TransactionClassifier.isInflow(t);
    }

    private static boolean isOutflow(TransactionRecord t) {
        return TransactionClassifier.isOutflow(t);
    }

    private static String debitCreditOf(TransactionRecord t) {
        return TransactionClassifier.debitCreditOf(t);
    }

    private static String counterpartyOf(TransactionRecord t) {
        if (t.counterpartyClean != null) return t.counterpartyClean;
        return safe(t.counterparty);
    }

    private static String tradeTypeOf(TransactionRecord t) {
        return safe(t.tradeType);
    }

    private static String summaryOf(TransactionRecord t) {
        return t.summaryClean != null ? t.summaryClean : safe(t.summary);
    }

    private static String safe(String s) {
        return s != null ? s.trim() : "";
    }

    /** 归一化姓名：去空白（含全角空格、零宽字符）+ 去括号注释 */
    private static String normalize(String s) {
        if (s == null) return "";
        String trimmed = WS_PATTERN.matcher(s.trim()).replaceAll("");
        String stripped = ANNOTATION_PATTERN.matcher(trimmed).replaceAll("");
        return stripped.isEmpty() ? trimmed : stripped;
    }
}
