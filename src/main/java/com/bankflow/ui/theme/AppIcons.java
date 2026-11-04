package com.bankflow.ui.theme;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Stroke;

import javax.swing.Icon;

/**
 * 统一的线性图标集合。所有图标 16px × 16px、1.5px 描边、圆角线帽 / 圆角连接，
 * 风格与 Ant Design / Lucide 线性图标对齐。
 *
 * 用法：AppIcons.overview() / AppIcons.flow() / AppIcons.profile() / AppIcons.relation()
 * 如果需要按状态着色（选中 / 悬停 / 默认），图标实现了 {@link TintableIcon} 接口，
 * 调用方传入颜色即可。
 */
public final class AppIcons {

    public static final int SIZE = 16;
    public static final float STROKE = 1.5f;

    private AppIcons() {}

    /** 概览 —— 2×2 宫格 */
    public static TintableIcon overview() {
        return new BaseIcon() {
            @Override public void draw(Graphics2D g2) {
                int r = 2;
                g2.drawRoundRect(1, 1, 6, 6, r, r);
                g2.drawRoundRect(9, 1, 6, 6, r, r);
                g2.drawRoundRect(1, 9, 6, 6, r, r);
                g2.drawRoundRect(9, 9, 6, 6, r, r);
            }
        };
    }

    /** 流水 —— 漏斗，表达筛选/梳理/分析流水的动作感 */
    public static TintableIcon flow() {
        return new BaseIcon() {
            @Override public void draw(Graphics2D g2) {
                // 漏斗外轮廓：左上→左下→右下→右上
                g2.drawLine(1, 3, 6, 13);
                g2.drawLine(6, 13, 10, 13);
                g2.drawLine(10, 13, 15, 3);
                g2.drawLine(1, 3, 15, 3);
                // 中间分隔线（上宽下窄，强化分层筛选感）
                g2.drawLine(4, 8, 12, 8);
            }
        };
    }

    /** 画像 —— 头部圆 + 肩部弧 */
    public static TintableIcon profile() {
        return new BaseIcon() {
            @Override public void draw(Graphics2D g2) {
                g2.drawOval(5, 2, 7, 7);
                g2.drawArc(2, 8, 12, 8, 0, 180);
            }
        };
    }

    /** 关联 —— 三节点 + 三条连接 */
    public static TintableIcon relation() {
        return new BaseIcon() {
            @Override public void draw(Graphics2D g2) {
                g2.drawOval(6, 1, 4, 4);
                g2.drawOval(1, 10, 4, 4);
                g2.drawOval(11, 10, 4, 4);
                g2.drawLine(8, 5, 3, 10);
                g2.drawLine(8, 5, 13, 10);
                g2.drawLine(5, 12, 11, 12);
            }
        };
    }

    /** 机构版画像 —— 方角楼体 + 窗 + 门，用于企业画像页签 */
    public static TintableIcon company() {
        return new BaseIcon() {
            @Override public void draw(Graphics2D g2) {
                g2.drawRoundRect(3, 2, 10, 13, 1, 1);
                g2.drawLine(3, 7, 13, 7);
                g2.drawLine(3, 10, 13, 10);
                g2.drawLine(7, 15, 7, 12);
                g2.drawLine(9, 15, 9, 12);
                g2.drawLine(7, 12, 9, 12);
            }
        };
    }

    // ==================== 接口与基类 ====================

    /** 可按状态着色的线性图标，供 UnderlineTabbedPaneUI 根据选中/悬停态切换颜色 */
    public interface TintableIcon extends Icon {
        /** 用指定颜色绘制（含抗锯齿、圆角描边） */
        void paint(Graphics g, int x, int y, Color color);
    }

    /**
     * 统一基类：16px × 16px、1.5px 圆角描边、抗锯齿。
     * 子类只负责在 [0..16] 坐标系内调用 Graphics2D.drawXxx。
     */
    public static abstract class BaseIcon implements TintableIcon {
        private static final Stroke STROKE_INSTANCE =
                new BasicStroke(STROKE, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);

        @Override public int getIconWidth()  { return SIZE; }
        @Override public int getIconHeight() { return SIZE; }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Color fg = c != null && c.getForeground() != null ? c.getForeground() : Color.BLACK;
            paint(g, x, y, fg);
        }

        @Override
        public void paint(Graphics g, int x, int y, Color color) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g2.setStroke(STROKE_INSTANCE);
            g2.setColor(color);
            g2.translate(x, y);
            draw(g2);
            g2.dispose();
        }

        /** 子类实现：在 translate 后的坐标系内绘制线条/形状 */
        protected abstract void draw(Graphics2D g2);
    }
}
