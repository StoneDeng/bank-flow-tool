package com.bankflow.util;

import com.bankflow.config.ColumnNameConfig;

import java.util.List;

/**
 * 列名匹配核心工具类（唯一入口）
 * 
 * 所有列名匹配逻辑统一收敛到此，避免多处复制导致规则不一致。
 * 匹配策略（三层递进）：
 *   1. 精确匹配（equals）
 *   2. 包含匹配（要求匹配长度占源列名或目标表头的70%以上，避免短词误匹配）
 *   3. ColumnNameConfig变体模糊匹配（同样要求70%长度比例）
 */
public final class HeaderMatcher {

    /** 包含匹配的最小长度比例阈值 */
    private static final double DEFAULT_MIN_RATIO = 0.7;

    private HeaderMatcher() {
        // 私有构造函数，防止实例化
    }

    /**
     * 将源列名匹配到目标表头（唯一入口）
     * @param sourceHeader 源Excel列名
     * @param targetHeaders 目标表头列表
     * @return 匹配到的目标表头名，未匹配返回null
     */
    public static String matchTarget(String sourceHeader, List<String> targetHeaders) {
        if (sourceHeader == null || sourceHeader.isEmpty() || targetHeaders == null) return null;

        // 1. 精确匹配
        for (String target : targetHeaders) {
            if (sourceHeader.equals(target)) return target;
        }

        // 2. 包含匹配（要求匹配长度占源列名或目标表头的70%以上，避免短词误匹配）
        //    例如：避免"证件类型"被"类型"匹配到（"类型"2字/"证件类型"4字=50% < 70%）
        for (String target : targetHeaders) {
            if (sourceHeader.contains(target)) {
                if ((double) target.length() / sourceHeader.length() >= DEFAULT_MIN_RATIO) return target;
            }
            if (target.contains(sourceHeader)) {
                if ((double) sourceHeader.length() / target.length() >= DEFAULT_MIN_RATIO) return target;
            }
        }

        // 3. ColumnNameConfig变体模糊匹配（同样要求长度比例，避免短词误匹配）
        for (String target : targetHeaders) {
            List<String> variants = ColumnNameConfig.getVariantsForColumn(target);
            if (variants != null) {
                for (String variant : variants) {
                    if (sourceHeader.equals(variant)) {
                        return target;
                    }
                    if (sourceHeader.contains(variant)) {
                        if ((double) variant.length() / sourceHeader.length() >= DEFAULT_MIN_RATIO) {
                            return target;
                        }
                    }
                }
            }
        }

        return null;
    }

    /**
     * 判断单个源列名与单个期望列名是否匹配
     * 用于 ColumnIndexFinder 等场景
     * @param sourceHeader 源列名（已trim）
     * @param expectedName 期望列名
     * @return true-匹配，false-不匹配
     */
    public static boolean isMatch(String sourceHeader, String expectedName) {
        if (sourceHeader == null || expectedName == null) return false;
        // 精确匹配
        if (sourceHeader.equals(expectedName)) return true;
        // 包含匹配（要求匹配长度占源列名70%以上）
        if (sourceHeader.contains(expectedName)) {
            if ((double) expectedName.length() / sourceHeader.length() >= DEFAULT_MIN_RATIO) {
                return true;
            }
        }
        return false;
    }
}
