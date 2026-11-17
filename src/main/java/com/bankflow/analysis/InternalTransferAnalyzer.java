package com.bankflow.analysis;

import com.bankflow.model.TransactionRecord;
import com.bankflow.util.FamilyFlowClassifier;
import com.bankflow.util.TransactionClassifier;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * 内部划转分析（可复用分析接口，不依赖 UI）。
 *
 * <p>两类规则分开判定：
 * <ol>
 *   <li><b>本人账户之间对划</b>：一出一入、金额差 ≤ 0.01 元、同一日历日、
 *       对手账号互指（两边都有必须互指；只有一边则该边必须指向对方；两边都为空则放行，
 *       但记为<b>弱证据</b>）；一对一贪婪，金额不平不配对，同额多候选按时间最近 + 互指优先。
 *       账号维度含两种：<b>不同本方账号</b>互转，以及<b>同一本方账号（卡号）</b>上的同日同额
 *       一出一入（如受托理财赎回后当日再申购），后者同样计入本人对划并优先于理财申赎归类。</li>
 *   <li><b>本人与名下理财/投资账户往来</b>：对手方为机构（排除 2–4 字纯个人名），
 *       摘要/备注/对手名命中理财类关键词；<b>保险类单独归类</b>，不并入理财剔除，
 *       供界面标注「待复核」。</li>
 * </ol>
 *
 * <p>每对/每笔都保留原始 {@link TransactionRecord}，其 {@code sourceRowIndex} 与
 * {@code originalRow} 用于回溯到汇总流水原始行；账号只在展示层脱敏，本类不输出姓名。
 *
 * <p>无状态、静态入口，可被 UI、导出、批处理复用。
 */
public final class InternalTransferAnalyzer {

    /** 金额容差（元）：吸收分位四舍五入，不放大到 1 元 */
    public static final BigDecimal AMOUNT_TOLERANCE = new BigDecimal("0.01");
    /** 时间窗口（日历日）：标定显示放宽窗口对 2019 年起结果零影响，固定同日 */
    public static final int WINDOW_DAYS = 0;
    /** 报告/界面的起算年 */
    public static final int ALIGN_START_YEAR = 2019;

    private static final String[] ORG_KEYWORDS = {
            "银行", "公司", "证券", "基金", "保险", "信托", "资产", "财富", "理财", "期货", "黄金",
            "支付", "科技", "投资", "管理", "中心", "集团", "交易所", "股份", "有限", "营业部",
            "分公司", "支行", "信用社", "邮储", "支付宝", "微信", "财付通", "银联", "商务", "商贸", "实业"
    };
    /** 保险机构：仅按对手机构名判定，避免把摘要含"保费/理赔"的银行代扣误归保险 */
    private static final String[] INSURANCE_KEYWORDS = {
            "保险", "人寿", "财险", "寿险"
    };
    /** 机构类别优先级：命中这些词的对手方不算保险机构（如"XX银行保险部"归银行） */
    private static final String[] NON_INSURANCE_ORG_KEYWORDS = {
            "银行", "证券", "基金", "信托", "资管", "财富", "期货", "黄金", "支付"
    };


    private InternalTransferAnalyzer() {
    }

    // ==================== 结果模型 ====================

    /** 一对本人账户对划；两侧行号可回溯 */
    public static final class TransferPair {
        public final TransactionRecord out;
        public final TransactionRecord in;
        /** 同额候选数：>1 表示存在同额多笔，按时间最近 + 互指择优 */
        public final int candidateCount;
        /** 弱证据：双方对手账号都为空，仅靠金额 + 同日 + 本方账号成立 */
        public final boolean weak;
        /** 同卡对倒：同一本方账号（卡号）上的一进一出，而非两个本方账号互转 */
        public final boolean sameAccount;

        TransferPair(TransactionRecord out, TransactionRecord in, int candidateCount, boolean weak,
                     boolean sameAccount) {
            this.out = out;
            this.in = in;
            this.candidateCount = candidateCount;
            this.weak = weak;
            this.sameAccount = sameAccount;
        }

        /** 出账侧原始行号（0 基，不含表头） */
        public int outRow() {
            return out.sourceRowIndex;
        }

        /** 入账侧原始行号（0 基，不含表头） */
        public int inRow() {
            return in.sourceRowIndex;
        }

        public BigDecimal amount() {
            return in.amountAbs != null ? in.amountAbs : in.amount.abs();
        }
    }

