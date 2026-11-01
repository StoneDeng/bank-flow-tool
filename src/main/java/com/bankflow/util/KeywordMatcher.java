package com.bankflow.util;

import java.util.Set;

/**
 * 关键字匹配工具类
 * 统一处理关键字匹配逻辑，支持 CONTAINS/EQUALS 两种匹配模式
 */
public final class KeywordMatcher {
    
    private KeywordMatcher() {
        // 私有构造函数，防止实例化
    }
    
    /**
     * 匹配关键字
     * @param text 待匹配文本
     * @param keywords 关键字集合
     * @param matchMode 匹配模式（CONTAINS/EQUALS）
     * @return 是否匹配
     */
    public static boolean matches(String text, Set<String> keywords, String matchMode) {
        if (text == null || text.isEmpty() || keywords == null || keywords.isEmpty()) {
            return false;
        }
        
        String lowerText = text.toLowerCase();
        
        for (String keyword : keywords) {
            if (keyword == null) continue;
            String lowerKeyword = keyword.toLowerCase();
            
            if ("contains".equalsIgnoreCase(matchMode)) {
                if (lowerText.contains(lowerKeyword)) {
                    return true;
                }
            } else {
                if (lowerText.equals(lowerKeyword)) {
                    return true;
                }
            }
        }
        return false;
    }
    
    /**
     * 使用默认匹配模式（CONTAINS）
     */
    public static boolean matches(String text, Set<String> keywords) {
        return matches(text, keywords, "CONTAINS");
    }
}