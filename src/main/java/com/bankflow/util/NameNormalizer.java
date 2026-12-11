package com.bankflow.util;

/**
 * 名称归一化：左侧目标人员名单与关联人 Map 的 key 必须使用同一套空格规则，
 * 否则同一主体在两侧会因空格/NBSP/全角空格差异而匹配不上。
 */
public final class NameNormalizer {

    private NameNormalizer() {}

    /**
     * 去除首尾空白，并把 NBSP、全角空格和连续空白折叠为单个半角空格。
     * 保留名称内部的单个空格，避免破坏外文名。
     */
    public static String normalize(String name) {
        if (name == null) {
            return "";
        }
        String s = name.replace('\u00a0', ' ')
                .replace('\u3000', ' ')
                .replace("\u200b", "")
                .replace("\u200c", "")
                .replace("\u200d", "")
                .replace("\ufeff", "")
                .trim();
        return s.replaceAll("\\s+", " ");
    }
}
