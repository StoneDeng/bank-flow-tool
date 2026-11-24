package com.bankflow.ui.theme;

import com.bankflow.ui.UIConstants;
import com.formdev.flatlaf.ui.FlatTabbedPaneUI;

import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JTabbedPane;

/**
 * 下划线风格 TabbedPaneUI（飞书 / Ant Design 风格）
 * - 无卡片边框，选中项文字为品牌蓝、底部蓝色指示线
 * - 未选中项灰色文字，hover 变深
 * - 内容区仅保留顶部 1px 浅分割线
 */
public class UnderlineTabbedPaneUI extends FlatTabbedPaneUI {

    /** 子层页签：整体缩小一号、左侧缩进，形成与顶层页签的层级差 */
    private final boolean compact;

    private UnderlineTabbedPaneUI(boolean compact) {
        this.compact = compact;
    }

    private int hoverIndex = -1;
    private final MouseAdapter hoverHandler = new MouseAdapter() {
        @Override
        public void mouseMoved(MouseEvent e) {
            int idx = tabForCoordinate(tabPane, e.getX(), e.getY());
            if (idx != hoverIndex) {
                hoverIndex = idx;
                tabPane.repaint();
            }
        }

        @Override
        public void mouseExited(MouseEvent e) {
            if (hoverIndex != -1) {
                hoverIndex = -1;
                tabPane.repaint();
            }
        }
    };

    public static void apply(JTabbedPane pane) {
        pane.setUI(new UnderlineTabbedPaneUI(false));
        pane.setOpaque(false);
    }

    /** 子层页签：小一号字体 + 更矮的 tab + 左侧缩进，保持下划线形态 */
    public static void applySub(JTabbedPane pane) {
        pane.setUI(new UnderlineTabbedPaneUI(true));
        pane.setOpaque(false);
        pane.setFont(UIConstants.SMALL_FONT);
        pane.putClientProperty("JTabbedPane.tabHeight", 30);
        pane.putClientProperty("JTabbedPane.tabInsets", new Insets(3, 9, 3, 9));
        pane.putClientProperty("JTabbedPane.tabAreaInsets", new Insets(2, 8, 0, 0));
    }

    @Override
    protected Insets getTabInsets(int tabPlacement, int tabIndex) {
        if (compact) return new Insets(4, 10, 4, 10);
        return super.getTabInsets(tabPlacement, tabIndex);
    }

    @Override
    protected Insets getTabAreaInsets(int tabPlacement) {
        Insets base = super.getTabAreaInsets(tabPlacement);
        if (compact) return new Insets(base.top, 8, base.bottom, base.right);
        return base;
    }

    @Override
    protected void installListeners() {
        super.installListeners();
        tabPane.addMouseMotionListener(hoverHandler);
        tabPane.addMouseListener(hoverHandler);
    }

    @Override
    protected void uninstallListeners() {
        super.uninstallListeners();
        tabPane.removeMouseMotionListener(hoverHandler);
        tabPane.removeMouseListener(hoverHandler);
    }

    @Override
    protected void paintTabBorder(Graphics g, int tabPlacement, int tabIndex,
                                  int x, int y, int w, int h, boolean isSelected) {
        // 下划线风格：不绘制 tab 自身边框
    }

    @Override
    protected void paintTabBackground(Graphics g, int tabPlacement, int tabIndex,
                                      int x, int y, int w, int h, boolean isSelected) {
        // tab 背景透明
    }

    @Override
    protected void paintText(Graphics g, int tabPlacement, java.awt.Font font,
                             java.awt.FontMetrics metrics, int tabIndex, String title,
                             java.awt.Rectangle textRect, boolean isSelected) {
        g.setFont(font.deriveFont(isSelected ? java.awt.Font.BOLD : java.awt.Font.PLAIN));
        g.setColor(isSelected
                ? UIConstants.PRIMARY_COLOR
                : (tabIndex == hoverIndex ? UIConstants.TEXT_PRIMARY : UIConstants.TEXT_SECONDARY));
        g.drawString(title, textRect.x, textRect.y + metrics.getAscent());
    }

    /** 图标着色随文字状态同步：选中主蓝 / 悬停深灰 / 默认次灰 */
    @Override
    protected void paintIcon(Graphics g, int tabPlacement, int tabIndex, Icon icon,
                             Rectangle iconRect, boolean isSelected) {
        if (icon instanceof AppIcons.TintableIcon) {
            Color color = isSelected
                    ? UIConstants.PRIMARY_COLOR
                    : (tabIndex == hoverIndex ? UIConstants.TEXT_PRIMARY : UIConstants.TEXT_SECONDARY);
            ((AppIcons.TintableIcon) icon).paint(g, iconRect.x, iconRect.y, color);
        } else {
            super.paintIcon(g, tabPlacement, tabIndex, icon, iconRect, isSelected);
        }
    }

    @Override
    protected void paintFocusIndicator(Graphics g, int tabPlacement, java.awt.Rectangle[] rects,
                                       int tabIndex, java.awt.Rectangle iconRect,
                                       java.awt.Rectangle textRect, boolean isSelected) {
        // 不画焦点虚线框
    }

    @Override
    protected void paintContentBorder(Graphics g, int tabPlacement, int selectedIndex) {
        int width = tabPane.getWidth();
        Insets insets = tabPane.getInsets();
        int tabAreaHeight = calculateTabAreaHeight(tabPlacement, runCount, maxTabHeight);
        int lineY = insets.top + tabAreaHeight - 1;

        g.setColor(UIConstants.BORDER_LIGHT);
        g.drawLine(0, lineY, width, lineY);

        // 选中 tab 底部蓝色指示线
        if (selectedIndex >= 0) {
            java.awt.Rectangle r = getTabBounds(selectedIndex, calcRect);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(UIConstants.PRIMARY_COLOR);
            int underlineW = Math.min(compact ? 20 : 28, r.width - 16);
            int underlineX = r.x + (r.width - underlineW) / 2;
            g2.fillRoundRect(underlineX, lineY - 1, underlineW, compact ? 2 : 3, 2, 2);
            g2.dispose();
        }
    }
}
