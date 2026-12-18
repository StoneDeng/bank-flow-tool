package com.bankflow.analysis.query;

import com.bankflow.analysis.IncomeGapAnalyzer;
import com.bankflow.analysis.TransactionCategoryAnalyzer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.bankflow.analysis.query.OverviewNarrative.*;

/**
 * 概览「钱从哪来 / 钱去了哪」叙事计算服务。
 * <p>
 * 把原 {@code OverviewTab} 里的来源拆块、去向拆分、构成区、注释区与梯子计算整体搬到分析层。
 * 计算口径与中文文案逐字搬迁，界面只保留弹窗排版与渲染。
 */
public class OverviewNarrativeService {

    /** 贷款类六个子类：放款看转入、还贷看转出，与交易类型统计的贷款类同源 */
    private static final String[] LOAN_SUBS = {
            TransactionCategoryAnalyzer.SUB_CREDIT_CARD_REPAY,
            TransactionCategoryAnalyzer.SUB_MORTGAGE,
            TransactionCategoryAnalyzer.SUB_CAR_LOAN,
            TransactionCategoryAnalyzer.SUB_BUSINESS_LOAN,
            TransactionCategoryAnalyzer.SUB_CONSUMER_LOAN,
            TransactionCategoryAnalyzer.SUB_LOAN};

    private final IncomeGapAnalyzer.Result gap;
    private final TransactionCategoryAnalyzer.Summary categorySummary;
    private final BigDecimal totalIncome;
    private final BigDecimal totalExpense;

    public OverviewNarrativeService(IncomeGapAnalyzer.Result gap,
                                    TransactionCategoryAnalyzer.Summary categorySummary,
                                    BigDecimal totalIncome, BigDecimal totalExpense) {
        this.gap = gap;
        this.categorySummary = categorySummary;
        this.totalIncome = totalIncome;
        this.totalExpense = totalExpense;
    }

    /**
     * 构建一次浮层的完整叙事。
     *
     * @param income true=「钱从哪来」，false=「钱去了哪」
     */
    public OverviewNarrative build(boolean income) {
        if (income) {
            SourceBlocks source = gap != null ? sourceBlocks() : null;
            String caption = source != null
                    ? "总流入 " + amountText(source.raw) + "，已剔除本人互转 "
                            + amountText(source.selfTransfer) + " / " + source.selfTransferCount + " 笔。"
                    : null;
            List<LadderRow> rows = gap != null
                    ? buildSourceLadderRows(source) : new ArrayList<LadderRow>();
            List<CompositionRow> composition = source != null
                    ? sourceCompositionRows(source) : new ArrayList<CompositionRow>();
            if (composition.isEmpty()) {
                return new OverviewNarrative(true, source, rows, composition,
                        "", "", new ArrayList<String>(), caption);
            }
            BigDecimal external = source.raw.subtract(source.redeem)
                    .subtract(source.insurance).subtract(source.loanInflow)
                    .subtract(source.familyInflow).subtract(source.incomeInflow);
            return new OverviewNarrative(true, source, rows, composition,
                    amountText(external), "", sourceNotes(source), caption);
        }

        DestinationBreakdown dest = destinationBreakdown();
        String caption = null;
        BigDecimal excluded = categorySummary != null
                ? categorySummary.excludedOutflow : BigDecimal.ZERO;
        int excludedCount = categorySummary != null
                ? categorySummary.excludedOutflowCount : 0;
        if (dest.netOut.signum() > 0) {
            caption = "总流出 " + amountText(dest.netOut) + "；已剔除本人互转 "
                    + amountText(excluded) + " / " + excludedCount + " 笔。";
        }
        List<LadderRow> rows = gap != null
                ? buildDestinationLadderRows(dest.netOut, dest.wealthOut,
                        subExpense(TransactionCategoryAnalyzer.SUB_FINANCE),
                        subExpense(TransactionCategoryAnalyzer.SUB_SECURITIES),
                        dest.insuranceOut, dest.loanRepayOut)
                : new ArrayList<LadderRow>();
        List<CompositionRow> composition = destinationCompositionRows();
        if (composition.isEmpty()) {
            return new OverviewNarrative(false, null, rows, composition,
                    "", "", new ArrayList<String>(), caption);
        }
        BigDecimal paid = destinationPaid(dest.netOut, dest.wealthOut,
                dest.insuranceOut, dest.loanRepayOut);
        List<BigDecimal> parts = Arrays.asList(
                majorExpense(TransactionCategoryAnalyzer.MAJOR_TRANSFER),
                majorExpense(TransactionCategoryAnalyzer.MAJOR_PENDING),
                majorExpense(TransactionCategoryAnalyzer.MAJOR_CONSUME),
                majorExpense(TransactionCategoryAnalyzer.MAJOR_INCOME));
        return new OverviewNarrative(false, null, rows, composition,
                wan2Text(paid) + " 万元",
                compositionTailNoteFromWan("付给外人", paid, parts),
                destinationNotes(), caption);
    }

