package com.bankflow.ui.visualization;

import com.bankflow.ui.UIConstants;
import com.bankflow.ui.theme.DialogStyle;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.JTableHeader;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;

/**
 * 页签模块化的共享工具类
 * 提供统一的UI组件创建、金额格式化、HTML转义等方法
 */
public final class TabUIHelper {

    private TabUIHelper() {}

    // ======== 颜色常量（快捷引用） ========
    public static final Color PRIMARY_COLOR = UIConstants.PRIMARY_COLOR;
    public static final Color SUCCESS_COLOR = UIConstants.SUCCESS_COLOR;
    public static final Color WARNING_COLOR = UIConstants.WARNING_COLOR;
    public static final Color DANGER_COLOR = UIConstants.DANGER_COLOR;
    public static final Color INFO_COLOR = UIConstants.INFO_COLOR;
    public static final Color BORDER_LIGHT = UIConstants.BORDER_LIGHT;
    public static final Color CARD_BG = UIConstants.CARD_BG;
    public static final Color SECTION_BG = UIConstants.SECTION_BG;
    public static final Color PAGE_BG = UIConstants.PAGE_BG;
    public static final Color TEXT_PRIMARY = UIConstants.TEXT_PRIMARY;
    public static final Color TEXT_SECONDARY = UIConstants.TEXT_SECONDARY;

    // ======== 字体常量 ========
    public static final Font CHINESE_FONT = UIConstants.CHINESE_FONT;
    public static final Font TITLE_FONT = UIConstants.TITLE_FONT;
    public static final Font SUBTITLE_FONT = UIConstants.SUBTITLE_FONT;
    public static final Font LABEL_FONT = UIConstants.LABEL_FONT;
    public static final Font VALUE_FONT = UIConstants.VALUE_FONT;
    public static final Font SMALL_FONT = UIConstants.SMALL_FONT;
    public static final Font CAPTION_FONT = UIConstants.CAPTION_FONT;
    public static final Font SMALL_BOLD_FONT = UIConstants.SMALL_BOLD_FONT;
    public static final Font BODY_BOLD_FONT = UIConstants.BODY_BOLD_FONT;
    public static final Font LARGE_FONT = UIConstants.LARGE_FONT;
    public static final Font PAGE_TITLE_FONT = UIConstants.PAGE_TITLE_FONT;
    public static final Font VALUE_SM_FONT = UIConstants.VALUE_SM_FONT;
    public static final Font DISPLAY_FONT = UIConstants.DISPLAY_FONT;

    // ======== 金额单位常量 ========
    public static final BigDecimal WAN = new BigDecimal("10000");
    public static final BigDecimal YI = new BigDecimal("100000000");
    public static final double WAN_DOUBLE = 10000.0;

    // ======== 表头样式常量（引用 UIConstants 统一样式） ========
    public static final Color TABLE_HEADER_BG = UIConstants.TABLE_HEADER_BG;
    public static final Color TABLE_HEADER_FG = UIConstants.TABLE_HEADER_FG;
    public static final Color TABLE_ROW_ALT_BG = UIConstants.TABLE_ROW_ALT_BG;
    public static final Color TABLE_SELECTED_BG = UIConstants.TABLE_SELECTED_BG;

    /**
     * 只设字体颜色的风险等级骨架：选中=黑字，未选中按风险等级变色（极高/高→DANGER_COLOR，中→WARNING_COLOR，低→SUCCESS_COLOR，空→默认黑）。
     * 背景完全不动，留给调用方自己管（适合 SummaryFlowPanel 这种有追踪/穿透/核查标注等多层背景通道的复杂场景）。
     */
    public static void applyRiskForeground(Component c, String risk, boolean isSelected) {
        if (isSelected) {
            c.setForeground(Color.BLACK);
        } else {
            if ("极高".equals(risk) || "高".equals(risk)) c.setForeground(DANGER_COLOR);
            else if ("中".equals(risk)) c.setForeground(WARNING_COLOR);
            else if ("低".equals(risk)) c.setForeground(SUCCESS_COLOR);
            else c.setForeground(Color.BLACK);
        }
    }

