package com.bankflow.ui.visualization;

import com.bankflow.analysis.query.OverviewNarrative;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 锁定「钱从哪来」弹窗的减法恒等式：
 * 总流入 − Σ各行减项 = 外部来源，且减项只要不为 0 就必须出行（含负数冲正）。
 */
class SourceLadderIdentityTest {

    @Test
    void 减项合计必须与外部来源吻合且负数贷款行不能隐藏() {
        OverviewNarrative.SourceBlocks b = new OverviewNarrative.SourceBlocks();
        b.raw = new BigDecimal("90416000");          // 9,041.60 万
        b.redeem = new BigDecimal("22554000");       // 2,255.40 万（理财类转入剔保险）
        b.insurance = new BigDecimal("6013800");     // 601.38 万
        b.loanInflow = new BigDecimal("-14218400");  // -1,421.84 万（贷款类冲正）
        b.familyInflow = BigDecimal.ZERO;
        b.selfTransfer = new BigDecimal("7065800");  // 706.58 万，已在总流入外
        b.selfTransferCount = 244;

        List<OverviewNarrative.LadderRow> rows = OverviewNarrative.buildSourceLadderRows(b);

        assertTrue(rows.stream().anyMatch(r -> r.action.startsWith("减 贷款放款")),
                "负数贷款转入也必须出行，否则行面减法和结论对不上");
        assertFalse(rows.stream().anyMatch(r -> r.action.startsWith("减 本人")),
                "本人互转已从总流入中剔除，不得再作为减项参与相减");
        assertFalse(rows.stream().anyMatch(r -> r.action.startsWith("本人互转")),
                "本人互转不得作为梯子行出现");
        assertFalse(rows.stream().anyMatch(r -> r.action.startsWith("待核实")),
                "待核实净额不得作为梯子行出现");

        BigDecimal raw = parse(rows.get(0));
        BigDecimal deductions = rows.stream()
                .filter(r -> r.action.startsWith("减 "))
                .map(this::parse)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal external = parse(rows.stream()
                .filter(r -> r.emphasis)
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺少「＝ 外部来源」行")));

        assertEquals(0, raw.subtract(deductions).compareTo(external),
                "总流入 − Σ减项 必须等于外部来源");
        assertEquals(0, new BigDecimal("7606.66").compareTo(external));
    }

    @Test
    void 收入类作为首个减项后外部来源不含工资代发() {
        OverviewNarrative.SourceBlocks b = new OverviewNarrative.SourceBlocks();
        b.raw = new BigDecimal("90416000");          // 9,041.60 万
        b.incomeInflow = new BigDecimal("20384700"); // 2,038.47 万
        b.salaryGross = new BigDecimal("20378500");  // 2,037.85 万
        b.interestIncome = new BigDecimal("6200");   // 0.62 万
        b.redeem = new BigDecimal("22554000");       // 2,255.40 万
        b.insurance = new BigDecimal("6013800");     // 601.38 万
        b.loanInflow = new BigDecimal("-14218400");  // -1,421.84 万

        List<OverviewNarrative.LadderRow> rows = OverviewNarrative.buildSourceLadderRows(b);

        assertEquals("减 收入类（工资代发 2,037.85、利息 0.62）", rows.get(1).action,
                "收入类必须是第一个减项，且在行面写清工资与利息构成");
        assertEquals("2,038.47 万元", rows.get(1).amount);
        assertEquals("减 理财赎回", rows.get(2).action);
        assertEquals("减 保险流入（家庭保险）", rows.get(3).action);
        assertEquals("减 贷款放款（还款冲正）", rows.get(4).action);

        BigDecimal external = parse(rows.stream()
                .filter(r -> r.emphasis)
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺少外部来源行")));
        assertEquals(0, new BigDecimal("5568.19").compareTo(external),
                "总收入类后外部来源（不含工资代发）应为 5,568.19 万元");
    }

    @Test
    void 四行构成相加与外部来源相差一分钱时必须如实标注尾差() {
        BigDecimal external = new BigDecimal("76066600"); // 7,606.66 万
        List<BigDecimal> parts = java.util.Arrays.asList(
                new BigDecimal("20384700"),  // 收入类 2,038.47
                new BigDecimal("31848000"),  // 资金往来 3,184.80
                new BigDecimal("23824800"),  // 待核实 2,382.48
                new BigDecimal("9000"));     // 消费退款冲回 0.90
        String note = OverviewNarrative.compositionTailNote(external, parts);
        assertTrue(note.contains("7,606.65"), "四行显示值相加应为 7,606.65，实际：" + note);
        assertTrue(note.contains("0.01"), "应如实标注 0.01 万元尾差，实际：" + note);

        String noTail = OverviewNarrative.compositionTailNote(new BigDecimal("76066500"),
                java.util.Arrays.asList(new BigDecimal("20384700"), new BigDecimal("31848000"),
                        new BigDecimal("23824800"), new BigDecimal("9000")));
        assertEquals("", noTail, "相加完全相等时不应出现尾差说明");
    }

    private BigDecimal parse(OverviewNarrative.LadderRow row) {
        String amount = row.amount.replace(" 万元", "").replace(",", "").trim();
        return new BigDecimal(amount);
    }
}
