package com.bankflow.ui.theme;

import com.bankflow.ui.UIConstants;
import com.formdev.flatlaf.FlatLightLaf;

import javax.swing.BorderFactory;
import javax.swing.UIManager;
import java.awt.Color;
import java.awt.Font;

/**
 * 应用主题入口：基于 FlatLaf Light 的 Ant Design / 飞书风格定制
 * 在主窗口创建前调用 {@link #setup()} 一次即可
 */
public final class AppTheme {

    private AppTheme() {}

    private static boolean initialized = false;

    public static void setup() {
        if (initialized) return;
        initialized = true;

        FlatLightLaf.setup();

        Font baseFont = UIConstants.CHINESE_FONT.deriveFont(Font.PLAIN, 13f);

        // ---------- 全局字体 ----------
        UIManager.put("defaultFont", baseFont);
        UIManager.put("Label.font", baseFont);
        UIManager.put("Button.font", baseFont);
        UIManager.put("TextField.font", baseFont);
        UIManager.put("TextArea.font", UIConstants.CHINESE_FONT.deriveFont(Font.PLAIN, 12f));
        UIManager.put("Table.font", UIConstants.CHINESE_FONT.deriveFont(Font.PLAIN, 12f));
        UIManager.put("TableHeader.font", UIConstants.CHINESE_FONT.deriveFont(Font.BOLD, 12f));
        UIManager.put("List.font", baseFont);
        UIManager.put("ComboBox.font", baseFont);
        UIManager.put("CheckBox.font", baseFont);
        UIManager.put("RadioButton.font", baseFont);
        UIManager.put("TabbedPane.font", UIConstants.CHINESE_FONT.deriveFont(Font.PLAIN, 13f));
        UIManager.put("MenuBar.font", baseFont);
        UIManager.put("MenuItem.font", baseFont);
        UIManager.put("PopupMenu.font", baseFont);
        UIManager.put("OptionPane.font", baseFont);
        UIManager.put("TitledBorder.font", UIConstants.CHINESE_FONT.deriveFont(Font.BOLD, 13f));

        // ---------- 颜色体系 ----------
        UIManager.put("Component.background", UIConstants.CARD_BG);
        UIManager.put("Panel.background", UIConstants.APP_BACKGROUND);
        UIManager.put("Component.foreground", UIConstants.TEXT_PRIMARY);
        UIManager.put("Component.borderColor", UIConstants.BORDER_COLOR);
        UIManager.put("Component.focusColor", UIConstants.PRIMARY_COLOR);
        UIManager.put("Component.focusedBorderColor", UIConstants.PRIMARY_COLOR);
        // 表格滚动面板外框：与筛选框外圈同色（FlatLaf 默认会在 JTable 入屏时回装该边框，此处统一改色）
        UIManager.put("Table.scrollPaneBorder", BorderFactory.createLineBorder(UIConstants.BORDER_LIGHT));

        // ---------- 按钮 ----------
        UIManager.put("Button.arc", UIConstants.RADIUS_SM);
        UIManager.put("Button.default.background", UIConstants.PRIMARY_COLOR);
        UIManager.put("Button.default.foreground", Color.WHITE);
        UIManager.put("Button.default.hoverBackground", UIConstants.PRIMARY_HOVER);
        UIManager.put("Button.default.pressedBackground", UIConstants.PRIMARY_ACTIVE);
        UIManager.put("Button.default.focusColor", UIConstants.PRIMARY_COLOR);
        // 弹窗打开时确定键即默认按钮且持有焦点，FlatLaf 默认用 95% 亮度的浅色底，
        // 会导致「默认态白底、hover 才变蓝」，此处显式保持品牌蓝实心底
        UIManager.put("Button.default.focusedBackground", UIConstants.PRIMARY_COLOR);
        UIManager.put("Button.default.focusedForeground", Color.WHITE);

        // ---------- 输入框 ----------
        UIManager.put("TextField.arc", UIConstants.RADIUS_SM);
        UIManager.put("FormattedTextField.arc", UIConstants.RADIUS_SM);
        UIManager.put("ComboBox.arc", UIConstants.RADIUS_SM);
        UIManager.put("Spinner.arc", UIConstants.RADIUS_SM);

        // ---------- 表格：浅灰表头、淡网格、行高 ----------
        UIManager.put("Table.rowHeight", UIConstants.TABLE_ROW_HEIGHT);
        UIManager.put("Table.showHorizontalLines", true);
        UIManager.put("Table.showVerticalLines", false);
        UIManager.put("Table.gridColor", UIConstants.TABLE_GRID_COLOR);
        UIManager.put("Table.intercellSpacing", new java.awt.Dimension(0, 1));
        UIManager.put("Table.selectionBackground", UIConstants.TABLE_SELECTED_BG);
        UIManager.put("Table.selectionForeground", UIConstants.TEXT_PRIMARY);
        UIManager.put("Table.selectionInactiveBackground", UIConstants.TABLE_SELECTED_BG);
        UIManager.put("TableHeader.height", UIConstants.TABLE_HEADER_HEIGHT);
        UIManager.put("TableHeader.background", UIConstants.TABLE_HEADER_BG);
        UIManager.put("TableHeader.foreground", UIConstants.TABLE_HEADER_FG);
        UIManager.put("TableHeader.separatorColor", UIConstants.BORDER_LIGHT);
        UIManager.put("TableHeader.bottomSeparatorColor", UIConstants.BORDER_LIGHT);
        UIManager.put("TableHeader.cellMargins", new java.awt.Insets(0, 12, 0, 12));

        // ---------- 滚动条：纤细现代风 ----------
        UIManager.put("ScrollBar.width", 10);
        UIManager.put("ScrollBar.thumbArc", 5);
        UIManager.put("ScrollBar.thumbInsets", new java.awt.Insets(2, 2, 2, 2));
        UIManager.put("ScrollBar.trackArc", 999);
        UIManager.put("ScrollBar.hoverTrackColor", new Color(0, 0, 0, 0));
        UIManager.put("ScrollBar.hoverThumbColor", new Color(0, 0, 0, 60));
        UIManager.put("ScrollBar.hoverThumbWithTrackColor", new Color(0, 0, 0, 60));

        // ---------- 选项卡：扁平、顶部对齐 ----------
        UIManager.put("TabbedPane.tabHeight", 40);
        UIManager.put("TabbedPane.tabSelectionWidth", 2);
        UIManager.put("TabbedPane.selectedBackground", Color.WHITE);
        UIManager.put("TabbedPane.selectedForeground", UIConstants.PRIMARY_COLOR);
        UIManager.put("TabbedPane.foreground", UIConstants.TEXT_SECONDARY);
        UIManager.put("TabbedPane.background", UIConstants.APP_BACKGROUND);
        UIManager.put("TabbedPane.contentAreaColor", Color.WHITE);
        UIManager.put("TabbedPane.contentBorderColor", UIConstants.BORDER_LIGHT);
        UIManager.put("TabbedPane.hoverColor", new Color(0, 0, 0, 0));
        UIManager.put("TabbedPane.hoverForeground", UIConstants.TEXT_PRIMARY);
        UIManager.put("TabbedPane.tabInsets", new java.awt.Insets(0, 18, 0, 18));

        // ---------- 下拉 / 复选 / 单选 ----------
        UIManager.put("CheckBox.icon.style", "filled");
        UIManager.put("RadioButton.icon.style", "filled");
        UIManager.put("CheckBox.icon.selectedBackground", UIConstants.PRIMARY_COLOR);
        UIManager.put("CheckBox.icon.focusedSelectedBackground", UIConstants.PRIMARY_COLOR);
        UIManager.put("RadioButton.icon.selectedBackground", UIConstants.PRIMARY_COLOR);

        // ---------- 进度条 ----------
        UIManager.put("ProgressBar.arc", 999);
        UIManager.put("ProgressBar.selectionWidth", 0);
        UIManager.put("ProgressBar.foreground", UIConstants.PRIMARY_COLOR);
        UIManager.put("ProgressBar.background", new Color(240, 240, 240));

        // ---------- Tooltip ----------
        UIManager.put("ToolTip.arc", UIConstants.RADIUS_SM);

        // ---------- 菜单 / 右键 ----------
        UIManager.put("MenuItem.selectionBackground", UIConstants.PRIMARY_LIGHT);
        UIManager.put("MenuItem.selectionForeground", UIConstants.TEXT_PRIMARY);

        // ---------- 分割线 ----------
        UIManager.put("Separator.foreground", UIConstants.BORDER_LIGHT);
        UIManager.put("TitledBorder.titleColor", UIConstants.TEXT_PRIMARY);
    }
}
