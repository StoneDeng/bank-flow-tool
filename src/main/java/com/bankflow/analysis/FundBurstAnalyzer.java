package com.bankflow.analysis;

import com.bankflow.config.AppConfig;
import com.bankflow.model.BurstPeriod;
import com.bankflow.model.TransactionRecord;
import com.bankflow.util.TransactionClassifier;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 企业资金爆发期识别。
 * <p>
 * 不做固定周期（月/季）平摊，而是以「大额进账」为事件源：
 * 相邻大额进账间隔不超过 {@link AppConfig#BURST_GAP_DAYS} 天、且单段跨度不超过 {@link AppConfig#BURST_MAX_SPAN_DAYS} 天的，聚为一段爆发期。
 * 每段附带区间进出汇总、主要对手方、进账后快速转出比例，用于判断「过账 / 白手套」特征。
 * <p>
 * 只统计当前主体的本方流水（由调用方传入 store.getSubjectTransactions()）。
 */
public final class FundBurstAnalyzer {

    /** 默认大额口径：单笔进账 ≥ 50 万（口径与权重统一定义在 AppConfig） */
    public static final BigDecimal DEFAULT_LARGE_THRESHOLD = BigDecimal.valueOf(AppConfig.BURST_LARGE_THRESHOLD);

    /** 整数金额判定单位：整万 */
    private static final BigDecimal WAN = new BigDecimal("10000");

    /** 理财产品代码：4 位以上字母数字组合，取最长且含数字者（与 FundFlowAnalyzer 理财过桥配对口径一致） */
    private static final Pattern PRODUCT_CODE_PATTERN = Pattern.compile("[A-Za-z0-9]{4,}");
    /** 理财通道在对手方聚合中的键前缀，用于和为实体对手方的回流区分 */
    private static final String WEALTH_KEY_PREFIX = "理财:";

    /**
     * 非经营性质的资金往来关键词（保证金、退款冲正、结息等），不参与爆发期识别。
     * <p>
     * 注意：理财申购/赎回不剔除——实务中常见「把资金放进理财过一道再赎回」的过桥/洗白手法，
     * 申购为转出、赎回为进账，正是资金闭环的一部分，剔除反而会把可疑链条洗成正常经营。
     */
    private static final String[] NON_ECONOMIC_KEYWORDS = {
            "保证金", "退汇", "冲正", "退款", "退货",
            "结息", "利息", "内部划转", "资金归集"
    };

    private FundBurstAnalyzer() {}

    public static List<BurstPeriod> analyze(List<TransactionRecord> transactions) {
        return analyze(transactions, null);
    }

    /**
     * 自适应大额口径（仅用于「自适应」档）：取主体进账 P95 × 20%，下限 50 万、上限 1000 万。
     * 只对超大型主体抬高门槛以减少日常经营噪音，不会低于默认 50 万。
     */
    public static BigDecimal resolveThreshold(List<TransactionRecord> transactions) {
        if (transactions == null || transactions.isEmpty()) return DEFAULT_LARGE_THRESHOLD;
        Set<String> self = selfAccounts(transactions);
        List<BigDecimal> amounts = new ArrayList<>();
        for (TransactionRecord t : transactions) {
            if (t == null || t.getTime() == null || t.getAbsoluteAmount() == null) continue;
            if (!TransactionClassifier.isInflow(t)) continue;
            if (isNoise(t, self)) continue;
            amounts.add(t.getAbsoluteAmount());
        }
        if (amounts.size() < AppConfig.BURST_ADAPTIVE_MIN_SAMPLE) return DEFAULT_LARGE_THRESHOLD;
        amounts.sort(Comparator.naturalOrder());
        int idx = (int) Math.floor(0.95 * (amounts.size() - 1));
        BigDecimal p95 = amounts.get(idx);
        BigDecimal value = p95.multiply(BigDecimal.valueOf(AppConfig.BURST_ADAPTIVE_P95_RATIO));
        if (value.compareTo(DEFAULT_LARGE_THRESHOLD) < 0) value = DEFAULT_LARGE_THRESHOLD;
        BigDecimal cap = BigDecimal.valueOf(AppConfig.BURST_LARGE_THRESHOLD_CAP);
        if (value.compareTo(cap) > 0) value = cap;
        return value.setScale(0, java.math.RoundingMode.HALF_UP);
    }

    /**
     * @param transactions 当前主体的本方流水
     * @param threshold    大额进账口径（单笔金额下限）；null 或 ≤0 时使用自适应口径
     */
    public static List<BurstPeriod> analyze(List<TransactionRecord> transactions, BigDecimal threshold) {
        List<BurstPeriod> result = new ArrayList<>();
        if (transactions == null || transactions.isEmpty()) return result;

        BigDecimal limit = threshold != null && threshold.signum() > 0
                ? threshold : resolveThreshold(transactions);

        Set<String> self = selfAccounts(transactions);
        List<TransactionRecord> all = new ArrayList<>();
        List<TransactionRecord> largeInflows = new ArrayList<>();
        List<TransactionRecord> outflows = new ArrayList<>();
        for (TransactionRecord t : transactions) {
            if (t == null || t.getTime() == null || t.getAbsoluteAmount() == null) continue;
            if (isNoise(t, self)) continue; // 同名互转 / 保证金退款结息等不进任何统计（理财申赎保留）
            all.add(t);
            if (TransactionClassifier.isInflow(t)) {
                if (t.getAbsoluteAmount().compareTo(limit) >= 0) {
                    largeInflows.add(t);
                }
            } else {
                outflows.add(t);
            }
        }
        if (largeInflows.isEmpty()) return result;

        Comparator<TransactionRecord> byTime = Comparator.comparing(TransactionRecord::getTime);
        all.sort(byTime);
        largeInflows.sort(byTime);
        outflows.sort(byTime);

        // 主体全部进账（噪声剔除后），用于计算单段大额进账在主体资金盘中的量级占比
        BigDecimal subjectInflow = BigDecimal.ZERO;
        for (TransactionRecord t : all) {
            if (TransactionClassifier.isInflow(t)) subjectInflow = subjectInflow.add(t.getAbsoluteAmount());
        }

        // 1) 按「相邻间隔 + 段内跨度」把大额进账聚成候选区间
        List<int[]> ranges = new ArrayList<>();
        int startIdx = 0;
        for (int i = 1; i <= largeInflows.size(); i++) {
            boolean cut = i == largeInflows.size();
            if (!cut) {
                long gap = Duration.between(largeInflows.get(i - 1).getTime(),
                        largeInflows.get(i).getTime()).toDays();
                long span = Duration.between(largeInflows.get(startIdx).getTime(),
                        largeInflows.get(i).getTime()).toDays();
                cut = gap > AppConfig.BURST_GAP_DAYS || span > AppConfig.BURST_MAX_SPAN_DAYS;
            }
            if (cut) {
                ranges.add(new int[]{startIdx, i - 1});
                startIdx = i;
            }
        }

        // 2) 逐区间归因，过滤掉不成段的零散大额进账
        // 单次扫描预聚合：段尾延伸、段内流水归桶、段内转出切片均随时间单调推进，
        // 避免「每段都从头全量扫描」的 O(区间数 × 流水数) 开销
        int rangeCount = ranges.size();
        LocalDate[] rangeFrom = new LocalDate[rangeCount];
        LocalDate[] rangeTo = new LocalDate[rangeCount];
        int traceEndPtr = 0; // outflows 单调指针：段尾延伸只看末笔进账之后的转出
        for (int r = 0; r < rangeCount; r++) {
            List<TransactionRecord> items = largeInflows.subList(ranges.get(r)[0], ranges.get(r)[1] + 1);
            LocalDate from = items.get(0).getTime().toLocalDate();
            LocalDate to = items.get(items.size() - 1).getTime().toLocalDate();

            // 段尾纳入该批进账 7 天内的转出：避免「进账在段内、转出在段外」把闭环切断
            LocalDateTime lastInflowTime = items.get(items.size() - 1).getTime();
            LocalDate traceEnd = lastInflowTime.toLocalDate().plusDays(AppConfig.BURST_TRACE_WINDOW_DAYS);
            while (traceEndPtr < outflows.size()
                    && !outflows.get(traceEndPtr).getTime().isAfter(lastInflowTime)) traceEndPtr++;
            for (int k = traceEndPtr; k < outflows.size(); k++) {
                LocalDate day = outflows.get(k).getTime().toLocalDate();
                if (day.isAfter(traceEnd)) break; // outflows 已按时间升序
                if (day.isAfter(to)) to = day;
            }
            rangeFrom[r] = from;
            rangeTo[r] = to;
        }

        // 单次遍历把流水累加到各区间桶（段按时间有序；跨度截断可能使段尾延伸与下一段重叠，重叠时双计与原口径一致）
        List<List<TransactionRecord>> rangeTxns = new ArrayList<>(rangeCount);
        for (int r = 0; r < rangeCount; r++) rangeTxns.add(new ArrayList<>());
        int firstRange = 0;
        for (TransactionRecord t : all) {
            LocalDate day = t.getTime().toLocalDate();
            while (firstRange < rangeCount && rangeTo[firstRange].isBefore(day)) firstRange++;
            for (int r = firstRange; r < rangeCount && !rangeFrom[r].isAfter(day); r++) {
                rangeTxns.get(r).add(t);
            }
        }

        // 理财赎回按产品代码归集一次，供各段过桥回流复用（赎回可能在段外，必须用主体全量流水）
        Map<String, List<TransactionRecord>> wealthRedemptions = new HashMap<>();
        for (TransactionRecord t : all) {
            if (!TransactionClassifier.isInflow(t)) continue;
            String code = wealthCode(t);
            if (code == null) continue;
            wealthRedemptions.computeIfAbsent(code, k -> new ArrayList<>()).add(t);
        }

        int outSliceLo = 0; // outflows 单调指针：段内配对/追溯只关心首笔进账之后、末笔进账+窗口之前的转出
        int outSliceHi = 0;
        for (int r = 0; r < rangeCount; r++) {
            int[] range = ranges.get(r);
            List<TransactionRecord> items = largeInflows.subList(range[0], range[1] + 1);
            LocalDateTime firstInflowTime = items.get(0).getTime();
            LocalDateTime sliceEnd = items.get(items.size() - 1).getTime()
                    .plusDays(Math.max(AppConfig.BURST_TRACE_WINDOW_DAYS, AppConfig.BURST_MATCH_WINDOW_DAYS));
            while (outSliceLo < outflows.size()
                    && !outflows.get(outSliceLo).getTime().isAfter(firstInflowTime)) outSliceLo++;
            if (outSliceHi < outSliceLo) outSliceHi = outSliceLo;
            while (outSliceHi < outflows.size()
                    && !outflows.get(outSliceHi).getTime().isAfter(sliceEnd)) outSliceHi++;

            BurstPeriod period = buildPeriod(items, rangeFrom[r], rangeTo[r], rangeTxns.get(r),
                    outflows.subList(outSliceLo, outSliceHi), subjectInflow, wealthRedemptions);
            if (period.getLargeCount() >= AppConfig.BURST_MIN_LARGE_COUNT
                    || period.getLargeInflowTotal().compareTo(BigDecimal.valueOf(AppConfig.BURST_MIN_LARGE_TOTAL)) >= 0) {
                result.add(period);
            }
        }

        // 3) 展示全部爆发期，按时间顺序排序
        result.sort(Comparator.comparing(BurstPeriod::getStart));
        return result;
    }

    private static BurstPeriod buildPeriod(List<TransactionRecord> largeInflows, LocalDate from, LocalDate to,
                                           List<TransactionRecord> periodTxns, List<TransactionRecord> outflows,
                                           BigDecimal subjectInflow,
                                           Map<String, List<TransactionRecord>> wealthRedemptions) {
        BurstPeriod period = new BurstPeriod(from, to);

        // 区间进出汇总（含小额流水，反映整段资金活跃度），按「对手方 / 理财产品代码」归集进/出
        // periodTxns 由调用方单次扫描预先按 [from,to] 归桶，无需在此重复过滤
        Map<String, Double> inflowByCp = new HashMap<>();
        Map<String, Double> outflowByCp = new HashMap<>();
        List<TransactionRecord> wealthBuys = new ArrayList<>();
        int txnCount = 0;
        for (TransactionRecord t : periodTxns) {
            txnCount++;
            double amt = t.getAbsoluteAmount().doubleValue();
            String key = channelKey(t);
            if (TransactionClassifier.isInflow(t)) {
                period.addInflow(t.getAbsoluteAmount());
                inflowByCp.merge(key, amt, Double::sum);
            } else {
                period.addOutflow(t.getAbsoluteAmount());
                outflowByCp.merge(key, amt, Double::sum);
                // 理财申购走「通道」逻辑：赎回可能发生在段外（持有期可达一年）
                if (key.startsWith(WEALTH_KEY_PREFIX)) wealthBuys.add(t);
            }
        }
        period.setTransactionCount(txnCount);

        // 大额进账明细、对手方归因、快速转出比例
        Map<String, BurstPeriod.CounterpartyAmount> counterparties = new LinkedHashMap<>();
        int traceBase = 0; // outflows 单调指针：进账按时间升序，首笔去向搜索起点只前进
        for (TransactionRecord t : largeInflows) {
            period.addLargeInflow(t);

            String key = cpKey(t.getCounterparty());
            counterparties.computeIfAbsent(key, BurstPeriod.CounterpartyAmount::new)
                    .add(t.getAbsoluteAmount());

            // 进账之后最先流向谁（7 天内首笔 ≥ 进账额 10% 的转出）
            while (traceBase < outflows.size() && !outflows.get(traceBase).getTime().isAfter(t.getTime())) traceBase++;
            period.addOutflowTrace(findFirstOutflow(outflows, t, traceBase));
        }

        List<BurstPeriod.CounterpartyAmount> tops = new ArrayList<>(counterparties.values());
        tops.sort((a, b) -> b.getAmount().compareTo(a.getAmount()));
        period.setTopCounterparties(tops.size() > AppConfig.BURST_TOP_COUNTERPARTIES
                ? new ArrayList<>(tops.subList(0, AppConfig.BURST_TOP_COUNTERPARTIES)) : tops);

        BigDecimal total = period.getLargeInflowTotal();

        // 转出按时间先进先出扣减：一笔转出只归属一笔进账，避免多笔进账窗口重叠时重复配对
        // （旧口径下 10 笔进账 + 同一笔转出可让每笔都"配对成功"，配对率虚高到 100%）
        int outflowCount = outflows.size();
        double[] remainingOut = new double[outflowCount];
        for (int i = 0; i < outflowCount; i++) {
            BigDecimal amt = outflows.get(i).getAbsoluteAmount();
            remainingOut[i] = amt != null ? amt.doubleValue() : 0;
        }
        BigDecimal fastSameDay = BigDecimal.ZERO;
        BigDecimal fast3Day = BigDecimal.ZERO;
        BigDecimal matchedTotal = BigDecimal.ZERO;
        int roundCount = 0;
        int firstCandidate = 0;
        for (TransactionRecord inflow : largeInflows) {
            LocalDateTime inflowTime = inflow.getTime();
            LocalDateTime sameDayEnd = inflowTime.toLocalDate().atTime(23, 59, 59);
            LocalDateTime until = inflowTime.plusDays(AppConfig.BURST_MATCH_WINDOW_DAYS);
            BigDecimal inflowAmt = inflow.getAbsoluteAmount();
            BigDecimal need = inflowAmt;
            BigDecimal matchedThis = BigDecimal.ZERO;
            BigDecimal sameDayThis = BigDecimal.ZERO;

            while (firstCandidate < outflowCount
                    && (!outflows.get(firstCandidate).getTime().isAfter(inflowTime)
                        || remainingOut[firstCandidate] <= 0)) {
                firstCandidate++;
            }
            for (int j = firstCandidate; j < outflowCount; j++) {
                TransactionRecord o = outflows.get(j);
                LocalDateTime time = o.getTime();
                if (time.isAfter(until)) break; // 已按时间升序，超出 3 日窗口即可停
                double left = remainingOut[j];
                if (left <= 0) continue;
                double take = Math.min(left, need.doubleValue());
                if (take <= 0) continue;
                remainingOut[j] = left - take;
                BigDecimal taken = BigDecimal.valueOf(take);
                need = need.subtract(taken);
                matchedThis = matchedThis.add(taken);
                if (!time.isAfter(sameDayEnd)) sameDayThis = sameDayThis.add(taken);
                if (need.signum() <= 0) break;
            }
            fastSameDay = fastSameDay.add(sameDayThis);
            fast3Day = fast3Day.add(matchedThis);
            if (inflowAmt.signum() > 0) {
                double ratioThis = matchedThis.doubleValue() / inflowAmt.doubleValue();
                if (ratioThis >= AppConfig.BURST_MATCH_MIN_RATIO - 1e-9) matchedTotal = matchedTotal.add(inflowAmt);
            }
            if (isRoundWan(inflowAmt)) roundCount++;
        }
        if (total.signum() > 0) {
            period.setFastOutSameDayRatio(fastSameDay.doubleValue() / total.doubleValue());
            period.setFastOut3DayRatio(fast3Day.doubleValue() / total.doubleValue());
            period.setMatchedFastOutRatio(matchedTotal.doubleValue() / total.doubleValue());
        }
        period.setRoundAmountRatio((double) roundCount / largeInflows.size());

        // 净流出率：整段转出 ÷ 整段进账（段内含大额进账，进账额必大于 0，仍兜底判零）
        if (period.getInflowTotal().signum() > 0) {
            period.setNetOutflowRatio(period.getOutflowTotal().doubleValue()
                    / period.getInflowTotal().doubleValue());
        }

        // 回流率 = (转出又回到本段进账对手方的金额 + 理财同产品申购→赎回回流金额) ÷ 段内转出总额
        double backflow = 0;
        for (Map.Entry<String, Double> e : outflowByCp.entrySet()) {
            if (e.getKey().startsWith(WEALTH_KEY_PREFIX)) continue; // 理财通道单独跨期配对
            Double inflowAmt = inflowByCp.get(e.getKey());
            if (inflowAmt == null) continue;
            backflow += Math.min(e.getValue(), inflowAmt);
        }
        backflow += wealthBridge(wealthBuys, wealthRedemptions);
        double outflowSum = period.getOutflowTotal().doubleValue();
        period.setBackflowRatio(outflowSum > 0 ? backflow / outflowSum : 0);

        // 进账对手方集中度 HHI：Σ(各对手方进账占比²)，1 表示全部钱来自同一对手方
        double inflowSum = period.getInflowTotal().doubleValue();
        double hhi = 0;
        if (inflowSum > 0) {
            for (double v : inflowByCp.values()) {
                double share = v / inflowSum;
                hhi += share * share;
            }
        }
        period.setTopInflowHhi(hhi);

        // 综合风险分 0-100（只用于段间排序，不作为定性结论）
        double scale = subjectInflow != null && subjectInflow.signum() > 0
                ? period.getLargeInflowTotal().doubleValue() / subjectInflow.doubleValue() : 0;
        double risk = 100 * (AppConfig.BURST_RISK_W_SCALE * clamp01(scale)
                + AppConfig.BURST_RISK_W_NET_OUT * clamp01(period.getNetOutflowRatio())
                + AppConfig.BURST_RISK_W_MATCHED * period.getMatchedFastOutRatio()
                + AppConfig.BURST_RISK_W_ROUND * period.getRoundAmountRatio()
                + AppConfig.BURST_RISK_W_HHI * period.getTopInflowHhi()
                + AppConfig.BURST_RISK_W_BACKFLOW * period.getBackflowRatio());
        period.setRiskScore(risk);
        return period;
    }

    /** 对手方展示键：空对手方统一归为「未知对手方」，其余去首尾空白 */
    private static String cpKey(String counterparty) {
        return counterparty == null || counterparty.trim().isEmpty()
                ? "未知对手方" : counterparty.trim();
    }

    /**
     * 聚合键：能识别到理财产品代码的走「理财:代码」通道，其余按对手方名称。
     * 理财申购户/赎回户名称常带不同产品代码，按名称永远配不上，必须按产品代码归为同一条通道。
     */
    private static String channelKey(TransactionRecord t) {
        String code = wealthCode(t);
        return code == null ? cpKey(t.getCounterparty()) : WEALTH_KEY_PREFIX + code;
    }

    /** 提取理财产品代码；非理财类流水返回 null，避免把普通字母数字流水误当理财通道 */
    private static String wealthCode(TransactionRecord t) {
        String text = cpKey(t.getCounterparty()) + "|" + safe(t.getSummary())
                + "|" + safe(t.getRemark()) + "|" + safe(t.getTradeType());
        if (!(text.contains("理财") || text.contains("基金") || text.contains("信托")
                || text.contains("资管") || text.contains("申购") || text.contains("赎回"))) {
            return null;
        }
        Matcher m = PRODUCT_CODE_PATTERN.matcher(text);
        String longest = "";
        while (m.find()) {
            String token = m.group();
            if (!hasDigit(token)) continue;
            if (token.length() > longest.length()) longest = token;
        }
        return longest.isEmpty() ? null : longest.toUpperCase(Locale.ROOT);
    }

    private static boolean hasDigit(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isDigit(s.charAt(i))) return true;
        }
        return false;
    }

    /**
     * 理财过桥回流：段内理财申购（转出）与之后同一产品代码的赎回（进账）配对，
     * 取 min(申购额, 赎回额) 计为回流。持有期放宽到 {@link AppConfig#BURST_WEALTH_HOLD_DAYS} 天，
     * 赎回通常落在段外，所以赎回池由调用方按主体全量流水预先归集，各段复用。
     */
    private static double wealthBridge(List<TransactionRecord> buys,
                                       Map<String, List<TransactionRecord>> redemptions) {
        if (buys.isEmpty()) return 0;
        // 每笔赎回的剩余可配对额度，防止一笔赎回被多笔申购重复使用
        Map<String, double[]> remaining = new HashMap<>();
        double bridge = 0;
        for (TransactionRecord buy : buys) {
            String code = wealthCode(buy);
            if (code == null) continue;
            List<TransactionRecord> list = redemptions.get(code);
            if (list == null) continue;
            double[] left = remaining.get(code);
            if (left == null) {
                left = new double[list.size()];
                for (int i = 0; i < list.size(); i++) {
                    left[i] = list.get(i).getAbsoluteAmount().doubleValue();
                }
                remaining.put(code, left);
            }
            double need = buy.getAbsoluteAmount().doubleValue();
            for (int i = 0; i < list.size() && need > 0; i++) {
                if (left[i] <= 0) continue;
                LocalDateTime redeemTime = list.get(i).getTime();
                if (!redeemTime.isAfter(buy.getTime())) continue;
                if (Duration.between(buy.getTime(), redeemTime).toDays() > AppConfig.BURST_WEALTH_HOLD_DAYS) break;
                double take = Math.min(need, left[i]);
                left[i] -= take;
                need -= take;
                bridge += take;
            }
        }
        return bridge;
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : Math.min(v, 1);
    }

    /** 主体自有账户（账号/卡号统一去非数字，≥8 位）用于识别同名互转 */
    private static Set<String> selfAccounts(List<TransactionRecord> txs) {
        Set<String> set = new HashSet<>();
        for (TransactionRecord t : txs) {
            if (t == null) continue;
            addAccount(set, t.getAccount());
            addAccount(set, t.getCard());
        }
        return set;
    }

    private static void addAccount(Set<String> set, String raw) {
        String digits = digits(raw);
        if (digits.length() >= 8) set.add(digits);
    }

    private static String digits(String raw) {
        return raw == null ? "" : raw.replaceAll("[^0-9]", "");
    }

    /**
     * 是否为应剔除的噪音流水：同名账户互转，或摘要/备注含保证金、退款冲正、结息等
     * 非经营性质关键词。这些流水在爆发期识别中既不算进账也不算转出。
     * 理财申购/赎回不剔除：可能被用作资金过桥。
     */
    private static boolean isNoise(TransactionRecord t, Set<String> selfAccounts) {
        String cpAccount = digits(t.getCounterpartyAccount());
        if (!cpAccount.isEmpty() && selfAccounts.contains(cpAccount)) return true;
        String text = safe(t.getSummary()) + "|" + safe(t.getRemark()) + "|" + safe(t.getTradeType());
        for (String keyword : NON_ECONOMIC_KEYWORDS) {
            if (text.contains(keyword)) return true;
        }
        return false;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    /** 整万判定：金额能被 10000 整除 */
    private static boolean isRoundWan(BigDecimal amount) {
        return amount != null && amount.signum() > 0
                && amount.remainder(WAN).compareTo(BigDecimal.ZERO) == 0;
    }

    /**
     * 找出该笔进账之后最先出现的「有效」转出：7 天内、金额 ≥ 进账额 10%。
     * 说明：同一笔进账可能被多笔转出拆分消耗，这里只取首笔，用于快速看清「钱的第一个落脚点」。
     */
    private static BurstPeriod.OutflowTrace findFirstOutflow(List<TransactionRecord> outflows,
                                                             TransactionRecord inflow, int fromIndex) {
        LocalDateTime from = inflow.getTime();
        LocalDateTime until = from.plusDays(AppConfig.BURST_TRACE_WINDOW_DAYS);
        BigDecimal floor = inflow.getAbsoluteAmount().multiply(BigDecimal.valueOf(AppConfig.BURST_TRACE_MIN_RATIO));
        for (int k = Math.max(fromIndex, 0); k < outflows.size(); k++) {
            TransactionRecord t = outflows.get(k);
            LocalDateTime time = t.getTime();
            if (!time.isAfter(from)) continue;
            if (time.isAfter(until)) break;
            if (t.getAbsoluteAmount().compareTo(floor) >= 0) {
                return new BurstPeriod.OutflowTrace(cpKey(t.getCounterparty()),
                        t.getAbsoluteAmount(), time);
            }
        }
        return null;
    }
}