    // ==================== 来源 ====================

    /**
     * 外部来源三行构成：资金往来 / 待核实 / 消费退款冲回，全部取分类落库的大类、子类与逐笔记录，
     * 与减法区同一个外部来源（不含工资代发）口径。合计行如实标注三行显示值相加与外部来源的尾差，不靠调数硬凑。
     * 收入类已单列为减法区减项，不再出现在构成区。
     */
    private List<CompositionRow> sourceCompositionRows(SourceBlocks b) {
        List<CompositionRow> rows = new ArrayList<>();
        if (categorySummary == null) return rows;

        BigDecimal traffic = majorIncome(TransactionCategoryAnalyzer.MAJOR_TRANSFER);
        String top3 = trafficTop3Text(traffic);
        String trafficDetail = top3.isEmpty() ? ""
                : countText(majorIncomeCount(TransactionCategoryAnalyzer.MAJOR_TRANSFER)) + " 笔／" + top3;
        rows.add(new CompositionRow("资金往来", amountText(traffic), trafficDetail));

        BigDecimal pending = majorIncome(TransactionCategoryAnalyzer.MAJOR_PENDING);
        BigDecimal cashIn = gap != null && gap.outflowSplit != null
                ? gap.outflowSplit.blankCashIn : BigDecimal.ZERO;
        rows.add(new CompositionRow("待核实", amountText(pending),
                "账户类 " + amountText(subIncome(TransactionCategoryAnalyzer.SUB_ACCOUNT))
                        + "、对手方缺失 " + amountText(subIncome(TransactionCategoryAnalyzer.SUB_MISSING_PARTY))
                        + "、现金存入 " + amountText(cashIn)
                        + "、银行内部户 " + amountText(subIncome(TransactionCategoryAnalyzer.SUB_BANK_INTERNAL))
                        + "、其他 " + amountText(subIncome(TransactionCategoryAnalyzer.SUB_UNKNOWN))));

        rows.add(new CompositionRow("消费退款冲回",
                amountText(majorIncome(TransactionCategoryAnalyzer.MAJOR_CONSUME)),
                "消费类转入（退款/冲回）"));
        return rows;
    }

    /** 资金往来 TOP3：只统计资金往来大类内的转入，保险等其他大类不混入 */
    private String trafficTop3Text(BigDecimal traffic) {
        if (categorySummary == null || traffic.signum() <= 0) return "";
        TrafficTop top = trafficInflowTop();
        if (top.names.isEmpty()) return "";
        BigDecimal ratio = top.top3Sum.multiply(new BigDecimal("100"))
                .divide(traffic, 1, RoundingMode.HALF_UP);
        List<String> items = new ArrayList<>();
        for (int i = 0; i < top.names.size(); i++) {
            items.add(top.names.get(i) + " " + amountText(top.amounts.get(i)));
        }
        return "TOP3 " + amountText(top.top3Sum) + " 占 " + ratio + "%：" + String.join("、", items);
    }

