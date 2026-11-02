package com.bankflow.ui.theme;

import com.bankflow.ui.UIConstants;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.Serializable;

import javax.swing.border.Border;

/**
 * 柔和投影边框（模拟 CSS box-shadow: 0 2px 8px rgba(0,0,0,0.06)）
 * 组件自身需为白底不透明、paint 时由 Swing 先绘制本 border 的外侧阴影
 */
public class ShadowBorder implements Border, Serializable {

    private final int radius;
    private final int shadowSize;
    private final Color shadowColor;

    // 阴影图像缓存：尺寸不变时复用，避免每帧重绘 6 层半透明圆角矩形
    private transient BufferedImage cache;
    private transient int cacheWidth = -1;
    private transient int cacheHeight = -1;

    public ShadowBorder(int radius, int shadowSize, Color shadowColor) {
        this.radius = radius;
        this.shadowSize = shadowSize;
        this.shadowColor = shadowColor;
    }

    public static ShadowBorder card() {
        return new ShadowBorder(UIConstants.RADIUS_LG, 6, UIConstants.SHADOW_COLOR);
    }

    @Override
    public Insets getBorderInsets(Component c) {
        return new Insets(shadowSize + 1, shadowSize + 1, shadowSize + 2, shadowSize + 1);
    }

    @Override
    public boolean isBorderOpaque() {
        return false;
    }

    @Override
    public void paintBorder(Component c, Graphics g, int x, int y, int width, int height) {
        if (width <= 0 || height <= 0) return;
        g.drawImage(getCachedImage(width, height), x, y, null);
    }

    /** 只有尺寸变化时才重新渲染阴影，尺寸不变直接复用缓存图像 */
    private BufferedImage getCachedImage(int width, int height) {
        if (cache == null || cacheWidth != width || cacheHeight != height) {
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2 = image.createGraphics();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            // 多层半透明圆角矩形叠加，模拟柔和扩散阴影
            for (int i = shadowSize; i >= 1; i--) {
                float alpha = 0.03f + (shadowSize - i) * 0.025f;
                g2.setColor(new Color(shadowColor.getRed(), shadowColor.getGreen(), shadowColor.getBlue(),
                        Math.min(50, (int) (alpha * 255))));
                int arc = radius + i;
                g2.fillRoundRect(i, i + 1, width - i * 2, height - i * 2, arc, arc);
            }

            // 卡片本体：白底 + 1px 浅描边圆角
            int ix = shadowSize;
            int iy = shadowSize;
            int iw = width - shadowSize * 2;
            int ih = height - shadowSize * 2 - 1;
            g2.setColor(UIConstants.CARD_BG);
            g2.fillRoundRect(ix, iy, iw, ih, radius * 2, radius * 2);
            g2.setColor(UIConstants.BORDER_LIGHT);
            g2.drawRoundRect(ix, iy, iw, ih, radius * 2, radius * 2);

            g2.dispose();
            cache = image;
            cacheWidth = width;
            cacheHeight = height;
        }
        return cache;
    }
}
