package com.bankflow.util;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 车牌号归一化工具。
 * 车辆登记、同车违章、机动车违章三个数据源的号牌写法不一致（如「京A·8K2M6」「京A-8K2M6」「京a 8k2m6」），
 * 车牌碰撞必须先把它们收敛到同一个 key。
 */
public final class PlateNormalizer {

    private PlateNormalizer() {}

    /** 分隔符：空白、全角空格、NBSP、零宽字符、间隔号、点、逗号、顿号、短横线、下划线、斜杠、反斜杠 */
    private static final Pattern SEPARATOR_PATTERN = Pattern.compile(
            "[\\s\\u3000\\u00A0\\u200B\\u200C\\u200D\\uFEFF·•.．,，、\\-－—_/\\\\]");

    /** 明确表示"没有车牌"的占位值，归一化后为空串 */
    private static final Set<String> INVALID_VALUES = new HashSet<>(Arrays.asList(
            "", "无", "无牌", "无号牌", "未知", "不详", "未登记", "空", "NULL", "NONE", "N/A", "-"
    ));

    /**
     * 归一化车牌：全角转半角、去分隔符、转大写，过滤「无/未知/空」等占位值。
     * 新能源牌（如 京AD12345）与港澳牌（如 粤Z1234港）只做大小写与分隔符处理，保留原字符。
     *
     * @param plate 原始号牌
     * @return 归一化后的车牌 key；无效车牌返回空串
     */
    public static String normalize(String plate) {
        if (plate == null) return "";
        String s = toHalfWidth(plate);
        s = SEPARATOR_PATTERN.matcher(s).replaceAll("");
        s = s.toUpperCase(Locale.ROOT);
        if (INVALID_VALUES.contains(s)) return "";
        // 合法车牌至少 5 位（含一个汉字或字母），过短的碎片不当车牌
        if (s.length() < 5) return "";
        if (!s.matches(".*[\\u4e00-\\u9fa5A-Z].*")) return "";
        return s;
    }

    /** 是否为有效车牌 */
    public static boolean isValid(String plate) {
        return !normalize(plate).isEmpty();
    }

    /** 全角字母/数字/符号转半角（中文汉字保持不变） */
    private static String toHalfWidth(String value) {
        char[] chars = value.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            char c = chars[i];
            if (c == '\u3000') {
                chars[i] = ' ';
            } else if (c >= '\uFF01' && c <= '\uFF5E') {
                chars[i] = (char) (c - 0xFEE0);
            }
        }
        return new String(chars);
    }
}