    /** 资金往来转入按对手方聚合的 TOP3（只统计资金往来大类内、对手方非空的转入） */
    private TrafficTop trafficInflowTop() {
        TrafficTop top = new TrafficTop();
        if (categorySummary == null) return top;
        List<String> trafficSubs = Arrays.asList(
                TransactionCategoryAnalyzer.SUB_CHANNEL_INBOUND,
                TransactionCategoryAnalyzer.SUB_NATURAL,
                TransactionCategoryAnalyzer.SUB_ORG,
                TransactionCategoryAnalyzer.SUB_FX);
        Map<String, BigDecimal> sums = new HashMap<>();
        for (TransactionCategoryAnalyzer.PeriodRecord pr : categorySummary.periodRecords) {
            if (!pr.income || !trafficSubs.contains(pr.sub)) continue;
            String cp = pr.counterparty == null ? "" : pr.counterparty.trim();
            if (cp.isEmpty()) continue;
            sums.merge(cp, pr.amount, BigDecimal::add);
        }
        List<Map.Entry<String, BigDecimal>> sorted = new ArrayList<>(sums.entrySet());
        sorted.sort((a, e) -> e.getValue().compareTo(a.getValue()));
        for (int i = 0; i < Math.min(3, sorted.size()); i++) {
            Map.Entry<String, BigDecimal> e = sorted.get(i);
            top.names.add(e.getKey());
            top.amounts.add(e.getValue());
            top.top3Sum = top.top3Sum.add(e.getValue());
        }
        return top;
    }

    /**
     * 按分类口径拆来源：总流入 = 分类 totalIncome（已剔除本人互转）；
     * 外部来源（不含工资代发）= 总流入 − 理财赎回 − 保险流入 − 贷款放款 − 家庭往来 − 收入类。
     * 工资代发、利息、理财赎回、保险流入、贷款放款、家庭往来全部取分类落库子类，
     * 与交易类型统计、收支缺口页签同一个数；通道回流不再单列扣除，按用户口径留在外部来源里，
     * 由浮层末尾的「重点」行提示核实。本人互转单独取分类剔除项，单列展示、不并入总流入。
     */
    private SourceBlocks sourceBlocks() {
        SourceBlocks b = new SourceBlocks();
        b.raw = totalIncome != null ? totalIncome : BigDecimal.ZERO;
        b.salaryGross = subIncome(TransactionCategoryAnalyzer.SUB_SALARY);
        b.interestIncome = subIncome(TransactionCategoryAnalyzer.SUB_INTEREST_INCOME);
        b.incomeInflow = majorIncome(TransactionCategoryAnalyzer.MAJOR_INCOME);
        b.insurance = insuranceInflow();
        // 理财赎回取整个理财类转入（信托理财 + 证券基金）再剔除家庭保险，避免只扣信托、把基金赎回留在外部来源里
        b.redeem = majorAmount(TransactionCategoryAnalyzer.MAJOR_WEALTH, true)
                .subtract(b.insurance).max(BigDecimal.ZERO);
        b.loanInflow = loanSubAmount(true);
        b.familyInflow = subIncome(TransactionCategoryAnalyzer.SUB_FAMILY);
        if (categorySummary != null) {
            b.selfTransfer = categorySummary.excludedInflow != null
                    ? categorySummary.excludedInflow : BigDecimal.ZERO;
            b.selfTransferCount = categorySummary.excludedInflowCount;
        }
        return b;
    }

