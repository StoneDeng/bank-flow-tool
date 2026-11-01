package com.bankflow.util;

import com.bankflow.config.ConfigUtils;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ConfigUtils 单元测试
 */
class ConfigUtilsTest {

    @Test
    void testGetProperty() {
        // 测试获取存在的配置
        String value = ConfigUtils.getProperty("cash.keyword.match.mode");
        assertNotNull(value);
        
        // 测试获取不存在的配置
        String notExist = ConfigUtils.getProperty("not.exist.key");
        assertNull(notExist);
    }

    @Test
    void testGetPropertyWithDefault() {
        // 测试存在的配置使用配置值（不验证具体值，因为配置文件可能已存在）
        String mode = ConfigUtils.getProperty("cash.keyword.match.mode", "DEFAULT");
        assertNotNull(mode);
        
        // 测试不存在的配置使用默认值
        String defaultValue = ConfigUtils.getProperty("not.exist.key", "defaultValue");
        assertEquals("defaultValue", defaultValue);
    }

    @Test
    void testGetDepositCashKeywords() {
        Set<String> keywords = ConfigUtils.getDepositCashKeywords();
        assertNotNull(keywords);
        assertFalse(keywords.isEmpty());
        // 验证关键字已转小写
        for (String keyword : keywords) {
            assertEquals(keyword, keyword.toLowerCase());
        }
    }

    @Test
    void testGetWithdrawCashKeywords() {
        Set<String> keywords = ConfigUtils.getWithdrawCashKeywords();
        assertNotNull(keywords);
        assertFalse(keywords.isEmpty());
        // 验证关键字已转小写
        for (String keyword : keywords) {
            assertEquals(keyword, keyword.toLowerCase());
        }
    }

    @Test
    void testGetKeywordMatchMode() {
        String mode = ConfigUtils.getKeywordMatchMode();
        assertTrue(List.of("CONTAINS", "EQUALS").contains(mode));
    }

    @Test
    void testGetLargeAmountThreshold() {
        // getLargeAmountThreshold 已废弃（业务代码全用 getAnomalyLargeAmountThreshold），
        // 此处改为测后者确保同样是正数阈值
        double threshold = ConfigUtils.getAnomalyLargeAmountThreshold();
        assertTrue(threshold > 0);
    }

    @Test
    void testGetDeduplicationFields() {
        List<String> fields = ConfigUtils.getDeduplicationFields();
        assertNotNull(fields);
        assertFalse(fields.isEmpty());
    }

    @Test
    void testSetProperty() throws IOException {
        String testKey = "test.property";
        String testValue = "testValue";
        
        // 设置配置
        ConfigUtils.setProperty(testKey, testValue);
        
        // 验证设置成功
        String retrieved = ConfigUtils.getProperty(testKey);
        assertEquals(testValue, retrieved);
    }

    @Test
    void testConfigChangeListener() throws IOException {
        String testKey = "listener.test.key";
        final String[] capturedOldValue = new String[1];
        final String[] capturedNewValue = new String[1];
        
        // 注册监听器
        ConfigUtils.ConfigChangeListener listener = (key, oldValue, newValue) -> {
            capturedOldValue[0] = oldValue;
            capturedNewValue[0] = newValue;
        };
        ConfigUtils.addChangeListener(listener);
        
        try {
            // 设置配置触发监听器
            ConfigUtils.setProperty(testKey, "newValue");
            
            // 验证监听器被调用
            assertEquals("newValue", capturedNewValue[0]);
        } finally {
            // 清理
            ConfigUtils.removeChangeListener(listener);
        }
    }

    @Test
    void testIsConfigFileExists() {
        assertTrue(ConfigUtils.isConfigFileExists());
    }

    @Test
    void testGetAllProperties() {
        java.util.Properties props = ConfigUtils.getAllProperties();
        assertNotNull(props);
        // 配置文件可能为空，所以不强制要求大小大于0
    }
}
