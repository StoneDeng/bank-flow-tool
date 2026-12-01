package com.bankflow.ui.visualization;

import com.bankflow.risk.concern.EvidenceRef;
import com.bankflow.risk.concern.EvidenceType;
import org.junit.jupiter.api.Test;

import java.time.YearMonth;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ConcernEvidenceRouterTest {

    @Test
    void parsesDirectionAndCounterpartyForSummaryFlow() {
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("direction", "转出");
        filters.put("counterparty", "王五");
        EvidenceRef evidence = new EvidenceRef(EvidenceType.SUMMARY_FLOW, "查看支出对手方",
                filters, Collections.emptyList(), "张三", "categorySummary");

        ConcernEvidenceRouter.Route route = ConcernEvidenceRouter.parse(evidence, null);

        assertEquals(EvidenceType.SUMMARY_FLOW, route.type);
        assertEquals("张三", route.person);
        assertEquals("转出", route.direction);
        assertEquals("王五", route.counterparty);
        assertNull(route.startMonth);
        assertNull(route.endMonth);
    }

    @Test
    void parsesBurstWindowIntoYearMonthRange() {
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("burstPeriod", "命中");
        filters.put("burstStart", "2024-01-01");
        filters.put("burstEnd", "2024-03-15");
        EvidenceRef evidence = new EvidenceRef(EvidenceType.SUMMARY_FLOW, "查看爆发期流水",
                filters, Collections.emptyList(), "张三", "burstPeriods");

        ConcernEvidenceRouter.Route route = ConcernEvidenceRouter.parse(evidence, null);

        assertEquals(YearMonth.of(2024, 1), route.startMonth);
        assertEquals(YearMonth.of(2024, 3), route.endMonth);
    }

    @Test
    void parsesCoverageStartYearAndFallsBackToPendingPerson() {
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("coverageStartYear", 2020);
        EvidenceRef evidence = new EvidenceRef(EvidenceType.INCOME_GAP, "查看年度缺口构成",
                filters, Collections.emptyList(), null, "incomeGap");

        ConcernEvidenceRouter.Route route = ConcernEvidenceRouter.parse(evidence, "李四");

        assertEquals(Integer.valueOf(2020), route.year);
        assertEquals("李四", route.person);
    }
}