    /** 来源弹窗注释区：五条「注：」，每条一句，金额统一万元两位 */
    private List<String> sourceNotes(SourceBlocks source) {
        List<String> notes = new ArrayList<>();
        if (categorySummary == null || source == null) return notes;

        int negCount = 0;
        int posCount = 0;
        BigDecimal negSum = BigDecimal.ZERO;
        BigDecimal posSum = BigDecimal.ZERO;
        for (TransactionCategoryAnalyzer.PeriodRecord pr : categorySummary.periodRecords) {
            if (!pr.income || !TransactionCategoryAnalyzer.SUB_LOAN.equals(pr.sub)) continue;
            if (pr.amount.signum() < 0) {
                negCount++;
                negSum = negSum.add(pr.amount);
            } else if (pr.amount.signum() > 0) {
                posCount++;
                posSum = posSum.add(pr.amount);
            }
        }
        BigDecimal reversal = negSum.add(posSum);
        BigDecimal consumerLoan = subIncome(TransactionCategoryAnalyzer.SUB_CONSUMER_LOAN);
        notes.add("注：贷款放款 = 还款冲正 " + amountText(reversal) + "（" + negCount + " 笔负数 "
                + amountText(negSum) + "、" + posCount + " 笔正数 +" + wan2Text(wan2(posSum))
                + " 万元冲抵）+ 消费贷 " + amountText(consumerLoan) + "，合计 "
                + amountText(reversal.add(consumerLoan)) + "。");

        BigDecimal cashGross = gap != null && gap.outflowSplit != null
                ? gap.outflowSplit.blankCashIn : BigDecimal.ZERO;
        int missingCash = 0;
        for (TransactionCategoryAnalyzer.PeriodRecord pr : categorySummary.periodRecords) {
            if (!pr.income || !TransactionCategoryAnalyzer.SUB_MISSING_PARTY.equals(pr.sub)) continue;
            String cp = pr.counterparty == null ? "" : pr.counterparty.trim();
            if (!cp.isEmpty()) continue;
            String text = pr.record == null ? ""
                    : (pr.record.summary == null ? "" : pr.record.summary)
                    + (pr.record.tradeType == null ? "" : pr.record.tradeType);
            if (text.contains("现金")) missingCash++;
        }
        notes.add("注：现金存入 " + amountText(cashGross) + "为毛额，归在「现金存取」（该子类净额 "
                + amountText(subIncome(TransactionCategoryAnalyzer.SUB_CASH))
                + "）；「对手方缺失」中现金转入为 " + missingCash + " 笔，两者不重叠。");

        BigDecimal traffic = majorIncome(TransactionCategoryAnalyzer.MAJOR_TRANSFER);
        TrafficTop top = trafficInflowTop();
        if (traffic.signum() > 0 && !top.names.isEmpty()) {
            BigDecimal top3 = wan2(top.top3Sum);
            BigDecimal ratio = top3.multiply(new BigDecimal("100"))
                    .divide(traffic, 1, RoundingMode.HALF_UP);
            notes.add("注：资金往来 TOP3 的 " + ratio + "% 以资金往来 " + amountText(traffic)
                    + "为分母，不是占外部来源。");
        }

        notes.add("注：消费退款冲回 " + amountText(majorIncome(TransactionCategoryAnalyzer.MAJOR_CONSUME))
                + "已含在总流入 " + amountText(source.raw)
                + "内；金额按分类汇总净额统计，负数冲正已冲抵。");

        List<BigDecimal> parts = Arrays.asList(
                majorIncome(TransactionCategoryAnalyzer.MAJOR_TRANSFER),
                majorIncome(TransactionCategoryAnalyzer.MAJOR_PENDING),
                majorIncome(TransactionCategoryAnalyzer.MAJOR_CONSUME));
        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal p : parts) sum = sum.add(wan2(p));
        BigDecimal externalDisplay = wan2(source.raw).subtract(wan2(source.redeem))
                .subtract(wan2(source.insurance)).subtract(wan2(source.loanInflow))
                .subtract(wan2(source.familyInflow)).subtract(wan2(source.incomeInflow));
        notes.add("注：构成三行相加 " + wan2Text(sum) + " 万元，与外部来源 "
                + wan2Text(externalDisplay) + " 万元差 " + wan2Text(externalDisplay.subtract(sum).abs())
                + " 万元为四舍五入。");
        return notes;
    }

    // ==================== 去向 ====================

    /**
     * 付给外人的四行构成：资金往来 / 待核实 / 消费类 / 收入类转出，
     * 全部取分类落库的大类、子类与逐笔记录，与减法区同一个付给外人口径。
     * 收入类不参与减法，留在构成区单独展示。
     * 子类显示值相加与大类若有舍入尾差，在该行明细里如实注明，不调数凑平。
     */
    private List<CompositionRow> destinationCompositionRows() {
        List<CompositionRow> rows = new ArrayList<>();
        if (categorySummary == null) return rows;

        BigDecimal traffic = majorExpense(TransactionCategoryAnalyzer.MAJOR_TRANSFER);
        TrafficTop top = trafficOutflowTop();
        String topDetail = "";
        if (!top.names.isEmpty()) {
            BigDecimal ratio = top.top3Sum.multiply(new BigDecimal("100"))
                    .divide(traffic, 1, RoundingMode.HALF_UP);
            List<String> items = new ArrayList<>();
            for (int i = 0; i < top.names.size(); i++) {
                items.add(top.names.get(i) + " " + amountText(top.amounts.get(i)));
            }
            topDetail = "TOP3 " + amountText(top.top3Sum) + " 占 " + ratio + "%：" + String.join("、", items);
        }
        rows.add(new CompositionRow("资金往来",
                amountText(traffic) + "（" + countText(majorExpenseCount(TransactionCategoryAnalyzer.MAJOR_TRANSFER)) + " 笔）",
                topDetail));

        BigDecimal pending = majorExpense(TransactionCategoryAnalyzer.MAJOR_PENDING);
        BigDecimal missing = subExpense(TransactionCategoryAnalyzer.SUB_MISSING_PARTY);
        BigDecimal account = subExpense(TransactionCategoryAnalyzer.SUB_ACCOUNT);
        BigDecimal cash = subExpense(TransactionCategoryAnalyzer.SUB_CASH);
        BigDecimal bank = subExpense(TransactionCategoryAnalyzer.SUB_BANK_INTERNAL);
        BigDecimal other = subExpense(TransactionCategoryAnalyzer.SUB_UNKNOWN);
        String pendingDetail = "对手方缺失 " + amountText(missing)
                + "、账户类 " + amountText(account)
                + "、取现 " + amountText(cash)
                + "、银行内部户 " + amountText(bank)
                + "、其他 " + amountText(other);
        String pendingTail = subTailNote(pending, Arrays.asList(missing, account, cash, bank, other));
        rows.add(new CompositionRow("待核实",
                amountText(pending) + "（" + countText(majorExpenseCount(TransactionCategoryAnalyzer.MAJOR_PENDING)) + " 笔）",
                pendingTail.isEmpty() ? pendingDetail : pendingDetail + "；" + pendingTail));

        BigDecimal consume = majorExpense(TransactionCategoryAnalyzer.MAJOR_CONSUME);
        BigDecimal daily = subExpense(TransactionCategoryAnalyzer.SUB_DAILY);
        BigDecimal medical = subExpense(TransactionCategoryAnalyzer.SUB_MEDICAL);
        BigDecimal vehicle = subExpense(TransactionCategoryAnalyzer.SUB_VEHICLE);
        BigDecimal channel = subExpense(TransactionCategoryAnalyzer.SUB_CHANNEL);
        BigDecimal transport = subExpense(TransactionCategoryAnalyzer.SUB_TRANSPORT);
        BigDecimal utility = subExpense(TransactionCategoryAnalyzer.SUB_UTILITY);
        String consumeDetail = "日常消费 " + amountText(daily)
                + "、医疗教育 " + amountText(medical)
                + "、机动车 " + amountText(vehicle)
                + "、第三方支付 " + amountText(channel)
                + "、交通 " + amountText(transport)
                + "、生活缴费 " + amountText(utility);
        String consumeTail = subTailNote(consume,
                Arrays.asList(daily, medical, vehicle, channel, transport, utility));
        rows.add(new CompositionRow("消费类",
                amountText(consume) + "（" + countText(majorExpenseCount(TransactionCategoryAnalyzer.MAJOR_CONSUME)) + " 笔）",
                consumeTail.isEmpty() ? consumeDetail : consumeDetail + "；" + consumeTail));

        BigDecimal incomeOut = majorExpense(TransactionCategoryAnalyzer.MAJOR_INCOME);
        rows.add(new CompositionRow("收入类转出",
                amountText(incomeOut) + "（" + countText(majorExpenseCount(TransactionCategoryAnalyzer.MAJOR_INCOME)) + " 笔）",
                "工资退回/冲正"));
        return rows;
    }

    /** 资金往来转出按对手方聚合的 TOP3（只统计资金往来大类内、对手方非空的转出） */
    private TrafficTop trafficOutflowTop() {
        TrafficTop top = new TrafficTop();
        if (categorySummary == null) return top;
        Map<String, BigDecimal> sums = new HashMap<>();
        for (TransactionCategoryAnalyzer.PeriodRecord pr : categorySummary.periodRecords) {
            if (pr.income || !TransactionCategoryAnalyzer.MAJOR_TRANSFER.equals(pr.major)) continue;
            String cp = pr.counterparty == null ? "" : pr.counterparty.trim();
            if (cp.isEmpty()) continue;
            sums.merge(cp, pr.amount, BigDecimal::add);
        }
        List<Map.Entry<String, BigDecimal>> sorted = new ArrayList<>(sums.entrySet());
        sorted.sort((a, e) -> e.getValue().compareTo(a.getValue()));
        for (int i = 0; i < Math.min(3, sorted.size()); i++) {
            Map.Entry<String, BigDecimal> e = sorted.get(i);
            top.names.add(e.getKey());
            top.amounts.add(e.getValue());
            top.top3Sum = top.top3Sum.add(e.getValue());
        }
        return top;
    }

    /** 去向弹窗注释区：四条「注：」，每条一句，金额统一万元两位 */
    private List<String> destinationNotes() {
        List<String> notes = new ArrayList<>();
        if (categorySummary == null) return notes;
        BigDecimal credit = wan2(subExpense(TransactionCategoryAnalyzer.SUB_CREDIT_CARD_REPAY));
        BigDecimal consumer = wan2(subExpense(TransactionCategoryAnalyzer.SUB_CONSUMER_LOAN));
        BigDecimal unclear = wan2(subExpense(TransactionCategoryAnalyzer.SUB_LOAN));
        BigDecimal loanTotal = wan2(loanSubAmount(false));
        BigDecimal loanSum = credit.add(consumer).add(unclear);
        notes.add("注：贷款还款 = 信用卡 " + wan2Text(credit) + " 万元 + 消费贷 " + wan2Text(consumer)
                + " 万元 + 用途不明 " + wan2Text(unclear) + " 万元，分项合计 " + wan2Text(loanSum)
                + " 万元，与行上 " + wan2Text(loanTotal) + " 万元差 "
                + wan2Text(loanTotal.subtract(loanSum).abs()) + " 万元为四舍五入。");

        notes.add("注：「账户类」含疑似理财申购 " + amountText(subExpense(TransactionCategoryAnalyzer.SUB_ACCOUNT))
                + "（ZH072011001000Y01 产品实时申购户 1,058.00 万元等），本次未计入理财申购。");

        BigDecimal traffic = wan2(majorExpense(TransactionCategoryAnalyzer.MAJOR_TRANSFER));
        TrafficTop top = trafficOutflowTop();
        if (traffic.signum() > 0 && !top.names.isEmpty()) {
            BigDecimal top3 = wan2(top.top3Sum);
            BigDecimal ratio = top3.multiply(new BigDecimal("100"))
                    .divide(traffic, 1, RoundingMode.HALF_UP);
            notes.add("注：资金往来 TOP3 的 " + ratio + "% 以资金往来 " + wan2Text(traffic)
                    + " 万元为分母，不是占付给外人。");
        }

        notes.add("注：金额按分类汇总净额统计，负数冲正已冲抵，不按绝对值重复计入。");
        return notes;
    }

    /** 去向金额拆分：总述与结论共用同一份计算，避免上下两处口径打架 */
    private DestinationBreakdown destinationBreakdown() {
        DestinationBreakdown b = new DestinationBreakdown();
        if (gap == null) return b;

        IncomeGapAnalyzer.OutflowSplit split = gap.outflowSplit;
        if (split == null || split.total.signum() <= 0) {
            b.rawOut = totalExpense != null ? totalExpense : BigDecimal.ZERO;
            return b;
        }

        // 五桶同源：账户原始总流出、对划、收款方、无交易对方、保险、理财申购都来自同一批记录；
        // 保险改取分类落库的「家庭保险」子类，与收支缺口页签同一个数
        b.rawOut = split.total;
        // 账户总流出与顶部卡片统一读分类 totalExpense（已剔除本人互转）；
        // 梯子里的「减本人互转」用两者差值，保证逐行相减与卡片一致
        b.netOut = categorySummary != null
                ? categorySummary.totalExpense : split.externalOut();
        b.pairOut = b.rawOut.subtract(b.netOut).max(BigDecimal.ZERO);
        b.selfUnpaired = BigDecimal.ZERO;
        // 对手方缺失取分类落库的「对手方缺失」子类，与交易类型统计同一个数
        b.blankOut = missingSubAmount(false);
        // 保险支出改取分类落库的「家庭保险」子类，与交易类型统计、收支缺口页签同一个数
        b.insuranceOut = insuranceOutflow();
        // 理财申购取整个理财类转出再剔除家庭保险，保证证券基金申购也被扣掉，不落进「付给外人」
        b.wealthOut = categorySummary != null
                ? majorAmount(TransactionCategoryAnalyzer.MAJOR_WEALTH, false)
                        .subtract(b.insuranceOut).max(BigDecimal.ZERO)
                : split.wealth;
        // 贷款还款取贷款类六个子类的转出，去向梯子里单列一档，不进「付给外人」
        b.loanRepayOut = loanSubAmount(false);
        // 对手方桶改读分类落库的对手方汇总，不再从流水重建收款方名单
        fillReceiversFromCategory(b);

        b.unassigned = split.residual();
        return b;
    }

    /**
     * 概览「对手方」桶：分类落库的有名对手方转出（剔除本人对划、对手方缺失、保险、理财）。
     * 与风险层集中度、收支缺口对手方名单读同一份 {@code Summary.partyStats}，界面不再单独统计。
     */
    private void fillReceiversFromCategory(DestinationBreakdown b) {
        if (categorySummary == null) return;
        BigDecimal total = BigDecimal.ZERO;
        for (TransactionCategoryAnalyzer.PartyStat party : categorySummary.partyStats.values()) {
            BigDecimal outflow = party.receiverExpense();
            if (outflow.signum() <= 0) continue;
            total = total.add(outflow);
            b.receivers.add(new Receiver(party.displayName, outflow, party.receiverCount(), party.income));
        }
        b.receivers.sort((x, y) -> y.outflow.compareTo(x.outflow));
        b.receiverTotal = total;
    }

    // ==================== 大类/子类取数 ====================

    private BigDecimal majorIncome(String major) {
        if (categorySummary == null) return BigDecimal.ZERO;
        TransactionCategoryAnalyzer.MajorStat stat = categorySummary.get(major);
        return stat == null ? BigDecimal.ZERO : stat.income;
    }

    /** 大类全期转出 */
    private BigDecimal majorExpense(String major) {
        if (categorySummary == null) return BigDecimal.ZERO;
        TransactionCategoryAnalyzer.MajorStat stat = categorySummary.get(major);
        return stat == null ? BigDecimal.ZERO : stat.expense;
    }

    /** 全期子类转出 */
    private BigDecimal subExpense(String subType) {
        if (categorySummary == null) return BigDecimal.ZERO;
        TransactionCategoryAnalyzer.SubStat sub = categorySummary.getSub(subType);
        return sub != null ? sub.expense : BigDecimal.ZERO;
    }

    /** 大类转出笔数：与大类转出金额同一批逐笔记录 */
    private int majorExpenseCount(String major) {
        if (categorySummary == null) return 0;
        int count = 0;
        for (TransactionCategoryAnalyzer.PeriodRecord pr : categorySummary.periodRecords) {
            if (!pr.income && major.equals(pr.major)) count++;
        }
        return count;
    }

    /** 大类转入笔数：与大类转入金额同一批逐笔记录 */
    private int majorIncomeCount(String major) {
        if (categorySummary == null) return 0;
        int count = 0;
        for (TransactionCategoryAnalyzer.PeriodRecord pr : categorySummary.periodRecords) {
            if (pr.income && major.equals(pr.major)) count++;
        }
        return count;
    }

    /** 大类全期转入/转出合计：来源、去向两套拆块共用，保证同一大类只取一个数 */
    private BigDecimal majorAmount(String major, boolean income) {
        if (categorySummary == null) return BigDecimal.ZERO;
        for (TransactionCategoryAnalyzer.MajorStat m : categorySummary.majors) {
            if (m.major.equals(major)) return income ? m.income : m.expense;
        }
        return BigDecimal.ZERO;
    }

    /** 全期子类转入：来源拆分与交易类型统计同源，取分类落库子类 */
    private BigDecimal subIncome(String subType) {
        if (categorySummary == null) return BigDecimal.ZERO;
        TransactionCategoryAnalyzer.SubStat sub = categorySummary.getSub(subType);
        return sub != null ? sub.income : BigDecimal.ZERO;
    }

    /** 贷款类六个子类的转入或转出合计 */
    private BigDecimal loanSubAmount(boolean income) {
        if (categorySummary == null) return BigDecimal.ZERO;
        BigDecimal total = BigDecimal.ZERO;
        for (String subType : LOAN_SUBS) {
            TransactionCategoryAnalyzer.SubStat sub = categorySummary.getSub(subType);
            if (sub == null) continue;
            total = total.add(income ? sub.income : sub.expense);
        }
        return total;
    }

    /** 全期家庭保险转入：与交易类型统计、收支缺口页签同源，取分类落库子类；分类缺失时为空态 */
    private BigDecimal insuranceInflow() {
        if (categorySummary == null) return BigDecimal.ZERO;
        TransactionCategoryAnalyzer.SubStat sub =
                categorySummary.getSub(TransactionCategoryAnalyzer.SUB_INSURANCE);
        return sub != null ? sub.income : BigDecimal.ZERO;
    }

    /** 全期家庭保险转出：与交易类型统计、收支缺口页签同源，取分类落库子类；分类缺失时为空态 */
    private BigDecimal insuranceOutflow() {
        if (categorySummary == null) return BigDecimal.ZERO;
        TransactionCategoryAnalyzer.SubStat sub =
                categorySummary.getSub(TransactionCategoryAnalyzer.SUB_INSURANCE);
        return sub != null ? sub.expense : BigDecimal.ZERO;
    }

    /** 「对手方缺失」全期金额：转入/转出都取分类落库子类，概览与交易类型统计同一个数 */
    private BigDecimal missingSubAmount(boolean income) {
        if (categorySummary == null) return BigDecimal.ZERO;
        TransactionCategoryAnalyzer.CellStat cell =
                categorySummary.allPeriod.subCells.get(TransactionCategoryAnalyzer.SUB_MISSING_PARTY);
        if (cell == null) return BigDecimal.ZERO;
        return income ? cell.income : cell.expense;
    }

    // ==================== 内部结构 ====================

    /** 资金往来 TOP3 聚合结果 */
    private static final class TrafficTop {
        final List<String> names = new ArrayList<>();
        final List<BigDecimal> amounts = new ArrayList<>();
        BigDecimal top3Sum = BigDecimal.ZERO;
    }

    /** 去向拆分结果：字段均为现成结果对象取数，不做新计算 */
    private static class DestinationBreakdown {
        BigDecimal rawOut = BigDecimal.ZERO;
        BigDecimal pairOut = BigDecimal.ZERO;
        /** 对手方为本人姓名但未配上对的转出，已并入对划口径 */
        BigDecimal selfUnpaired = BigDecimal.ZERO;
        BigDecimal wealthOut = BigDecimal.ZERO;
        BigDecimal netOut = BigDecimal.ZERO;
        /** 查得到收款方的对外转出（OutflowSplit.receiver），与 blankOut 互斥 */
        BigDecimal receiverTotal = BigDecimal.ZERO;
        /** 对手方缺失转出：取分类落库的「对手方缺失」子类 */
        BigDecimal blankOut = BigDecimal.ZERO;
        BigDecimal insuranceOut = BigDecimal.ZERO;
        /** 贷款类六个子类的转出合计（还本付息）：单列一档，不计入付给外人 */
        BigDecimal loanRepayOut = BigDecimal.ZERO;
        BigDecimal unassigned = BigDecimal.ZERO;
        final List<Receiver> receivers = new ArrayList<>();

        BigDecimal selfTransferTotal() {
            return pairOut.add(selfUnpaired);
        }
    }

    /** 收款方（已剔除对划、同名、空名、保险、理财），inflow 用于展示双向回流 */
    private static class Receiver {
        final String name;
        final BigDecimal outflow;
        final int count;
        final BigDecimal inflow;

        Receiver(String name, BigDecimal outflow, int count, BigDecimal inflow) {
            this.name = name;
            this.outflow = outflow != null ? outflow : BigDecimal.ZERO;
            this.count = count;
            this.inflow = inflow != null ? inflow : BigDecimal.ZERO;
        }
    }
}
