package com.bankflow.ui.visualization;

import com.bankflow.risk.concern.ConcernItem;
import com.bankflow.risk.concern.ConcernLevel;
import com.bankflow.risk.concern.ConcernResult;
import com.bankflow.risk.concern.ConcernStatus;
import com.bankflow.risk.concern.MetricValue;
import org.junit.jupiter.api.Test;

import javax.swing.JLabel;
import javax.swing.JProgressBar;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OverviewTabConcernTest {

    @Test
    void rendersConcernResultWithoutScoreOrProgressComponents() throws Exception {
        AtomicReference<OverviewTab> reference = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            OverviewTab tab = new OverviewTab();
            ConcernResult result = new ConcernResult("张三", Collections.emptyMap(),
                    "run-1", "rules-v1", "metrics-v1", null);
            result.addItem(new ConcernItem("A4", "大额现金脱管", ConcernLevel.KEY, 4)
                    .status(ConcernStatus.HIT)
                    .triggerCondition("存现 ≥100 万元，或取现 ≥300 万元"));
            result.recalculateLevel();
            tab.updateOverview(BigDecimal.ONE, BigDecimal.ONE, 1, 0, 1, 0, 0,
                    result, Collections.singletonMap("现金交易", 1));
            reference.set(tab);
        });

        OverviewTab tab = reference.get();
        assertFalse(containsProgressBar(tab));
        assertTrue(containsText(tab, "重点关注"));
        assertTrue(containsText(tab, "查看依据 ›"));
        assertFalse(containsText(tab, "风险关注点"));
        assertFalse(containsText(tab, "A5  大额现金脱管"));
        assertFalse(containsScoreLabel(tab));
    }

    @Test
    void showsNotAssessedWhenNoConcernResult() throws Exception {
        AtomicReference<OverviewTab> reference = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            OverviewTab tab = new OverviewTab();
            tab.updateOverview(BigDecimal.ONE, BigDecimal.ONE, 1, 0, 1, 0, 0,
                    null, Collections.emptyMap());
            reference.set(tab);
        });

        assertTrue(containsText(reference.get(), "未评估"));
        assertFalse(containsText(reference.get(), "未生成关注点"));
    }

    @Test
    void noneWithUnknownItemsExplainsWhyItIsNotConclusive() throws Exception {
        AtomicReference<OverviewTab> reference = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            OverviewTab tab = new OverviewTab();
            ConcernResult result = new ConcernResult("张三", Collections.emptyMap(),
                    "run-1", "concern-v1", "metrics-v1", null);
            result.addItem(new ConcernItem("B2", "快进快出", ConcernLevel.SUGGESTED, 7)
                    .status(ConcernStatus.UNKNOWN)
                    .unknownReason("资金爆发期结果未落库"));
            result.recalculateLevel();
            tab.updateOverview(BigDecimal.ONE, BigDecimal.ONE, 1, 0, 1, 0, 0,
                    result, Collections.emptyMap());
            reference.set(tab);
        });

        assertTrue(containsText(reference.get(), "当前数据下未见关注点 · 1 项无法判断"));
    }

    @Test
    void formatsNumericMetricsAndKeepsUnitsSeparate() throws Exception {
        Method number = OverviewTab.class.getDeclaredMethod("formatMetricNumber", MetricValue.class);
        Method unit = OverviewTab.class.getDeclaredMethod("metricUnit", MetricValue.class);
        number.setAccessible(true);
        unit.setAccessible(true);

        MetricValue amount = MetricValue.number("不明转入", new BigDecimal("130556640.86"), "元", "unexplainedInflow");
        MetricValue ratio = MetricValue.number("不明转入占比", new BigDecimal("0.9939"), "", "unexplainedShare");
        MetricValue count = MetricValue.number("不明转入笔数", new BigDecimal("4707"), "笔", "unexplainedCount");
        MetricValue multiple = MetricValue.number("登记价/申报收入", new BigDecimal("2.5"), "", "registeredAssetValue/periodTaxIncome");

        // 卡片金额统一万元口径：元值除以 10000、保留两位，单位显示为「万元」
        assertEquals("13,055.66", number.invoke(null, amount));
        assertEquals("万元", unit.invoke(null, amount));
        assertEquals("99.39%", number.invoke(null, ratio));
        assertEquals("", unit.invoke(null, ratio));
        assertEquals("4,707", number.invoke(null, count));
        assertEquals("笔", unit.invoke(null, count));
        assertEquals("2.50 倍", number.invoke(null, multiple));
        assertEquals("", unit.invoke(null, multiple));
    }

    private static boolean containsProgressBar(Component component) {
        if (component instanceof JProgressBar) return true;
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                if (containsProgressBar(child)) return true;
            }
        }
        return false;
    }

    private static boolean containsText(Component component, String text) {
        if (component instanceof JLabel && text.equals(((JLabel) component).getText())) return true;
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                if (containsText(child, text)) return true;
            }
        }
        return false;
    }

    private static boolean containsScoreLabel(Component component) {
        if (component instanceof JLabel) {
            String text = ((JLabel) component).getText();
            if (text != null && (text.contains("满分") || text.matches("\\d+(\\.\\d+)?\\s*分"))) return true;
        }
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                if (containsScoreLabel(child)) return true;
            }
        }
        return false;
    }
}
