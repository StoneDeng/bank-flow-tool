package com.bankflow.analysis;

import com.bankflow.model.TransactionRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FundFlowServiceNoPreScanTest {

    @Test
    void 无命中主体时仍由分析器统一返回空结果() {
        FundFlowAnalyzer analyzer = mock(FundFlowAnalyzer.class);
        BigDecimal threshold = new BigDecimal("100000");
        List<TransactionRecord> records = Collections.singletonList(TransactionRecord.builder()
                .name("张三")
                .amount(new BigDecimal("1000"))
                .build());
        when(analyzer.analyzeFullChainFromRecords(records, "李四", 3, threshold))
                .thenReturn(Collections.emptyList());
        FundFlowService service = new FundFlowService(analyzer, new AnalysisResultHolder());

        service.analyzeFromRecords(records, "李四", 3, threshold);

        verify(analyzer).analyzeFullChainFromRecords(records, "李四", 3, threshold);
    }
}