    /** 理财申赎 / 保险往来流水 */
    public static final class WealthFlow {
        public final TransactionRecord record;
        public final boolean inflow;
        public final boolean insurance;
        /** 赎回/到账方向（仅流入侧有意义） */
        public final boolean redemption;

        WealthFlow(TransactionRecord record, boolean inflow, boolean insurance, boolean redemption) {
            this.record = record;
            this.inflow = inflow;
            this.insurance = insurance;
            this.redemption = redemption;
        }

        public BigDecimal amount() {
            return record.amountAbs != null ? record.amountAbs : record.amount.abs();
        }
    }

    /** 分析结果：可直接被界面/导出消费，也提供剔除集合供其他分析器使用 */
    public static final class Result {
        private final String subject;
        private final List<TransferPair> pairs = new ArrayList<>();
        private final List<WealthFlow> wealthFlows = new ArrayList<>();
        private final Set<TransactionRecord> internalInflows = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Set<TransactionRecord> internalOutflows = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Set<TransactionRecord> wealthInflows = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Set<TransactionRecord> wealthOutflows = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Set<TransactionRecord> insuranceInflows = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Set<TransactionRecord> insuranceOutflows = Collections.newSetFromMap(new IdentityHashMap<>());

        Result(String subject) {
            this.subject = subject;
        }

        public String getSubject() {
            return subject;
        }

        public List<TransferPair> getPairs() {
            return Collections.unmodifiableList(pairs);
        }

        public List<WealthFlow> getWealthFlows() {
            return Collections.unmodifiableList(wealthFlows);
        }

        /** 规则① 命中的流入（供其他分析器剔除） */
        public Set<TransactionRecord> internalInflowSet() {
            return Collections.unmodifiableSet(internalInflows);
        }

        /** 规则① 命中的流出（供其他分析器剔除） */
        public Set<TransactionRecord> internalOutflowSet() {
            return Collections.unmodifiableSet(internalOutflows);
        }

        public Set<TransactionRecord> wealthInflowSet() {
            return Collections.unmodifiableSet(wealthInflows);
        }

        public Set<TransactionRecord> wealthOutflowSet() {
            return Collections.unmodifiableSet(wealthOutflows);
        }

        public Set<TransactionRecord> insuranceInflowSet() {
            return Collections.unmodifiableSet(insuranceInflows);
        }

        public Set<TransactionRecord> insuranceOutflowSet() {
            return Collections.unmodifiableSet(insuranceOutflows);
        }

        // ---------- 规则① ----------

        public int pairCount() {
            return pairCount(0);
        }

        /** @param sinceYear 0 表示全期 */
        public int pairCount(int sinceYear) {
            int n = 0;
            for (TransferPair p : pairs) if (since(p.in, sinceYear)) n++;
            return n;
        }

        public int weakPairCount() {
            int n = 0;
            for (TransferPair p : pairs) if (p.weak) n++;
            return n;
        }

        /** 同卡对倒对数：同一本方账号（卡号）上的一进一出，计入本人对划但单独可解释 */
        public int sameAccountPairCount() {
            return sameAccountPairCount(0);
        }

        /** @param sinceYear 0 表示全期 */
        public int sameAccountPairCount(int sinceYear) {
            int n = 0;
            for (TransferPair p : pairs) if (p.sameAccount && since(p.in, sinceYear)) n++;
            return n;
        }

        public BigDecimal sameAccountPairInflowTotal(int sinceYear) {
            BigDecimal s = BigDecimal.ZERO;
            for (TransferPair p : pairs)
                if (p.sameAccount && since(p.in, sinceYear)) s = s.add(p.amount());
            return s;
        }

        public BigDecimal pairInflowTotal(int sinceYear) {
            BigDecimal s = BigDecimal.ZERO;
            for (TransferPair p : pairs) if (since(p.in, sinceYear)) s = s.add(p.amount());
            return s;
        }

        public BigDecimal pairOutflowTotal(int sinceYear) {
            BigDecimal s = BigDecimal.ZERO;
            for (TransferPair p : pairs) if (since(p.out, sinceYear)) s = s.add(p.amount());
            return s;
        }

        public BigDecimal weakInflowTotal() {
            BigDecimal s = BigDecimal.ZERO;
            for (TransferPair p : pairs) if (p.weak) s = s.add(p.amount());
            return s;
        }

