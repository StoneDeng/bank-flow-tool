package com.bankflow.analysis;

import com.bankflow.model.TransactionRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnomalyAnalysisFailureTest {

    @Test
    void detectorFailureIsReportedAsUnsuccessfulInsteadOfEmptyResult() {
        AnomalyDetector failing = new AnomalyDetector() {
            @Override
            public AnomalyResult detectFromRecords(List<TransactionRecord> records) {
                throw new IllegalStateException("boom");
            }
        };
        AnomalyDetectionService service = new AnomalyDetectionService(failing, new AnalysisResultHolder());

        AnomalyDetectionService.AnomalyResult result = service.analyzeFromPreFilteredRecords(
                Collections.singletonList(new TransactionRecord()), "张三",
                new BigDecimal("50000"), new BigDecimal("50000"), 2, new BigDecimal("50000"), 10);

        assertFalse(result.isSuccess());
        assertEquals("boom", result.getErrorMessage());
        assertEquals(0, result.getTotalCount());
    }

    @Test
    void emptyInputIsSuccessfulCollectedEmpty() {
        AnomalyDetectionService service = new AnomalyDetectionService(
                new AnomalyDetector(), new AnalysisResultHolder());

        AnomalyDetectionService.AnomalyResult result = service.analyzeFromPreFilteredRecords(
                Collections.emptyList(), "张三",
                new BigDecimal("50000"), new BigDecimal("50000"), 2, new BigDecimal("50000"), 10);

        assertTrue(result.isSuccess());
        assertEquals(0, result.getTotalCount());
        assertTrue(result.getAnomalyTransactions().isEmpty());
    }
}
