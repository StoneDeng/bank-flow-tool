package com.bankflow.ui.theme;

import com.bankflow.ui.UIConstants;

import java.awt.Color;

/**
 * 颜色辅助：把 {@link UIConstants} 里的颜色令牌转成 HTML/CSS 可用的十六进制串。
 * 所有内联 HTML 颜色一律通过本类生成，禁止在字符串里写死 #RRGGBB。
 */
public final class Colors {

    private Colors() {}

    /** 颜色令牌 → #RRGGBB（大写，供 HTML/CSS 内联样式使用） */
    public static String toHex(Color color) {
        if (color == null) return "#000000";
        return String.format("#%02X%02X%02X", color.getRed(), color.getGreen(), color.getBlue());
    }
}