    /**
     * 完整的"风险等级驱动"行骨架：选中=TABLE_SELECTED_BG+黑字；未选中=斑马纹+风险字体色。
     * 内部先调 applyRiskForeground 再补背景，适合三个子页签那种简单场景。
     */
    public static void applyRiskRowStyle(Component c, String risk, boolean isSelected, int row) {
        if (isSelected) {
            c.setBackground(TABLE_SELECTED_BG);
        } else {
            c.setBackground(row % 2 == 0 ? Color.WHITE : TABLE_ROW_ALT_BG);
        }
        applyRiskForeground(c, risk, isSelected);
    }

    /**
     * 创建统计卡片（异常交易/关联账号/资金流向/碰撞分析通用）
     * 现代风格：白色圆角卡片 + 左侧 4px 彩色竖条 + 灰色小标签 + 彩色大数字
     */
    public static JPanel createAnomalyStatCard(String title, String value, Color color) {
        JPanel card = new JPanel(new BorderLayout(4, 2));
        card.setBackground(UIConstants.CARD_BG);
        card.setBorder(BorderFactory.createCompoundBorder(
            new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_MD),
            BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 3, 0, 0, color),
                BorderFactory.createEmptyBorder(6, UIConstants.SPACING_MD, 6, UIConstants.SPACING_MD))
        ));

        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(UIConstants.CAPTION_FONT);
        titleLabel.setForeground(UIConstants.TEXT_SECONDARY);
        card.add(titleLabel, BorderLayout.NORTH);

        JLabel valueLabel = new JLabel(value);
        valueLabel.setFont(UIConstants.PAGE_TITLE_FONT);
        valueLabel.setForeground(color);
        card.add(valueLabel, BorderLayout.CENTER);

        return card;
    }

    /**
     * 创建汇总卡片
     */
    public static JPanel createSummaryCard(String title, String value, Color color) {
        return createAnomalyStatCard(title, value, color);
    }

    /**
     * 单行筛选栏：标题 + 复选框 + 按钮 全部水平排布在同一 FlowLayout。
     * 高度只由 checkbox 自身高度 + 上下 3px 内边距决定（约 28px），比表头更轻，不抢明细表的视觉重心。
     * 业务通过 getClientProperty("filterContent") 拿内容容器 add 复选框/按钮。
     */
    public static JPanel createFilterGroup(String title, java.awt.LayoutManager contentLayout) {
        JPanel group = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        group.setBackground(UIConstants.SECTION_BG);
        group.setBorder(BorderFactory.createCompoundBorder(
            new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_SM),
            BorderFactory.createEmptyBorder(3, UIConstants.SPACING_MD, 3, UIConstants.SPACING_MD)
        ));

        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(UIConstants.CAPTION_FONT.deriveFont(java.awt.Font.BOLD));
        titleLabel.setForeground(UIConstants.TEXT_SECONDARY);
        if (title != null && !title.isEmpty()) group.add(titleLabel);

        JPanel content = new JPanel(contentLayout);
        content.setOpaque(false);
        group.add(content);
        // 暴露内容容器供业务添加组件
        group.putClientProperty("filterContent", content);
        return group;
    }

    /**
     * 统一数据表观感：浅灰表头（12px 粗体/36px 高）+ 行间细分隔线（无竖线）
     * 列宽、渲染器等由调用方自行设置
     */
    public static void styleDataTable(JTable table) {
        table.setFont(LABEL_FONT);
        table.setRowHeight(UIConstants.TABLE_ROW_HEIGHT);
        JTableHeader header = table.getTableHeader();
        header.setFont(SMALL_FONT.deriveFont(Font.BOLD));
        header.setBackground(UIConstants.TABLE_HEADER_BG);
        header.setForeground(UIConstants.TABLE_HEADER_FG);
        header.setReorderingAllowed(false);
        header.setPreferredSize(new Dimension(header.getPreferredSize().width, UIConstants.TABLE_HEADER_HEIGHT));
        table.setShowVerticalLines(false);
        table.setShowHorizontalLines(true);
        table.setGridColor(UIConstants.TABLE_GRID_COLOR);
        table.setIntercellSpacing(new Dimension(0, 1));
    }

    /**
     * 创建统一样式的JTable
     */
    public static JTable createStyledTable(Object[][] data, String[] columnNames) {
        DefaultTableModel tableModel = new DefaultTableModel(data, columnNames) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };

        JTable table = new JTable(tableModel);
        table.setFont(LABEL_FONT);
        table.setRowHeight(UIConstants.TABLE_ROW_HEIGHT);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 0));
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);

        JTableHeader header = table.getTableHeader();
        header.setFont(BODY_BOLD_FONT);
        header.setBackground(TABLE_HEADER_BG);
        header.setForeground(TABLE_HEADER_FG);
        header.setReorderingAllowed(false);

        return table;
    }

    /**
     * 设置表格自适应内容高度
     */
    public static void applyTablePreferredSize(JTable table) {
        int prefHeight = table.getRowCount() * table.getRowHeight();
        int prefWidth = 0;
        for (int i = 0; i < table.getColumnCount(); i++) {
            prefWidth += table.getColumnModel().getColumn(i).getPreferredWidth();
        }
        table.setPreferredSize(new Dimension(prefWidth, prefHeight));
    }

    /**
     * 流程节点 pill（交集/资金路径通用）：圆角小标签，可选点击回调。
     */
    public static JLabel flowNode(String name, Color bg, Color fg, java.util.function.Consumer<String> onClick) {
        JLabel node = new JLabel(name);
        node.setFont(SMALL_FONT.deriveFont(Font.BOLD));
        node.setForeground(fg);
        node.setBackground(bg);
        node.setOpaque(true);
        node.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
        if (onClick != null) {
            node.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            node.setToolTipText("点击查看 " + name);
            node.addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) {
                    onClick.accept(name);
                }
            });
        }
        return node;
    }

    /**
     * 流程箭头：说明 / 金额 / 时间 三行 + 加粗箭头，整块可点击。
     *
     * @param caption 首行说明（可为 null）
     * @param onClick 点击回调（可为 null）
     */
    public static JComponent flowArrow(String caption, String amountText, String timeText,
                                       String tooltip, Runnable onClick) {
        JPanel arrow = new JPanel();
        arrow.setLayout(new BoxLayout(arrow, BoxLayout.Y_AXIS));
        arrow.setOpaque(false);
        arrow.add(labelRow(caption, TEXT_SECONDARY, SwingConstants.CENTER));
        arrow.add(labelRow(amountText, UIConstants.PROFILE_ORANGE_FG, SwingConstants.CENTER));
        arrow.add(labelRow(timeText, UIConstants.TEXT_PLACEHOLDER, SwingConstants.CENTER));

        JLabel sym = new JLabel("→");
        sym.setFont(LABEL_FONT.deriveFont(Font.BOLD, 14f));
        sym.setForeground(UIConstants.PROFILE_ORANGE_FG);
        sym.setAlignmentX(Component.CENTER_ALIGNMENT);
        arrow.add(sym);

        if (onClick != null) {
            arrow.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            if (tooltip != null) arrow.setToolTipText(tooltip);
            arrow.addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) {
                    onClick.run();
                }
            });
        }
        return arrow;
    }

    private static JLabel labelRow(String text, Color color, int align) {
        JLabel label = new JLabel(text == null ? "" : text);
        label.setFont(CAPTION_FONT);
        label.setForeground(color);
        label.setAlignmentX(Component.CENTER_ALIGNMENT);
        label.setHorizontalAlignment(align);
        return label;
    }

    /**
     * 格式化金额（自动选择万/亿单位）
     */
    public static String formatAmount(BigDecimal amount) {
        if (amount == null) return "0";

        DecimalFormat df = new DecimalFormat("#,###");
        double yi = amount.abs().divide(YI).doubleValue();
        if (yi >= 1) {
            return String.format("¥%.2f亿", amount.divide(YI, 2, RoundingMode.HALF_UP).doubleValue());
        }

        double wan = amount.abs().divide(WAN).doubleValue();
        if (wan >= 1) {
            return String.format("¥%.2f万", amount.divide(WAN, 2, RoundingMode.HALF_UP).doubleValue());
        }

        return "¥" + df.format(amount);
    }

    /**
     * 格式化金额（万元显示）
     */
    public static String formatAmountForDisplay(BigDecimal amount) {
        if (amount == null) return "0万";
        double value = amount.doubleValue();
        if (value >= WAN_DOUBLE) {
            return String.format("%.2f万", value / WAN_DOUBLE);
        }
        return String.format("%.2f元", value);
    }

    /**
     * HTML转义
     */
    public static String escapeHtml(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /**
     * 简化HTML转义（不含引号）
     */
    public static String esc(String str) {
        if (str == null || str.isEmpty()) return "";
        return str.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /**
     * 格式化键值对HTML：不写死 font-size，字号跟随 JLabel 自身字体，
     * 这样同一张卡片里的键值和小标题自然同号，不会出现 HTML 字号把文字撑大的情况。
     */
    public static String formatKeyValue(String key, String value) {
        return "<html><span style='color:#888'>" + key + "：</span><span style='color:#333'>" + value + "</span></html>";
    }

    /**
     * 格式化带颜色的键值对HTML（字号同样跟随组件字体）
     */
    public static String formatKeyValueWithColor(String key, String value, String color) {
        return "<html><span style='color:#888'>" + key + "：</span><span style='color:" + color + ";font-weight:bold'>" + value + "</span></html>";
    }

    /**
     * 显示HTML详情弹窗（统一居中、滚动到顶部）——已迁移至 DialogStyle
     */
    public static void showHtmlDetailDialog(Window ancestor, String title, JEditorPane editorPane, Dimension size) {
        editorPane.setEditable(false);
        editorPane.setBackground(Color.WHITE);

        final int targetWidth = size.width;
        editorPane.setSize(targetWidth, Short.MAX_VALUE);

        // 固定宽度让 HTML 正确换行，再包成 scrollPane
        JEditorPane constrainedPane = new JEditorPane(editorPane.getContentType(), editorPane.getText()) {
            @Override
            public java.awt.Dimension getPreferredSize() {
                return new java.awt.Dimension(targetWidth, super.getPreferredSize().height);
            }
        };
        constrainedPane.setEditable(false);
        constrainedPane.setBackground(Color.WHITE);
        constrainedPane.setSize(targetWidth, Short.MAX_VALUE);

        JScrollPane scrollPane = new JScrollPane(constrainedPane);
        scrollPane.setPreferredSize(size);

        // 统一弹窗风格：MODELESS 详情 + 屏幕居中（centerOnOwner=false）
        DialogStyle.detail(ancestor, title)
                .centerOnOwner(false)
                .content(scrollPane)
                .open();

        SwingUtilities.invokeLater(() -> {
            scrollPane.getVerticalScrollBar().setValue(0);
            editorPane.setCaretPosition(0);
        });
    }

    /**
     * 格式化资产金额
     */
    public static String formatAssetAmount(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) == 0) return "0元";
        if (amount.compareTo(new BigDecimal("10000")) >= 0) {
            return amount.divide(new BigDecimal("10000"), 2, BigDecimal.ROUND_HALF_UP) + "万元";
        }
        return amount.toPlainString() + "元";
    }

    // ======== 页签风格工厂方法 ========

    /**
     * 标准页签面板：PAGE_BG 底色 + 8px 内边距 + BorderLayout(8,8)
     */
    public static JPanel createPagePanel() {
        return createPagePanel(new java.awt.BorderLayout(8, 8));
    }

    /**
     * 标准页签面板：PAGE_BG 底色 + 8px 内边距 + 自定义布局
     */
    public static JPanel createPagePanel(java.awt.LayoutManager layout) {
        JPanel panel = new JPanel(layout);
        panel.setBackground(UIConstants.SECTION_BG);
        panel.setBorder(javax.swing.BorderFactory.createEmptyBorder(8, 8, 8, 8));
        return panel;
    }

    /**
     * 统计卡片容器：GridLayout(1, columns, 8, 8) + 透明底
     */
    public static JPanel createStatCardsPanel(int columns) {
        JPanel panel = new JPanel(new java.awt.GridLayout(1, columns, 8, 8));
        panel.setOpaque(false);
        return panel;
    }

    /**
     * 明细表格容器：白色直角卡片（1px 浅描边、无圆角、无内边距）。
     * 表头整行铺满、四角本身就是直角，外层再用圆角只会在四角露出页面底色，
     * 视觉上像把表格裁进一个盒子，所以这里统一改为直边，让表格自己撑满可用区域。
     */
    public static JPanel createTableCardPanel() {
        JPanel panel = new JPanel(new java.awt.BorderLayout());
        panel.setBackground(UIConstants.CARD_BG);
        panel.setBorder(BorderFactory.createLineBorder(UIConstants.BORDER_LIGHT));
        return panel;
    }

    /**
     * 标准滚动面板：border=null + viewport 背景 PAGE_BG + unitIncrement=16
     */
    public static JScrollPane createStyledScrollPane(javax.swing.JComponent view) {
        JScrollPane scroll = new JScrollPane(view);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(UIConstants.SECTION_BG);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        return scroll;
    }
}
