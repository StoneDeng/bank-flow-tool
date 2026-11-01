package com.bankflow.analysis;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class BasicFlowAnalyzerTest {

    private BasicFlowAnalyzer analyzer;

    @BeforeEach
    void setUp() {
        analyzer = new BasicFlowAnalyzer();
        analyzer.setAmountThreshold(10000);
    }

    @Test
    void testAnalyzeWithProgress_EmptyData() {
        List<List<String>> data = new ArrayList<>();
        assertDoesNotThrow(() -> analyzer.analyzeWithProgress(data));
        assertEquals(0, analyzer.getAnalysisResult().size());
    }

    @Test
    void testAnalyzeWithProgress_OnlyHeader() {
        List<List<String>> data = new ArrayList<>();
        data.add(List.of("名称", "交易金额", "借贷标志", "交易时间", "交易摘要"));
        assertDoesNotThrow(() -> analyzer.analyzeWithProgress(data));
    }

    @Test
    void testAnalyzeWithProgress_NormalData() {
        List<List<String>> data = new ArrayList<>();
        data.add(List.of("名称", "反馈单位", "查询卡号", "交易类型", "借贷标志", "币种", "交易金额", 
                "交易余额", "交易时间", "交易对方名称", "交易对方账号", "交易对方账号开户行", 
                "交易摘要", "交易网点名称", "现金标志", "商户名称", "交易柜员号", "备注"));
        data.add(List.of("张三", "银行A", "123456", "转账", "进", "人民币", "1000.00", 
                "5000.00", "2024-01-01 10:00:00", "李四", "654321", "银行B", 
                "转账收入", "网点1", "N", "", "", ""));
        data.add(List.of("张三", "银行A", "123456", "消费", "出", "人民币", "500.00", 
                "4500.00", "2024-01-02 15:00:00", "超市", "654321", "银行B", 
                "消费支出", "网点1", "N", "", "", ""));

        assertDoesNotThrow(() -> analyzer.analyzeWithProgress(data));
        
        assertNotNull(analyzer.getAnalysisResult());
        assertTrue(analyzer.getAnalysisResult().containsKey("张三"));
        assertTrue(analyzer.getAnalysisResult().containsKey("全局汇总"));
    }

    @Test
    void testGetAnalysisResult() {
        List<List<String>> data = new ArrayList<>();
        data.add(List.of("名称", "反馈单位", "查询卡号", "交易类型", "借贷标志", "币种", "交易金额", 
                "交易余额", "交易时间", "交易对方名称", "交易对方账号", "交易对方账号开户行", 
                "交易摘要", "交易网点名称", "现金标志", "商户名称", "交易柜员号", "备注"));
        data.add(List.of("张三", "银行A", "123456", "转账", "进", "人民币", "1000.00", 
                "5000.00", "2024-01-01 10:00:00", "李四", "654321", "银行B", 
                "转账收入", "网点1", "N", "", "", ""));

        analyzer.analyzeWithProgress(data);
        
        Map<String, Object> result = analyzer.getAnalysisResult();
        assertNotNull(result);
        assertTrue(result.containsKey("张三"));
    }
}