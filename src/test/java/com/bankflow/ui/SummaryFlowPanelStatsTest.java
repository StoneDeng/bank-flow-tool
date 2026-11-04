package com.bankflow.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 汇总金额统计「后台计算 + EDT 贴标签」的版本校验测试：
 * 后台任务提交后数据/行数发生变化时，旧结果必须被丢弃，不能贴到新表上。
 */
public class SummaryFlowPanelStatsTest {

    @Test
    public void 版本一致且行数一致时结果可用() {
        assertTrue(SummaryFlowPanel.summaryStatsResultUsable(5, 5, 947_678, 947_678));
    }

    @Test
    public void 数据版本变化后旧结果不可用() {
        // 后台算完后数据被刷新（summaryStatsVersion 递增）→ 旧结果丢弃
        assertFalse(SummaryFlowPanel.summaryStatsResultUsable(4, 5, 947_678, 947_678));
    }

    @Test
    public void 行数变化后旧结果不可用() {
        // 版本未变但 model 行数已变（同一版本内重建了表）→ 旧结果丢弃
        assertFalse(SummaryFlowPanel.summaryStatsResultUsable(5, 5, 947_678, 947_000));
        // 表已清空（model 为 null 时调用方传 -1）→ 旧结果丢弃
        assertFalse(SummaryFlowPanel.summaryStatsResultUsable(5, 5, 947_678, -1));
    }
}
