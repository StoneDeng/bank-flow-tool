package com.bankflow.ui.visualization;

import com.bankflow.analysis.query.OverviewNarrative;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 锁定「钱去了哪」弹窗的减法恒等式：
 * 总流出（已剔除本人互转）− 理财申购 − 保险支出 − 贷款还款 = 付给外人，
 * 本人互转与账户原始总流出不再出现在梯子里；收入类留在构成区，不参与减法。
 */
class DestinationLadderIdentityTest {

    @Test
    void 去向减法必须等于付给外人且收入类不参与减法() {
        BigDecimal net = new BigDecimal("127627622.06");
        BigDecimal wealth = new BigDecimal("20233650.00");
        BigDecimal trust = new BigDecimal("16823650");
        BigDecimal securities = new BigDecimal("3410000");
        BigDecimal insurance = new BigDecimal("9794098.90");
        BigDecimal loan = new BigDecimal("1946383.11");

        List<OverviewNarrative.LadderRow> rows = OverviewNarrative.buildDestinationLadderRows(
                net, wealth, trust, securities, insurance, loan);

        assertEquals("总流出", rows.get(0).action);
        assertFalse(rows.stream().anyMatch(r -> r.action.contains("本人")),
                "本人互转已在总量里剔除，不得再作为梯子行");
        assertFalse(rows.stream().anyMatch(r -> r.action.contains("账户原始")),
                "账户原始总流出不再展示，梯子从净额口径起步");
        assertFalse(rows.stream().anyMatch(r -> r.action.contains("收入类")),
                "收入类留在构成区，不再作为梯子减项");

        assertTrue(rows.stream().anyMatch(r -> r.action.startsWith("减 理财申购（信托理财")
                        && r.action.contains("证券基金")),
                "理财申购需在行内保留信托理财/证券基金短标注");
        assertTrue(rows.stream().anyMatch(r -> r.action.equals("减 保险支出（家庭保险）")));
        assertTrue(rows.stream().anyMatch(r -> r.action.equals("减 贷款还款")),
                "贷款还款行只留短标注，分项说明放在注释区");

        BigDecimal deductions = rows.stream()
                .filter(r -> r.action.startsWith("减 "))
                .map(this::parse)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal paid = parse(rows.stream()
                .filter(r -> r.emphasis)
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺少「＝ 付给外人」行")));

        assertEquals(0, parse(rows.get(0)).subtract(deductions).compareTo(paid),
                "总流出 − Σ减项 必须等于付给外人");
        assertEquals(0, new BigDecimal("9565.34").compareTo(paid));
    }

    @Test
    void 四行构成与付给外人相差一分钱时必须如实标注尾差() {
        List<BigDecimal> parts = Arrays.asList(
                new BigDecimal("50426526.46"),  // 资金往来 5,042.65
                new BigDecimal("32421543.64"),  // 待核实 3,242.15
                new BigDecimal("12413107.95"),  // 消费类 1,241.31
                new BigDecimal("392312"));      // 收入类转出 39.23
        String noTail = OverviewNarrative.compositionTailNote("付给外人",
                new BigDecimal("95653400"), parts);
        assertEquals("", noTail, "四行显示值正好 9,565.34 时不应出现尾差说明");

        String note = OverviewNarrative.compositionTailNote("付给外人",
                new BigDecimal("95653500"), parts);
        assertTrue(note.contains("9,565.34"), "四行显示值相加应为 9,565.34，实际：" + note);
        assertTrue(note.contains("0.01"), "应如实标注 0.01 万元尾差，实际：" + note);
    }

    private BigDecimal parse(OverviewNarrative.LadderRow row) {
        String amount = row.amount.replace(" 万元", "").replace(",", "").trim();
        return new BigDecimal(amount);
    }
}
