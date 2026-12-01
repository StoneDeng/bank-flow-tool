package com.bankflow.model;

import com.bankflow.risk.concern.ConcernResult;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnalysisResultStoreConcernTest {

    @Test
    void vehicleCountPrefersVinAndFallsBackToPlate() {
        AnalysisResultStore store = new AnalysisResultStore();
        store.setVehicleRecords(Arrays.asList(
                vehicle("张三", "VIN-1", "京A1"),
                vehicle("张三", "VIN-1", "京A2"),
                vehicle("张三", null, "京A3"),
                vehicle("张三", "", " 京A3 "),
                vehicle("李四", "VIN-1", "京A1")));

        assertEquals(2, store.getVehicleUnitCount("张三"));
        assertEquals(1, store.getVehicleUnitCount("李四"));
        assertTrue(store.isVehicleDedupComplete("张三"));
    }

    @Test
    void vehicleWithoutVinOrPlateIsNotSilentlyMerged() {
        AnalysisResultStore store = new AnalysisResultStore();
        store.setVehicleRecords(Arrays.asList(vehicle("张三", null, null), vehicle("张三", "", "")));

        assertEquals(2, store.getVehicleUnitCount("张三"));
        assertFalse(store.isVehicleDedupComplete("张三"));
    }

    @Test
    void personSwitchRestoresConcernResultAndVersions() {
        AnalysisResultStore store = new AnalysisResultStore();
        ConcernResult result = new ConcernResult("张三", null, "run-1", "concern-v1", "metrics-v6", null);
        AnalysisResultStore.PersonAnalysis cached = new AnalysisResultStore.PersonAnalysis();
        cached.setConcernResult(result);
        cached.setAnalysisRunId("run-1");
        cached.setRulesetVersion("concern-v1");
        cached.setMetricSchemaVersion("metrics-v6");
        cached.setOriginalTotalTransactionCount(123);
        cached.setAnomalyAnalysisSucceeded(true);
        store.getPersonAnalysisMap().put("张三", cached);

        store.loadPersonAnalysis("张三");

        assertSame(result, store.getConcernResult());
        assertEquals("run-1", store.getAnalysisRunId());
        assertEquals("concern-v1", store.getRulesetVersion());
        assertEquals("metrics-v6", store.getMetricSchemaVersion());
        assertEquals(123, store.getOriginalTotalTransactionCount());
        assertTrue(store.isAnomalyAnalysisComplete());
    }

    @Test
    void personSwitchDropsMetricsV4ResultAfterSchemaBump() {
        AnalysisResultStore store = new AnalysisResultStore();
        // ruleset 未变、指标口径旧：仍必须失效，避免旧关注点继续渲染
        ConcernResult stale = new ConcernResult("张三", null, "run-1", "concern-v1", "metrics-v4", null);
        AnalysisResultStore.PersonAnalysis cached = new AnalysisResultStore.PersonAnalysis();
        cached.setConcernResult(stale);
        cached.setRulesetVersion("concern-v1");
        cached.setMetricSchemaVersion("metrics-v4");
        store.getPersonAnalysisMap().put("张三", cached);

        store.loadPersonAnalysis("张三");

        assertNull(store.getConcernResult());
    }

    @Test
    void personSwitchDropsConcernResultWhenVersionIsStale() {
        AnalysisResultStore store = new AnalysisResultStore();
        ConcernResult stale = new ConcernResult("张三", null, "run-1", "concern-v0", "metrics-v1", null);
        AnalysisResultStore.PersonAnalysis cached = new AnalysisResultStore.PersonAnalysis();
        cached.setConcernResult(stale);
        cached.setRulesetVersion("concern-v0");
        cached.setMetricSchemaVersion("metrics-v1");
        store.getPersonAnalysisMap().put("张三", cached);

        store.loadPersonAnalysis("张三");

        assertNull(store.getConcernResult());
        assertFalse(store.isAnomalyAnalysisComplete());
    }

    private static VehicleRecord vehicle(String owner, String vin, String plate) {
        VehicleRecord record = new VehicleRecord();
        record.setOwnerName(owner);
        record.setVin(vin);
        record.setPlateNumber(plate);
        return record;
    }
}