        public BigDecimal weakInflowTotal(int sinceYear) {
            BigDecimal s = BigDecimal.ZERO;
            for (TransferPair p : pairs) if (p.weak && since(p.in, sinceYear)) s = s.add(p.amount());
            return s;
        }

        // ---------- 规则② 理财 ----------

        public int wealthInflowCount(int sinceYear) {
            int n = 0;
            for (WealthFlow w : wealthFlows) if (w.inflow && !w.insurance && since(w.record, sinceYear)) n++;
            return n;
        }

        public BigDecimal wealthInflowTotal(int sinceYear) {
            BigDecimal s = BigDecimal.ZERO;
            for (WealthFlow w : wealthFlows)
                if (w.inflow && !w.insurance && since(w.record, sinceYear)) s = s.add(w.amount());
            return s;
        }

        public int wealthOutflowCount(int sinceYear) {
            int n = 0;
            for (WealthFlow w : wealthFlows) if (!w.inflow && !w.insurance && since(w.record, sinceYear)) n++;
            return n;
        }

        public BigDecimal wealthOutflowTotal(int sinceYear) {
            BigDecimal s = BigDecimal.ZERO;
            for (WealthFlow w : wealthFlows)
                if (!w.inflow && !w.insurance && since(w.record, sinceYear)) s = s.add(w.amount());
            return s;
        }

        // ---------- 规则② 保险（单独，不并入剔除） ----------

        public int insuranceInflowCount(int sinceYear) {
            int n = 0;
            for (WealthFlow w : wealthFlows) if (w.inflow && w.insurance && since(w.record, sinceYear)) n++;
            return n;
        }

        public BigDecimal insuranceInflowTotal(int sinceYear) {
            BigDecimal s = BigDecimal.ZERO;
            for (WealthFlow w : wealthFlows)
                if (w.inflow && w.insurance && since(w.record, sinceYear)) s = s.add(w.amount());
            return s;
        }

        public int insuranceOutflowCount(int sinceYear) {
            int n = 0;
            for (WealthFlow w : wealthFlows) if (!w.inflow && w.insurance && since(w.record, sinceYear)) n++;
            return n;
        }

        public BigDecimal insuranceOutflowTotal(int sinceYear) {
            BigDecimal s = BigDecimal.ZERO;
            for (WealthFlow w : wealthFlows)
                if (!w.inflow && w.insurance && since(w.record, sinceYear)) s = s.add(w.amount());
            return s;
        }

        /** 一行摘要（全期 + 2019 年起 + 弱证据），供界面/日志直接展示 */
        public String summaryLine() {
            DecimalFormat fmt = new DecimalFormat("#,##0.00");
            return "内部划转 " + pairCount() + " 笔 / " + fmt.format(pairInflowTotal(0)) + " 元"
                    + "（2019 年起 " + pairCount(ALIGN_START_YEAR) + " 笔 / "
                    + fmt.format(pairInflowTotal(ALIGN_START_YEAR)) + " 元；弱证据 "
                    + weakPairCount() + " 笔 / " + fmt.format(weakInflowTotal()) + " 元）"
                    + "；理财申赎 " + wealthInflowCount(0) + " 笔流入 / " + fmt.format(wealthInflowTotal(0)) + " 元"
                    + "；保险待复核 " + insuranceInflowCount(0) + " 笔 / " + fmt.format(insuranceInflowTotal(0)) + " 元";
        }
    }

    // ==================== 入口 ====================

    /**
     * 分析某一主体的内部划转。
     *
     * @param subject 主体标签/姓名（仅用于结果标识，不参与匹配）
     * @param records 该主体本人的全部流水（调用方已按本方名称/账号过滤）
     * @return 非 null；无数据时返回空结果
     */
    public static Result analyze(String subject, List<TransactionRecord> records) {
        return analyze(subject, records, Collections.emptySet());
    }

    /**
     * @param salaryCounterparties 已判定为工资/代发的对手方（清洗后）。
     *                             理财判定统一走 {@link FamilyFlowClassifier#isWealthCounterparty}，
     *                             工资对手方优先，避免工资里的「投资/理财」字样被吞进理财。
     */
    public static Result analyze(String subject, List<TransactionRecord> records,
                                 Set<String> salaryCounterparties) {
        Result result = new Result(subject);
        if (records == null || records.isEmpty()) return result;

        matchPairs(records, result);
        classifyWealth(records, result, salaryCounterparties);
        return result;
    }

