package com.bankflow.util;

import java.util.List;

/**
 * 列索引查找工具类
 * 统一处理表头列索引的查找逻辑
 */
public final class ColumnIndexFinder {
    
    private ColumnIndexFinder() {
        // 私有构造函数，防止实例化
    }
    
    /**
     * 在表头中查找指定列名的索引
     * @param headers 表头列表
     * @param expectedName 期望的列名（匹配逻辑统一委托给 HeaderMatcher）
     * @return 列索引，未找到返回 -1
     */
    public static int findColumnIndex(List<String> headers, String expectedName) {
        if (headers == null || headers.isEmpty()) {
            return -1;
        }
        
        for (int i = 0; i < headers.size(); i++) {
            String header = headers.get(i).trim();
            if (HeaderMatcher.isMatch(header, expectedName)) {
                return i;
            }
        }
        return -1;
    }
    
    /**
     * 在表头中查找多个可能的列名（按优先级）
     * @param headers 表头列表
     * @param possibleNames 可能的列名列表（按优先级排序）
     * @return 第一个匹配的列索引，未找到返回 -1
     */
    public static int findColumnIndex(List<String> headers, String... possibleNames) {
        if (headers == null || headers.isEmpty() || possibleNames == null) {
            return -1;
        }
        
        for (String name : possibleNames) {
            int index = findColumnIndex(headers, name);
            if (index >= 0) {
                return index;
            }
        }
        return -1;
    }
}