package com.bankflow.model;

import com.bankflow.io.multisource.CaseScanner;
import com.bankflow.io.multisource.DataSourceParser;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 数据源 key 收敛：source_type 字符串与展示名只保留枚举一处定义，
 * 解析器必须显式声明自己的 key，且不允许重复。
 */
class DataSourceKeyTest {

    @Test
    void codesAndLabelsAreUniqueAndStable() {
        Set<String> codes = new HashSet<>();
        Set<String> labels = new HashSet<>();
        for (DataSourceKey key : DataSourceKey.values()) {
            assertNotNull(key.getCode());
            assertNotNull(key.getLabel());
            assertTrue(codes.add(key.getCode()), "source_type 重复: " + key.getCode());
            assertTrue(labels.add(key.getLabel()), "展示名重复: " + key.getLabel());
        }
        // 改造前 CaseScanner 反推映射里的值必须逐一保留，日志与状态口径不能漂移
        assertEquals("same_car", DataSourceKey.SAME_CAR.getCode());
        assertEquals("traffic_violation", DataSourceKey.TRAFFIC_VIOLATION.getCode());
        assertEquals("railway", DataSourceKey.RAILWAY.getCode());
        assertEquals("flight", DataSourceKey.FLIGHT.getCode());
        assertEquals("tax", DataSourceKey.TAX.getCode());
        assertEquals("property", DataSourceKey.PROPERTY.getCode());
        assertEquals("vehicle", DataSourceKey.VEHICLE.getCode());
        assertEquals("credit", DataSourceKey.CREDIT.getCode());
        assertEquals("entry_exit", DataSourceKey.ENTRY_EXIT.getCode());
        assertEquals("business", DataSourceKey.BUSINESS.getCode());
        assertEquals("express", DataSourceKey.EXPRESS.getCode());
        assertEquals("household", DataSourceKey.HOUSEHOLD.getCode());
        assertEquals("bank_account", DataSourceKey.BANK_ACCOUNT.getCode());
        assertEquals("bank_flow", DataSourceKey.BANK_FLOW.getCode());

        assertEquals("车辆登记", DataSourceKey.VEHICLE.getLabel());
        assertEquals("机动车违章信息", DataSourceKey.TRAFFIC_VIOLATION.getLabel());
    }

    @Test
    void fromCodeRoundTrips() {
        for (DataSourceKey key : DataSourceKey.values()) {
            assertEquals(key, DataSourceKey.fromCode(key.getCode()));
        }
        assertNull(DataSourceKey.fromCode("not_exists"));
        assertNull(DataSourceKey.fromCode(null));
    }

    @Test
    void everyRegisteredParserDeclaresDistinctKey() {
        CaseScanner scanner = new CaseScanner();
        List<DataSourceParser> parsers = scanner.getParsers();
        assertTrue(parsers.size() >= 13, "ServiceLoader 应加载全部解析器");

        Set<DataSourceKey> keys = new HashSet<>();
        for (DataSourceParser parser : parsers) {
            DataSourceKey key = parser.getKey();
            assertNotNull(key, "解析器未声明 key: " + parser.getClass().getName());
            assertTrue(keys.add(key), "多个解析器声明了同一个 key: " + key);
            // 解析器自报的展示名只用于日志，不得反向决定状态 key
            assertNotNull(parser.getDataSourceName());
        }
    }
}
