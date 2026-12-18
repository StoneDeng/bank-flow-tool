package com.bankflow.analysis.query;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.List;

/**
 * 概览「钱从哪来 / 钱去了哪」浮层的叙事结果。
 * <p>
 * 计算与中文文案从 {@code OverviewTab} 原样搬迁：梯子行、构成区、注释区、标题下灰字
 * 都在这里一次算好，界面只负责排版与渲染。阶梯恒等式与尾差说明保持静态纯计算，
 * 供浮层与单元测试共用。
 */
public class OverviewNarrative {

    /** 梯子行：左侧动作、右侧金额（万元） */
    public static final class LadderRow {
        public final String action;
        public final String amount;
        public final boolean emphasis;
        /** 悬停提示（如待核实五类构成），null 表示无 */
        public final String tip;

        public LadderRow(String action, String amount, boolean emphasis) {
            this(action, amount, emphasis, null);
        }

        public LadderRow(String action, String amount, boolean emphasis, String tip) {
            this.action = action;
            this.amount = amount;
            this.emphasis = emphasis;
            this.tip = tip;
        }
    }

    /** 构成区一行：类别、金额、构成说明 */
    public static final class CompositionRow {
        public final String label;
        public final String amount;
        public final String detail;

        public CompositionRow(String label, String amount, String detail) {
            this.label = label;
            this.amount = amount;
            this.detail = detail;
        }
    }

    /** 来源条与浮层共用的拆块口径 */
    public static final class SourceBlocks {
        public BigDecimal raw = BigDecimal.ZERO;
        public BigDecimal salaryGross = BigDecimal.ZERO;
        /** 利息收入：与工资同属收入类，收入类梯子行的明细用 */
        public BigDecimal interestIncome = BigDecimal.ZERO;
        /** 收入类转入合计（工资 + 利息等）：单列为减项，外部来源不再含工资代发 */
        public BigDecimal incomeInflow = BigDecimal.ZERO;
        public BigDecimal insurance = BigDecimal.ZERO;
        public BigDecimal redeem = BigDecimal.ZERO;
        /** 贷款类转入合计（放款/退款）：从外部来源里单列减掉，避免举债被读成收入 */
        public BigDecimal loanInflow = BigDecimal.ZERO;
        /** 家庭往来转入：家庭成员给的钱单独一档 */
        public BigDecimal familyInflow = BigDecimal.ZERO;
        /** 本人互转（已配对对划 + 同名本人划转）转入：已剔除在总流入外，单列展示 */
        public BigDecimal selfTransfer = BigDecimal.ZERO;
        public int selfTransferCount;
    }

    /** 来源梯子的纯计算：行面金额与实际相减都用 wan2 之后的万元值，保证「逐行相减 = 外部来源」。 */
    public static List<LadderRow> buildSourceLadderRows(SourceBlocks b) {
        BigDecimal raw = wan2(b.raw);
        BigDecimal redeem = wan2(b.redeem);
        BigDecimal insurance = wan2(b.insurance);
        BigDecimal loan = wan2(b.loanInflow);
        BigDecimal family = wan2(b.familyInflow);
        BigDecimal income = wan2(b.incomeInflow);
        BigDecimal external = raw.subtract(redeem).subtract(insurance).subtract(loan)
                .subtract(family).subtract(income);

        List<LadderRow> rows = new ArrayList<>();
        rows.add(new LadderRow("总流入", wan2Text(raw) + " 万元", false));
        if (income.signum() != 0) {
            rows.add(new LadderRow("减 收入类（工资代发 " + wan2Text(wan2(b.salaryGross))
                            + "、利息 " + wan2Text(wan2(b.interestIncome)) + "）",
                    wan2Text(income) + " 万元", false));
        }
        if (redeem.signum() != 0) {
            rows.add(new LadderRow("减 理财赎回", wan2Text(redeem) + " 万元", false));
        }
        if (insurance.signum() != 0) {
            rows.add(new LadderRow("减 保险流入（家庭保险）", wan2Text(insurance) + " 万元", false));
        }
        if (loan.signum() != 0) {
            rows.add(new LadderRow("减 贷款放款（还款冲正）", wan2Text(loan) + " 万元", false));
        }
        if (family.signum() != 0) {
            rows.add(new LadderRow("减 家庭往来", wan2Text(family) + " 万元", false));
        }
        rows.add(new LadderRow("＝ 外部来源", wan2Text(external) + " 万元", true));
        return rows;
    }

