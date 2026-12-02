package com.bankflow.util;

import java.util.regex.Pattern;

/**
 * 分类文本归一：所有关键词匹配前统一走这里，避免尾随空格、全角空格、制表符、
 * 换行和零宽字符导致 contains 失配。
 */
public final class TextNormalizer {

    /** 逐笔分类热路径：Pattern 只编译一次，避免每次 normalize 重新编译 */
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private TextNormalizer() {
    }

    /** 去零宽字符，全角/不间断空格转半角，连续空白压成一个空格，再 trim */
    public static String normalize(String text) {
        if (text == null) return "";
        String value = text.replace('\u3000', ' ')
                .replace('\u00A0', ' ')
                .replace("\u200B", "")
                .replace("\uFEFF", "")
                .replace("\u200C", "")
                .replace("\u200D", "");
        return WHITESPACE.matcher(value).replaceAll(" ").trim();
    }

    /** 在归一基础上再去掉全部空格，兼容「年　终　奖」这类字符间空白 */
    public static String compact(String text) {
        return normalize(text).replace(" ", "");
    }
}
