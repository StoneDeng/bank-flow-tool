package com.bankflow.ui;

import org.junit.jupiter.api.Test;

import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableRowSorter;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 汇总流水列筛选的空条件短路测试：
 * 条件全空时不得安装 RowFilter，也不得对 94 万行逐列调用 getValueAt（那是 EDT 上 13s 的来源）。
 */
public class SummaryFlowPanelFilterTest {

    /** 统计单元格读取次数，用来证明“没有走到全量过滤” */
    private static class CountingModel extends AbstractTableModel {
        private final Object[] columnNames;
        private final int rowCount;
        int getValueAtCalls;

        CountingModel(Object[] columnNames, int rowCount) {
            this.columnNames = columnNames;
            this.rowCount = rowCount;
        }

        @Override
        public int getRowCount() {
            return rowCount;
        }

        @Override
        public int getColumnCount() {
            return columnNames.length;
        }

        @Override
        public String getColumnName(int column) {
            return columnNames[column].toString();
        }

        @Override
        public Object getValueAt(int row, int column) {
            getValueAtCalls++;
            return column + ":" + row;
        }
    }

    private static final Set<Integer> NO_TRACE = Collections.<Integer>emptySet();

    @Test
    public void 条件全空时不安装过滤器且不遍历单元格() throws Exception {
        AtomicInteger installed = new AtomicInteger(-1);
        AtomicInteger cellReads = new AtomicInteger(-1);
        SwingUtilities.invokeAndWait(() -> {
            CountingModel model = new CountingModel(new Object[]{"名称", "金额"}, 3);
            TableRowSorter<CountingModel> sorter = new TableRowSorter<>(model);
            List<JComponent> comps = Arrays.asList(new JTextField(""), new JTextField(""));
            boolean didInstall = SummaryFlowPanel.installSummaryFilter(
                    sorter, comps, NO_TRACE, "", null);
            installed.set(didInstall ? 1 : 0);
            cellReads.set(model.getValueAtCalls);
        });
        assertEquals(0, installed.get(), "空条件不应安装 RowFilter");
        assertEquals(0, cellReads.get(), "空条件不应触发任何 getValueAt（全量过滤的代价）");
    }

    @Test
    public void 条件未变时不重复安装过滤器() throws Exception {
        AtomicInteger first = new AtomicInteger(-1);
        AtomicInteger second = new AtomicInteger(-1);
        AtomicInteger readsAfterFirst = new AtomicInteger();
        AtomicInteger readsAfterSecond = new AtomicInteger();
        SwingUtilities.invokeAndWait(() -> {
            CountingModel model = new CountingModel(new Object[]{"名称", "金额"}, 3);
            TableRowSorter<CountingModel> sorter = new TableRowSorter<>(model);
            JTextField name = new JTextField("张三");
            List<JComponent> comps = Arrays.asList(name, new JTextField(""));
            String key = SummaryFlowPanel.summaryFilterCondKey(comps, NO_TRACE);
            first.set(SummaryFlowPanel.installSummaryFilter(sorter, comps, NO_TRACE, key, null) ? 1 : 0);
            readsAfterFirst.set(model.getValueAtCalls);
            second.set(SummaryFlowPanel.installSummaryFilter(sorter, comps, NO_TRACE, key, key) ? 1 : 0);
            readsAfterSecond.set(model.getValueAtCalls);
            assertEquals(key, SummaryFlowPanel.summaryFilterCondKey(comps, NO_TRACE));
        });
        assertEquals(1, first.get(), "首次有条件必须安装过滤器");
        assertTrue(readsAfterFirst.get() > 0, "有条件时过滤器需要读取单元格");
        assertEquals(0, second.get(), "条件未变时不应重复安装");
        assertEquals(readsAfterFirst.get(), readsAfterSecond.get(), "重复安装不应再触发新的全量遍历");
    }

    @Test
    public void 条件清空时移除过滤器() throws Exception {
        AtomicInteger installed = new AtomicInteger(-1);
        AtomicInteger filterIsNull = new AtomicInteger(-1);
        SwingUtilities.invokeAndWait(() -> {
            CountingModel model = new CountingModel(new Object[]{"名称", "金额"}, 3);
            TableRowSorter<CountingModel> sorter = new TableRowSorter<>(model);
            JTextField name = new JTextField("张三");
            List<JComponent> comps = Arrays.asList(name, new JTextField(""));
            String keyWithCondition = SummaryFlowPanel.summaryFilterCondKey(comps, NO_TRACE);
            SummaryFlowPanel.installSummaryFilter(sorter, comps, NO_TRACE, keyWithCondition, null);

            name.setText("");
            String emptyKey = SummaryFlowPanel.summaryFilterCondKey(comps, NO_TRACE);
            boolean removed = SummaryFlowPanel.installSummaryFilter(
                    sorter, comps, NO_TRACE, emptyKey, keyWithCondition);
            installed.set(removed ? 1 : 0);
            filterIsNull.set(sorter.getRowFilter() == null ? 1 : 0);
        });
        assertEquals(1, installed.get(), "清空条件时应移除已安装的过滤器");
        assertEquals(1, filterIsNull.get(), "清空条件后 getRowFilter() 必须为 null");
    }

    @Test
    public void 下拉全部选项与空输入视为无条件() throws Exception {
        AtomicInteger keyIsEmpty = new AtomicInteger(-1);
        SwingUtilities.invokeAndWait(() -> {
            JComboBox<String> combo = new JComboBox<>(new String[]{"--全部--", "收入"});
            combo.setSelectedIndex(0);
            List<JComponent> comps = Arrays.asList(new JTextField("  "), combo);
            keyIsEmpty.set(SummaryFlowPanel.summaryFilterCondKey(comps, NO_TRACE).isEmpty() ? 1 : 0);
        });
        assertEquals(1, keyIsEmpty.get());
    }
}
