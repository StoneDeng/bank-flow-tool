package com.bankflow.ui;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class SummaryTableModelTest {

    @Test
    void 虚拟模型保持源行映射并投影隐藏列() {
        List<List<String>> data = Arrays.asList(
                Arrays.asList("名称", "隐藏列", "金额"),
                Arrays.asList("张三", "A", "100"),
                Arrays.asList("李四", "B", "200"));
        SummaryFlowPanel.SummaryTableModel model = new SummaryFlowPanel.SummaryTableModel();

        model.setData(data, Arrays.asList("名称", "金额"), new int[]{0, 2});

        assertEquals(2, model.getRowCount());
        assertEquals(2, model.getColumnCount());
        assertEquals("名称", model.getColumnName(0));
        assertEquals("张三", model.getValueAt(0, 0));
        assertEquals("100", model.getValueAt(0, 1));
        assertEquals("李四", model.getValueAt(1, 0));
        assertFalse(model.isCellEditable(0, 0));
    }

    @Test
    void 缺列与空值保持旧模型空字符串语义() {
        List<List<String>> data = Arrays.asList(
                Collections.singletonList("名称"),
                Collections.singletonList("张三"),
                null);
        SummaryFlowPanel.SummaryTableModel model = new SummaryFlowPanel.SummaryTableModel();

        model.setData(data, Collections.singletonList("名称"), new int[]{0});

        assertEquals(2, model.getRowCount());
        assertEquals("张三", model.getValueAt(0, 0));
        assertEquals("", model.getValueAt(1, 0));
    }

    @Test
    void 清空后行列归零且不持有旧数据() {
        SummaryFlowPanel.SummaryTableModel model = new SummaryFlowPanel.SummaryTableModel();
        model.setData(Arrays.asList(Collections.singletonList("名称"), Collections.singletonList("张三")),
                Collections.singletonList("名称"), new int[]{0});

        model.clear();

        assertEquals(0, model.getRowCount());
        assertEquals(0, model.getColumnCount());
    }
}