    /** 只做规则①配对：账户画像等只需要对划集合的调用方使用，不再重复判定理财/保险 */
    public static Result analyzePairs(String subject, List<TransactionRecord> records) {
        Result result = new Result(subject);
        if (records == null || records.isEmpty()) return result;
        matchPairs(records, result);
        return result;
    }

    // ==================== 规则① 本人账户对划 ====================

    private static void matchPairs(List<TransactionRecord> records, Result result) {
        List<TransactionRecord> outs = new ArrayList<>();
        List<TransactionRecord> ins = new ArrayList<>();
        for (TransactionRecord r : records) {
            if (r == null || r.time == null) continue;
            if (IncomeGapAnalyzer.isIncome(r)) ins.add(r);
            else if (isOutflow(r)) outs.add(r);
        }
        if (outs.isEmpty() || ins.isEmpty()) return;

        outs.sort(Comparator.comparing(r -> r.time));
        ins.sort(Comparator.comparing(InternalTransferAnalyzer::amountOf));
        TreeMap<BigDecimal, List<TransactionRecord>> outByAmount = new TreeMap<>();
        for (TransactionRecord o : outs) {
            BigDecimal a = amountOf(o);
            outByAmount.computeIfAbsent(a, k -> new ArrayList<>()).add(o);
        }

        Set<TransactionRecord> usedOut = Collections.newSetFromMap(new IdentityHashMap<>());
        for (TransactionRecord in : ins) {
            BigDecimal amt = amountOf(in);
            String inAccount = accountOf(in);
            if (inAccount.isEmpty()) continue;

            List<TransactionRecord> candidates = new ArrayList<>();
            for (List<TransactionRecord> bucket : outByAmount
                    .subMap(amt.subtract(AMOUNT_TOLERANCE), true, amt.add(AMOUNT_TOLERANCE), true).values()) {
                for (TransactionRecord out : bucket) {
                    if (usedOut.contains(out)) continue;
                    String outAccount = accountOf(out);
                    if (outAccount.isEmpty()) continue;
                    if (Math.abs(ChronoUnit.DAYS.between(out.time.toLocalDate(), in.time.toLocalDate())) > WINDOW_DAYS) {
                        continue;
                    }
                    if (!counterpartyPoints(out, in)) continue;
                    candidates.add(out);
                }
            }
            if (candidates.isEmpty()) continue;

            TransactionRecord best = pickBest(candidates, in);
            usedOut.add(best);
            boolean weak = clean(best.counterpartyAccount).isEmpty() && clean(in.counterpartyAccount).isEmpty();
            boolean sameAccount = inAccount.equals(accountOf(best));
            TransferPair pair = new TransferPair(best, in, candidates.size(), weak, sameAccount);
            result.pairs.add(pair);
            result.internalInflows.add(in);
            result.internalOutflows.add(best);
        }
    }

    /** 同额多候选：按交易时刻最近优先；时刻相同则优先对手账号更明确的一方 */
    private static TransactionRecord pickBest(List<TransactionRecord> candidates, TransactionRecord in) {
        TransactionRecord best = null;
        long bestDelta = Long.MAX_VALUE;
        boolean bestStrong = false;
        for (TransactionRecord out : candidates) {
            long delta = Math.abs(ChronoUnit.SECONDS.between(out.time, in.time));
            boolean strong = !clean(out.counterpartyAccount).isEmpty() || !clean(in.counterpartyAccount).isEmpty();
            if (best == null || delta < bestDelta || (delta == bestDelta && strong && !bestStrong)) {
                best = out;
                bestDelta = delta;
                bestStrong = strong;
            }
        }
        return best;
    }

    /**
     * 对手账号互指校验：
     * 两边都有 → 必须互指；只有一边 → 该边必须指向对方的本方账号；都为空 → 放行（弱证据）。
     */
    private static boolean counterpartyPoints(TransactionRecord out, TransactionRecord in) {
        String outCp = clean(out.counterpartyAccount);
        String inCp = clean(in.counterpartyAccount);
        if (!outCp.isEmpty() && !inCp.isEmpty()) {
            return outCp.equals(accountOf(in)) && inCp.equals(accountOf(out));
        }
        if (!outCp.isEmpty()) return outCp.equals(accountOf(in));
        if (!inCp.isEmpty()) return inCp.equals(accountOf(out));
        return true;
    }

