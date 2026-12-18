package com.bankflow.ui.theme;

import com.bankflow.ui.UIConstants;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.JTableHeader;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * 现代化组件工厂（Ant Design / 飞书风格）
 * 所有新页面统一从这里取按钮、卡片、表格样式，禁止各自手调背景/边框
 */
public final class UIComponents {

    private UIComponents() {}

    // ==================== 按钮 ====================

    /** 主按钮：实心品牌蓝 */
    public static JButton primaryButton(String text) {
        return new FlatButton(text, FlatButton.Style.PRIMARY);
    }

    /** 次按钮：白底灰描边 */
    public static JButton secondaryButton(String text) {
        return new FlatButton(text, FlatButton.Style.SECONDARY);
    }

    /** 危险按钮：实心红 */
    public static JButton dangerButton(String text) {
        return new FlatButton(text, FlatButton.Style.DANGER);
    }

    /** 文字按钮：无底无边，hover 浅灰 */
    public static JButton textButton(String text) {
        return new FlatButton(text, FlatButton.Style.TEXT);
    }

    /**
     * 自绘扁平按钮，四态：normal / hover / pressed / disabled
     */
    public static class FlatButton extends JButton {

        public enum Style { PRIMARY, SECONDARY, DANGER, TEXT }

        private final Style style;
        private boolean hover = false;

        public FlatButton(String text, Style style) {
            super(text);
            this.style = style;
            setFont(UIConstants.CHINESE_FONT.deriveFont(Font.PLAIN, 13f));
            // 保留键盘焦点能力（Tab 可达），焦点环由 paintComponent 自绘，故关闭默认焦点框
            setFocusPainted(false);
            setBorderPainted(false);
            setContentAreaFilled(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setBorder(new EmptyBorder(6, 16, 6, 16));

            addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { hover = true; repaint(); }
                @Override public void mouseExited(MouseEvent e) { hover = false; repaint(); }
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int arc = UIConstants.RADIUS_SM + 2;

            Color bg = null;
            Color fg;

            if (!isEnabled()) {
                if (style == Style.PRIMARY || style == Style.DANGER) {
                    bg = new Color(0, 0, 0, 12);
                }
                fg = UIConstants.TEXT_DISABLED;
            } else {
                boolean pressed = getModel().isPressed();
                if (style == Style.PRIMARY) {
                    bg = pressed ? UIConstants.PRIMARY_ACTIVE
                            : hover ? UIConstants.PRIMARY_HOVER : UIConstants.PRIMARY_COLOR;
                    fg = Color.WHITE;
                } else if (style == Style.DANGER) {
                    bg = pressed ? new Color(207, 50, 52)
                            : hover ? UIConstants.DANGER_HOVER : UIConstants.DANGER_COLOR;
                    fg = Color.WHITE;
                } else if (style == Style.SECONDARY) {
                    bg = pressed ? new Color(240, 240, 240)
                            : hover ? new Color(245, 250, 255) : Color.WHITE;
                    fg = pressed ? UIConstants.PRIMARY_ACTIVE
                            : hover ? UIConstants.PRIMARY_COLOR : UIConstants.TEXT_PRIMARY;
                } else if (style == Style.TEXT) {
                    bg = hover ? UIConstants.HOVER_BG : null;
                    fg = hover ? UIConstants.PRIMARY_COLOR : UIConstants.TEXT_SECONDARY;
                } else {
                    fg = UIConstants.TEXT_PRIMARY;
                }
            }

            if (bg != null) {
                g2.setColor(bg);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), arc, arc);
            }
            if (style == Style.SECONDARY && isEnabled()) {
                g2.setColor(hover ? UIConstants.PRIMARY_BORDER : UIConstants.BORDER_COLOR);
                g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, arc, arc);
            }
            // 键盘焦点环：蓝色 1px 内描边，与鼠标悬停态区分，保证 Tab 导航可见
            if (isFocusOwner() && isEnabled()) {
                g2.setColor(UIConstants.PRIMARY_COLOR);
                g2.drawRoundRect(2, 2, getWidth() - 5, getHeight() - 5, arc, arc);
            }

