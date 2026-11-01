package com.bankflow.ui.theme;

import javax.swing.border.LineBorder;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Area;
import java.awt.geom.RoundRectangle2D;
import java.io.Serializable;

/**
 * 圆角细线边框（配合不透明圆角卡片使用，仅描边、不裁剪内容）
 */
public class RoundedLineBorder extends LineBorder implements Serializable {

    private final int radius;

    public RoundedLineBorder(Color color, int radius) {
        super(color, 1, true);
        this.radius = radius;
    }

    @Override
    public Insets getBorderInsets(Component c, Insets insets) {
        insets.set(1, 1, 1, 1);
        return insets;
    }

    @Override
    public void paintBorder(Component c, Graphics g, int x, int y, int width, int height) {
        if (this.thickness > 0 && (g instanceof Graphics2D)) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            // 组件背景是方形填充，圆角外侧会露出四个直角（白/灰方块压在弧线外）。
            // 先按组件背后真正可见的背景色，把圆角外的区域填掉，再描边。
            if (c.isOpaque()) {
                Color outside = effectiveBackground(c);
                if (outside != null) {
                    Shape rounded = new RoundRectangle2D.Float(x, y, width - thickness, height - thickness,
                            radius * 2.0f, radius * 2.0f);
                    Area corners = new Area(new Rectangle(x, y, width, height));
                    corners.subtract(new Area(rounded));
                    g2.setColor(outside);
                    g2.fill(corners);
                }
            }

            g2.setColor(this.lineColor);
            int off = thickness - 1;
            g2.drawRoundRect(x, y, width - thickness, height - thickness,
                    radius * 2 - off, radius * 2 - off);
            g2.dispose();
        }
    }

    /** 组件背后真正可见的背景色：跳过透明容器，取最近的 opaque 祖先 */
    private static Color effectiveBackground(Component c) {
        for (Component p = c.getParent(); p != null; p = p.getParent()) {
            if (p.isOpaque()) return p.getBackground();
        }
        return null;
    }
}