    // ==================== 规则② 理财申赎 / 保险 ====================

    private static void classifyWealth(List<TransactionRecord> records, Result result,
                                       Set<String> salaryCounterparties) {
        for (TransactionRecord r : records) {
            if (r == null) continue;
            // 已被规则①判定为本人账户间划转的流水不再计入理财/保险，
            // 保证两个剔除集合互斥，避免同一笔在「对划 + 理财」里被减两次
            if (result.internalInflows.contains(r) || result.internalOutflows.contains(r)) continue;
            String cp = clean(r.counterparty);
            if (cp.isEmpty()) continue;
            // 工资/代发对手方优先，与收支缺口的分类顺序一致
            if (salaryCounterparties != null && salaryCounterparties.contains(cp)) continue;

            String text = cp + "|" + clean(r.summary) + "|" + clean(r.remark);
            boolean insurance = isInsuranceCounterparty(cp);
            // 理财唯一判定：FamilyFlowClassifier，不再维护第二套关键词
            boolean wealth = FamilyFlowClassifier.isWealthCounterparty(cp);
            if (!insurance && !wealth) continue;

            boolean inflow = IncomeGapAnalyzer.isIncome(r);
            if (!inflow && !isOutflow(r)) continue;

            // 保险优先归类，不再计入理财；保险只展示、不参与剔除
            boolean isInsurance = insurance;
            boolean redemption = inflow && (text.contains("赎回") || text.contains("到账")
                    || text.contains("分红") || text.contains("收益"));
            WealthFlow flow = new WealthFlow(r, inflow, isInsurance, redemption);
            result.wealthFlows.add(flow);

            if (isInsurance) {
                if (inflow) result.insuranceInflows.add(r);
                else result.insuranceOutflows.add(r);
            } else if (inflow) {
                result.wealthInflows.add(r);
            } else {
                result.wealthOutflows.add(r);
            }
        }
    }

    /** 机构对手方：命中机构关键词即为机构；2–4 个汉字且无机构词视为个人，排除 */
    private static boolean isOrganization(String name) {
        return containsAny(name, ORG_KEYWORDS);
    }

    /** 对外暴露同一判定，供叙事区分「企业 / 个人」对手方，避免两套关键词口径 */
    public static boolean isOrganizationName(String name) {
        return isOrganization(name);
    }

    /** 保险机构：对手名含保险类词，且不含银行/证券/基金等更优先的机构类别词。全案保险判定唯一出口 */
    public static boolean isInsuranceCounterparty(String name) {
        return containsAny(name, INSURANCE_KEYWORDS) && !containsAny(name, NON_INSURANCE_ORG_KEYWORDS);
    }

    // ==================== 工具 ====================

    private static boolean since(TransactionRecord r, int sinceYear) {
        return sinceYear <= 0 || (r.time != null && r.time.getYear() >= sinceYear);
    }

    private static boolean isOutflow(TransactionRecord r) {
        // 方向判定唯一出口：TransactionClassifier（与总流入/总流出同一口径）
        return TransactionClassifier.isOutflow(r);
    }

    private static BigDecimal amountOf(TransactionRecord r) {
        if (r.amountAbs != null) return r.amountAbs;
        return r.amount != null ? r.amount.abs() : BigDecimal.ZERO;
    }

    private static String accountOf(TransactionRecord r) {
        String acc = clean(r.account);
        if (acc.isEmpty()) acc = clean(r.accountClean);
        if (acc.isEmpty()) acc = clean(r.card);
        if (acc.isEmpty()) acc = clean(r.cardClean);
        return acc;
    }

    private static boolean containsAny(String text, String[] keywords) {
        if (text == null || text.isEmpty()) return false;
        for (String k : keywords) if (text.contains(k)) return true;
        return false;
    }

    /** 姓名/账号清洗唯一出口：全案归一化口径，不再各自写正则 */
    private static String clean(String s) {
        return com.bankflow.util.DataFilterUtil.normalizePersonName(s);
    }

    /** 金额格式（2 位小数，千分位） */
    public static String formatAmount(BigDecimal amount) {
        if (amount == null) return "0.00";
        return amount.setScale(2, RoundingMode.HALF_UP).toPlainString()
                .replaceAll("\\B(?=(\\d{3})+(?!\\d))", ",");
    }
}