            g2.setColor(fg);
            g2.setFont(getFont());
            java.awt.FontMetrics fm = g2.getFontMetrics();
            String t = getText();
            int tx = (getWidth() - fm.stringWidth(t)) / 2;
            int ty = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
            g2.drawString(t, tx, ty);
            g2.dispose();
        }
    }

    // ==================== 弹窗 ====================

    /**
     * 带蓝色主按钮的确认弹窗（确定=primaryButton，取消=secondaryButton）
     * @return JOptionPane.OK_OPTION 或 JOptionPane.CANCEL_OPTION
     */
    public static int showConfirm(java.awt.Component parent, String message, String title) {
        JOptionPane pane = new JOptionPane(message, JOptionPane.QUESTION_MESSAGE,
                JOptionPane.OK_CANCEL_OPTION, null, null);
        pane.setMessageType(JOptionPane.QUESTION_MESSAGE);

        JButton okBtn = primaryButton("确定");
        JButton cancelBtn = secondaryButton("取消");
        okBtn.addActionListener(e -> pane.setValue(JOptionPane.YES_OPTION));
        cancelBtn.addActionListener(e -> pane.setValue(JOptionPane.CANCEL_OPTION));
        pane.setOptions(new Object[]{okBtn, cancelBtn});
        pane.setInitialValue(okBtn);

        JDialog dlg = pane.createDialog(parent, title);
        dlg.setResizable(false);
        dlg.setVisible(true);

        Object val = pane.getValue();
        if (val instanceof Integer && (Integer) val == JOptionPane.YES_OPTION) {
            return JOptionPane.OK_OPTION;
        }
        return JOptionPane.CANCEL_OPTION;
    }

    /**
     * 带蓝色主按钮的提示弹窗（确定=primaryButton，点击自动关闭）
     */
    public static void showInfo(java.awt.Component parent, String message, String title) {
        JOptionPane pane = new JOptionPane(message, JOptionPane.INFORMATION_MESSAGE,
                JOptionPane.DEFAULT_OPTION, null, null);

        JButton okBtn = primaryButton("确定");
        okBtn.addActionListener(e -> pane.setValue(JOptionPane.OK_OPTION));
        pane.setOptions(new Object[]{okBtn});
        pane.setInitialValue(okBtn);

        JDialog dlg = pane.createDialog(parent, title);
        dlg.setResizable(false);
        dlg.setVisible(true);
    }

    // ==================== 卡片 ====================

    /** 白色圆角卡片（浅描边，无阴影） */
    public static JPanel card() {
        JPanel p = new JPanel();
        p.setBackground(UIConstants.CARD_BG);
        p.setBorder(BorderFactory.createCompoundBorder(
                new RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_LG),
                new EmptyBorder(UIConstants.SPACING_LG, UIConstants.SPACING_LG,
                        UIConstants.SPACING_LG, UIConstants.SPACING_LG)));
        return p;
    }

    /** 区块标题：蓝色竖条 + 标题（圆角卡片配套） */
    public static JComponent sectionHeader(String title) {
        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.setBorder(new EmptyBorder(0, 0, UIConstants.SPACING_SM, 0));

        JLabel bar = new JLabel();
        bar.setOpaque(true);
        bar.setBackground(UIConstants.PRIMARY_COLOR);
        bar.setPreferredSize(new Dimension(UIConstants.SECTION_BAR_W, UIConstants.SECTION_BAR_H));

        JLabel label = new JLabel(title);
        label.setFont(UIConstants.SUBTITLE_FONT);
        label.setForeground(UIConstants.TEXT_PRIMARY);
        label.setBorder(new EmptyBorder(0, UIConstants.SPACING_SM, 0, 0));

        header.add(bar, BorderLayout.WEST);
        header.add(label, BorderLayout.CENTER);
        return header;
    }

    // ==================== 表格 ====================

    /**
     * 表格容器：白底、外框与筛选框同色（BORDER_LIGHT 浅灰），表头与表格直接铺满可用区域。
     * 表格/滚动容器是直角整宽元素，只描浅灰直边、不套圆角（圆角会在四角露出底色）。
     */
    public static JScrollPane cardTable(JTable table) {
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createLineBorder(UIConstants.BORDER_LIGHT));
        scroll.getViewport().setBackground(UIConstants.CARD_BG);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        return scroll;
    }

    /**
     * 应用统一的现代表格观感：字体驱动的行高、浅灰表头、淡网格、蓝色选中
     */
    public static void styleTable(JTable table) {
        table.setRowHeight(UIConstants.TABLE_ROW_HEIGHT);
        table.setFont(UIConstants.TABLE_BODY_FONT);
        table.setForeground(UIConstants.TEXT_PRIMARY);
        table.setSelectionBackground(UIConstants.TABLE_SELECTED_BG);
        table.setSelectionForeground(UIConstants.TEXT_PRIMARY);
        table.setGridColor(UIConstants.TABLE_GRID_COLOR);
        table.setShowHorizontalLines(true);
        table.setShowVerticalLines(false);
        table.setIntercellSpacing(new Dimension(0, 1));
        table.setBorder(null);
        table.setSelectionMode(javax.swing.ListSelectionModel.SINGLE_SELECTION);

        JTableHeader header = table.getTableHeader();
        header.setPreferredSize(new Dimension(header.getPreferredSize().width, UIConstants.TABLE_HEADER_HEIGHT));
        header.setDefaultRenderer(new ModernHeaderRenderer());
        header.setReorderingAllowed(false);

        // 数据单元格默认渲染器：斑马纹 + 12px 内边距感
        table.setDefaultRenderer(Object.class, new ZebraCellRenderer());
    }

    /**
     * 只设字体颜色的风险等级骨架：选中=黑字，未选中按风险等级变色（极高/高→DANGER_COLOR，中→WARNING_COLOR，低→SUCCESS_COLOR，空→默认黑）。
     * 背景完全不动，留给调用方自己管（适合 SummaryFlowPanel 这种有追踪/穿透/核查标注等多层背景通道的复杂场景）。
     */
    public static void applyRiskForeground(Component c, String risk, boolean isSelected) {
        if (isSelected) {
            c.setForeground(Color.BLACK);
        } else {
            if ("极高".equals(risk) || "高".equals(risk)) c.setForeground(UIConstants.DANGER_COLOR);
            else if ("中".equals(risk)) c.setForeground(UIConstants.WARNING_COLOR);
            else if ("低".equals(risk)) c.setForeground(UIConstants.SUCCESS_COLOR);
            else c.setForeground(Color.BLACK);
        }
    }

    /**
     * 完整的"风险等级驱动"行骨架：选中=TABLE_SELECTED_BG+黑字；未选中=纯白底+风险字体色（不做斑马纹）。
     * 内部先调 applyRiskForeground 再补背景，适合三个子页签那种简单场景。
     */
    public static void applyRiskRowStyle(Component c, String risk, boolean isSelected) {
        if (isSelected) {
            c.setBackground(UIConstants.TABLE_SELECTED_BG);
        } else {
            c.setBackground(UIConstants.CARD_BG);
        }
        applyRiskForeground(c, risk, isSelected);
    }

    /** 浅灰表头渲染器 */
    public static class ModernHeaderRenderer extends DefaultTableCellRenderer {
        public ModernHeaderRenderer() {
            setOpaque(true);
            setFont(UIConstants.TABLE_HEADER_FONT);
            setForeground(UIConstants.TABLE_HEADER_FG);
            setBackground(UIConstants.TABLE_HEADER_BG);
            setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, 0, UIConstants.BORDER_LIGHT),
                    new EmptyBorder(0, 12, 0, 12)));
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            setText(value == null ? "" : value.toString());
            setHorizontalAlignment(SwingConstants.LEFT);
            return this;
        }
    }

    /** 斑马纹单元格渲染器 */
    public static class ZebraCellRenderer extends DefaultTableCellRenderer {
        public ZebraCellRenderer() {
            setOpaque(true);
            setFont(UIConstants.TABLE_BODY_FONT);
            setBorder(new EmptyBorder(0, 12, 0, 12));
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            setText(value == null ? "" : value.toString());
            if (isSelected) {
                setBackground(UIConstants.TABLE_SELECTED_BG);
                setForeground(UIConstants.TEXT_PRIMARY);
            } else {
                setBackground(row % 2 == 0 ? Color.WHITE : UIConstants.TABLE_ROW_ALT_BG);
                setForeground(UIConstants.TEXT_PRIMARY);
            }
            return this;
        }
    }

    /**
     * 风险行渲染器：按风险等级整行着色；风险等级列加粗；借贷方向列“进”绿、“出”红并加粗。
     * 行为与 AnomalyAnalysisPanel 原匿名渲染器逐项一致（颜色、字体、边框、缺值显示均未改动）。
     */
    public static class RiskRowRenderer extends DefaultTableCellRenderer {
        private final int riskColumn;
        private final int directionColumn;

        /**
         * @param riskColumn      风险等级所在列下标，传负数表示本表无风险列
         * @param directionColumn 借贷方向所在列下标，传负数表示本表无方向列
         */
        public RiskRowRenderer(int riskColumn, int directionColumn) {
            this.riskColumn = riskColumn;
            this.directionColumn = directionColumn;
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            String rowRisk = riskColumn >= 0 ? (String) table.getValueAt(row, riskColumn) : null;
            applyRiskRowStyle(this, rowRisk, isSelected);
            if (column == riskColumn) {
                if (rowRisk != null && !rowRisk.isEmpty()) setFont(UIConstants.TABLE_BOLD_FONT);
            } else if (column == directionColumn) {
                String dc = (value != null) ? value.toString().trim() : "";
                if (dc.contains("进")) {
                    setForeground(UIConstants.SUCCESS_COLOR);
                    setFont(UIConstants.TABLE_BOLD_FONT);
                } else if (dc.contains("出")) {
                    setForeground(UIConstants.DANGER_COLOR);
                    setFont(UIConstants.TABLE_BOLD_FONT);
                }
            }
            setBorder(BorderFactory.createEmptyBorder(5, 12, 5, 12));
            return this;
        }
    }

    /** 工厂方法：风险行渲染器（见 {@link RiskRowRenderer}） */
    public static RiskRowRenderer riskRowRenderer(int riskColumn, int directionColumn) {
        return new RiskRowRenderer(riskColumn, directionColumn);
    }
}
