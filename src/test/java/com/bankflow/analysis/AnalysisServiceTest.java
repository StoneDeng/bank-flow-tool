package com.bankflow.analysis;

import com.bankflow.io.DataPreprocessingPipeline;
import com.bankflow.model.TransactionRecord;
import com.bankflow.util.DataFilterUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AnalysisServiceTest {

    private AnalysisService service;

    @BeforeEach
    void setUp() {
        service = new AnalysisService();
        service.setAmountThreshold(10000);
    }

    @Test
    void testAnalyzeWithProgress_NormalData() {
        List<List<String>> data = createTestData();
        
        assertDoesNotThrow(() -> service.analyzeWithProgress(data));
        
        assertNotNull(service.getAnalysisResult());
        assertTrue(service.getAnalysisResult().containsKey("张三"));
    }


    @Test
    void testAnalyzeRelationships() {
        List<List<String>> data = createTestData();
        service.analyzeWithProgress(data);

        List<TransactionRecord> records = new DataPreprocessingPipeline().toTransactions(data);
        RelationshipService.RelationshipResult result =
                service.getRelationshipService().analyzeFromRecords(records, "张三");

        assertNotNull(result);
    }

    @Test
    void testFilterTargetRelatedData() {
        List<List<String>> data = createTestData();
        
        List<List<String>> filtered = DataFilterUtil.filterTargetRelatedData(data, "张三");
        
        assertNotNull(filtered);
        assertTrue(filtered.size() > 1);
    }

    @Test
    void testFilterTargetRelatedData_NoMatch() {
        List<List<String>> data = createTestData();
        
        List<List<String>> filtered = DataFilterUtil.filterTargetRelatedData(data, "不存在的人");
        
        assertNotNull(filtered);
        assertEquals(1, filtered.size());
    }

    @Test
    void testClearResults() {
        List<List<String>> data = createTestData();
        service.analyzeWithProgress(data);
        
        assertNotNull(service.getAnalysisResult());
        
        service.clearResults();
        
        assertNotNull(service.getAnalysisResult());
    }

    private List<List<String>> createTestData() {
        List<List<String>> data = new ArrayList<>();
        data.add(List.of("名称", "反馈单位", "查询卡号", "交易类型", "借贷标志", "币种", "交易金额", 
                "交易余额", "交易时间", "交易对方名称", "交易对方账号", "交易对方账号开户行", 
                "交易摘要", "交易网点名称", "现金标志", "商户名称", "交易柜员号", "备注"));
        data.add(List.of("张三", "银行A", "123456", "转账", "进", "人民币", "10000.00", 
                "50000.00", "2024-01-01 10:00:00", "李四", "654321", "银行B", 
                "转账收入", "网点1", "N", "", "", ""));
        data.add(List.of("张三", "银行A", "123456", "消费", "出", "人民币", "5000.00", 
                "45000.00", "2024-01-02 15:00:00", "超市", "654321", "银行B", 
                "消费支出", "网点1", "N", "", "", ""));
        data.add(List.of("李四", "银行B", "654321", "转账", "出", "人民币", "10000.00", 
                "30000.00", "2024-01-01 10:00:00", "张三", "123456", "银行A", 
                "转账支出", "网点2", "N", "", "", ""));
        return data;
    }

    private List<List<String>> createTestDataWithDuplicates() {
        List<List<String>> data = createTestData();
        data.add(List.of("张三", "银行A", "123456", "转账", "进", "人民币", "10000.00", 
                "50000.00", "2024-01-01 10:00:00", "李四", "654321", "银行B", 
                "转账收入", "网点1", "N", "", "", ""));
        return data;
    }
}