    /**
     * 去向梯子的纯计算：行面金额与实际相减都用 wan2 之后的万元值，
     * 保证「总流出 − Σ减项 = 付给外人」。本人互转已在总量里剔除，不作为梯子行；
     * 收入类不参与减法，留在构成区展示。贷款还款行只留短标注，分项说明放在弹窗注释区。
     */
    public static List<LadderRow> buildDestinationLadderRows(BigDecimal netOut, BigDecimal wealthOut,
                                                             BigDecimal trustOut, BigDecimal securitiesOut,
                                                             BigDecimal insuranceOut, BigDecimal loanRepayOut) {
        List<LadderRow> rows = new ArrayList<>();
        BigDecimal net = wan2(netOut);
        if (net.signum() <= 0) return rows;
        BigDecimal wealth = wan2(wealthOut);
        BigDecimal insurance = wan2(insuranceOut);
        BigDecimal loan = wan2(loanRepayOut);
        BigDecimal paid = destinationPaid(netOut, wealthOut, insuranceOut, loanRepayOut);
        rows.add(new LadderRow("总流出", wan2Text(net) + " 万元", false));
        if (wealth.signum() != 0) {
            rows.add(new LadderRow("减 理财申购（信托理财 " + wan2Text(wan2(trustOut))
                            + "、证券基金 " + wan2Text(wan2(securitiesOut)) + "）",
                    wan2Text(wealth) + " 万元", false));
        }
        if (insurance.signum() != 0) {
            rows.add(new LadderRow("减 保险支出（家庭保险）", wan2Text(insurance) + " 万元", false));
        }
        if (loan.signum() != 0) {
            rows.add(new LadderRow("减 贷款还款", wan2Text(loan) + " 万元", false));
        }
        rows.add(new LadderRow("＝ 付给外人", wan2Text(paid) + " 万元", true));
        return rows;
    }

    /**
     * 付给外人 = 总流出 − 理财申购 − 保险支出 − 贷款还款，
     * 全程用万元两位展示值相减，保证与梯子逐行结果一致。
     */
    public static BigDecimal destinationPaid(BigDecimal netOut, BigDecimal wealthOut,
                                             BigDecimal insuranceOut, BigDecimal loanRepayOut) {
        return wan2(netOut).subtract(wan2(wealthOut)).subtract(wan2(insuranceOut))
                .subtract(wan2(loanRepayOut));
    }

    /** 各行显示值（万元两位）相加与外部来源的尾差说明；无尾差返回空串。 */
    public static String compositionTailNote(BigDecimal external, List<BigDecimal> parts) {
        return compositionTailNote("外部来源", external, parts);
    }

    /** 各行显示值相加与指定合计（元）的尾差说明；无尾差返回空串 */
    public static String compositionTailNote(String noun, BigDecimal total, List<BigDecimal> parts) {
        return compositionTailNoteFromWan(noun, wan2(total), parts);
    }

    /** 各行显示值相加与指定合计（万元）的尾差说明；无尾差返回空串 */
    public static String compositionTailNoteFromWan(String noun, BigDecimal totalWan, List<BigDecimal> parts) {
        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal p : parts) sum = sum.add(wan2(p));
        BigDecimal diff = totalWan.subtract(sum);
        if (diff.signum() == 0) return "";
        return rowWord(parts.size()) + "行相加 " + wan2Text(sum) + " 万元，与" + noun
                + "相差 " + wan2Text(diff.abs()) + " 万元（四舍五入尾差）";
    }

    /** 子类显示值（万元两位）相加与大类的尾差说明；无尾差返回空串 */
    public static String subTailNote(BigDecimal major, List<BigDecimal> parts) {
        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal p : parts) sum = sum.add(wan2(p));
        BigDecimal diff = wan2(major).subtract(sum);
        if (diff.signum() == 0) return "";
        return "子类相加 " + wan2Text(sum) + " 万元，与大类相差 " + wan2Text(diff.abs())
                + " 万元（四舍五入尾差）";
    }

    /** 构成行数的中文写法，避免构成行数变化后文案仍写死「四行」 */
    private static String rowWord(int rows) {
        switch (rows) {
            case 1: return "一";
            case 2: return "二";
            case 3: return "三";
            case 4: return "四";
            case 5: return "五";
            default: return String.valueOf(rows);
        }
    }

    /** 元 → 万元（两位小数），用于按展示值做分项加减 */
    public static BigDecimal wan2(BigDecimal amount) {
        return (amount == null ? BigDecimal.ZERO : amount)
                .movePointLeft(4).setScale(2, RoundingMode.HALF_UP);
    }

    public static String wan2Text(BigDecimal wanAmount) {
        return new DecimalFormat("#,##0.00").format(wanAmount);
    }

    /** 金额统一以万元两位展示 */
    public static String amountText(BigDecimal v) {
        return wan2Text(wan2(v)) + " 万元";
    }

    /** 笔数：千分位，与金额展示同一阅读习惯 */
    public static String countText(int count) {
        return new DecimalFormat("#,##0").format(count);
    }

    // ==================== 一次浮层的完整叙事 ====================

    /** 是否来源（钱从哪来）叙事 */
    public final boolean sourceMode;
    /** 来源拆块；去向叙事为 null */
    public final SourceBlocks source;
    /** 梯子行 */
    public final List<LadderRow> ladderRows;
    /** 构成区行；为空表示不展示构成区 */
    public final List<CompositionRow> compositionRows;
    /** 构成区合计文本 */
    public final String compositionTotalText;
    /** 构成区尾差说明，可空 */
    public final String compositionTailNote;
    /** 注释区条目（仅构成区展示时一并展示） */
    public final List<String> notes;
    /** 标题下灰字，null 表示不展示 */
    public final String caption;

    public OverviewNarrative(boolean sourceMode, SourceBlocks source, List<LadderRow> ladderRows,
                             List<CompositionRow> compositionRows, String compositionTotalText,
                             String compositionTailNote, List<String> notes, String caption) {
        this.sourceMode = sourceMode;
        this.source = source;
        this.ladderRows = ladderRows;
        this.compositionRows = compositionRows;
        this.compositionTotalText = compositionTotalText;
        this.compositionTailNote = compositionTailNote;
        this.notes = notes;
        this.caption = caption;
    }
}
