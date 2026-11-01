package com.bankflow.ui;

import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.border.Border;

/**
 * 统一设计系统常量（Ant Design / 飞书风格）
 * 颜色 / 字体 / 间距 / 圆角 / 边框 / 表格样式 全部在此集中管理
 * 各页签、面板应引用本类常量，禁止各自硬编码
 */
public final class UIConstants {

    private UIConstants() {}

    // ===================== 语义色：品牌 / 状态（Ant Design 5 色板） =====================
    public static final Color PRIMARY_COLOR   = new Color(22, 119, 255);   // 品牌蓝 #1677FF
    public static final Color PRIMARY_HOVER   = new Color(64, 150, 255);   // 悬停蓝 #4096FF
    public static final Color PRIMARY_ACTIVE  = new Color(9, 88, 217);     // 按下蓝 #0958D9
    public static final Color PRIMARY_DARK    = PRIMARY_ACTIVE;           // 向后兼容
    public static final Color PRIMARY_LIGHT   = new Color(230, 244, 255); // 浅蓝（选中/高亮背景）#E6F4FF
    public static final Color PRIMARY_BORDER  = new Color(145, 200, 255); // 蓝色控件描边 #91CAFF
    public static final Color SUCCESS_COLOR   = new Color(103, 194, 58);  // 成功绿 #67C23A
    public static final Color WARNING_COLOR   = new Color(230, 162, 60);  // 警告橙 #E6A23C
    public static final Color DANGER_COLOR    = new Color(245, 108, 108); // 危险红 #F56C6C
    public static final Color DANGER_HOVER    = new Color(255, 120, 117);
    public static final Color INFO_COLOR      = new Color(22, 119, 255);

    // ===================== 语义色：风险等级（履历时间轴 / 异常标注） =====================
    public static final Color RISK_LOW_FG    = new Color(91, 112, 131);   // 低风险文字
    public static final Color RISK_LOW_BG    = new Color(238, 242, 246);  // 低风险底色
    public static final Color RISK_MID_FG    = new Color(183, 121, 31);   // 中风险文字
    public static final Color RISK_MID_BG    = new Color(255, 248, 225);  // 中风险底色
    public static final Color RISK_HIGH_FG   = new Color(216, 74, 20);    // 高风险文字
    public static final Color RISK_HIGH_BG   = new Color(255, 240, 232);  // 高风险底色
    public static final Color RISK_SEVERE_FG = new Color(198, 40, 40);    // 极高风险文字
    public static final Color RISK_SEVERE_BG = new Color(253, 236, 236);  // 极高风险底色

    // ===================== 语义色：现金 / 资金方向 =====================
    public static final Color CASH_FG      = new Color(114, 46, 209);    // 现金标记文字
    public static final Color CASH_BG      = new Color(243, 232, 255);   // 现金标记底色
    public static final Color MONEY_IN_FG  = new Color(46, 125, 50);     // 流入文字（绿）
    public static final Color MONEY_IN_BG  = new Color(232, 245, 233);   // 流入底色（浅绿）
    public static final Color MONEY_OUT_FG = new Color(198, 40, 40);     // 流出文字（红）
    public static final Color MONEY_OUT_BG = new Color(253, 236, 236);   // 流出底色（浅红）
    public static final Color FOCUS_BG     = new Color(245, 250, 255);   // 聚焦任期背景（淡蓝）
    public static final Color SALARY_FG    = new Color(156, 39, 176);    // 工资收入（紫）

    // ===================== 语义色：标签 / 画像卡（交集分析等） =====================
    public static final Color TAG_ORANGE_BG = new Color(255, 243, 224);  // 标签浅橙底
    public static final Color TAG_ORANGE_FG = new Color(230, 81, 0);     // 标签橙字
    public static final Color TAG_BLUE_BG   = new Color(227, 242, 253);  // 标签浅蓝底
    public static final Color TAG_BLUE_FG   = new Color(21, 101, 192);   // 标签蓝字
    public static final Color TAG_PURPLE_BG = new Color(243, 229, 245);  // 标签浅紫底
    public static final Color TAG_PURPLE_FG = new Color(123, 31, 162);   // 标签紫字
    public static final Color TAG_GRAY_BG   = new Color(245, 245, 245);  // 标签浅灰底
    public static final Color TAG_GRAY_FG   = new Color(117, 117, 117);  // 标签灰字

    // 画像/角色判定卡（标题字 + 浅底）
    public static final Color PROFILE_RED_FG    = new Color(211, 47, 47);
    public static final Color PROFILE_RED_BG    = new Color(255, 242, 240);
    public static final Color PROFILE_ORANGE_FG = new Color(250, 140, 22);
    public static final Color PROFILE_ORANGE_BG = new Color(255, 247, 230);
    public static final Color PROFILE_PURPLE_BG = new Color(249, 240, 255);  // 字色复用 TAG_PURPLE_FG
    public static final Color PROFILE_BLUE_FG   = new Color(25, 118, 210);
    public static final Color PROFILE_BLUE_BG   = new Color(230, 244, 255);
    public static final Color PROFILE_GREEN_FG  = new Color(56, 142, 60);
    public static final Color PROFILE_GREEN_BG  = new Color(246, 255, 237);

    // 关联强度星级（1~2 级复用 TEXT_PLACEHOLDER / WARNING_COLOR，4 级复用 DANGER_COLOR）
    public static final Color STAR_ORANGE   = new Color(255, 152, 0);    // 3 星
    public static final Color STAR_DEEP_RED = new Color(183, 28, 28);    // 5 星
    public static final Color STAR_DARK_RED = new Color(120, 0, 0);      // 6 星

    // ===================== 背景色层级 =====================
    public static final Color APP_BACKGROUND  = new Color(245, 245, 245); // 页面背景 #F5F5F5
    public static final Color CARD_BG         = Color.WHITE;              // 卡片背景
    public static final Color SECTION_BG      = new Color(250, 250, 250); // 区域背景 #FAFAFA
    public static final Color PAGE_BG         = APP_BACKGROUND;            // 页签页面底色（与窗口外框一致的灰）
    public static final Color HOVER_BG        = new Color(245, 245, 245); // 行/项悬停背景

    // ===================== 文字色层级（Ant Design 文字透明度体系） =====================
    public static final Color TEXT_PRIMARY      = new Color(20, 20, 20);    // 主文字 rgba(0,0,0,0.88)
    public static final Color TEXT_SECONDARY    = new Color(89, 89, 89);    // 次要文字 rgba(0,0,0,0.65)
    public static final Color TEXT_PLACEHOLDER  = new Color(140, 140, 140); // 占位/辅助 rgba(0,0,0,0.45)
    public static final Color TEXT_DISABLED     = new Color(191, 191, 191); // 禁用 rgba(0,0,0,0.25)
    public static final Color TEXT_ON_PRIMARY   = Color.WHITE;              // 蓝底上的文字

    // ===================== 边框 / 分割线 =====================
    public static final Color BORDER_COLOR  = new Color(217, 217, 217); // 默认描边 #D9D9D9
    public static final Color BORDER_LIGHT  = new Color(240, 240, 240); // 浅描边/分割线 #F0F0F0
    public static final Color DIVIDER_COLOR = BORDER_LIGHT;

    // ===================== 表格样式（Ant 风格：浅灰表头、斑马纹、蓝色选中） =====================
    public static final Color TABLE_HEADER_BG    = new Color(250, 250, 250); // 表头底 #FAFAFA
    public static final Color TABLE_HEADER_FG    = new Color(31, 31, 31);    // 表头字
    public static final Color TABLE_ROW_ALT_BG   = new Color(252, 252, 252); // 斑马纹（极淡）
    public static final Color TABLE_HOVER_BG     = new Color(245, 250, 255); // 行悬停（淡蓝）
    public static final Color TABLE_SELECTED_BG  = PRIMARY_LIGHT;
    public static final Color TABLE_GRID_COLOR   = BORDER_LIGHT;

    // ===================== 阴影（供自定义阴影边框使用） =====================
    public static final Color SHADOW_COLOR = new Color(0, 0, 0, 18);

    // ===================== 圆角（扁平化圆角体系） =====================
    // 使用约定：RADIUS_MD 只给「卡片类」（统计卡 / 信息卡 / 面板卡片）使用；
    // 标题条、筛选条、按钮、输入框等小组件用 RADIUS_SM；
    // 表格、列表等整宽直角的容器一律不套圆角（用直边描边或留白分界）。
    public static final int RADIUS_XS = 2;
    public static final int RADIUS_SM = 6;   // 按钮 / 输入框 / 标题条 / 筛选条
    public static final int RADIUS_MD = 8;   // 卡片专用（面板 / 统计卡 / 信息卡）
    public static final int RADIUS_LG = 12;  // 大卡片 / 弹窗
    public static final int RADIUS_XL = 16;  // 大容器

    // ===================== 间距（宽松留白体系） =====================
    public static final int SPACING_XS = 4;
    public static final int SPACING_SM = 8;
    public static final int SPACING_MD = 16;
    public static final int SPACING_LG = 20;
    public static final int SPACING_XL = 28;

    // ===================== 字体层级 =====================
    // 字号阶梯（唯一来源）：11 / 12 / 13 / 14 / 16 / 18 / 20 / 22 / 28。
    // 业务代码统一引用下列常量，禁止再 new Font(...) 写死字号；
    // 需要斜体等变体时用常量.deriveFont(Font.ITALIC) 派生，保持字体族与字号一致。
    public static final Font CHINESE_FONT = getChineseFont();
    public static final Font CAPTION_FONT  = new Font(CHINESE_FONT.getName(), Font.PLAIN, 11);  // 辅助说明
    public static final Font SMALL_FONT    = new Font(CHINESE_FONT.getName(), Font.PLAIN, 12);  // 表格正文
    public static final Font SMALL_BOLD_FONT = new Font(CHINESE_FONT.getName(), Font.BOLD, 12); // 表格/标签强调
    public static final Font LABEL_FONT    = new Font(CHINESE_FONT.getName(), Font.PLAIN, 13);  // 常规文字
    public static final Font BODY_BOLD_FONT = new Font(CHINESE_FONT.getName(), Font.BOLD, 13);
    public static final Font LARGE_FONT    = new Font(CHINESE_FONT.getName(), Font.PLAIN, 14);  // 大号正文 / 页签
    public static final Font SUBTITLE_FONT = new Font(CHINESE_FONT.getName(), Font.BOLD, 14);  // 卡片标题
    public static final Font TITLE_FONT    = new Font(CHINESE_FONT.getName(), Font.BOLD, 16);  // 区块标题
    public static final Font PAGE_TITLE_FONT = new Font(CHINESE_FONT.getName(), Font.BOLD, 18);// 页面标题
    public static final Font VALUE_SM_FONT = new Font(CHINESE_FONT.getName(), Font.BOLD, 20);  // 中号指标数字
    public static final Font VALUE_FONT    = new Font(CHINESE_FONT.getName(), Font.BOLD, 22);  // 统计大数字
    public static final Font DISPLAY_FONT  = new Font(CHINESE_FONT.getName(), Font.BOLD, 28);  // 概览超大数字

    private static Font getChineseFont() {
        String[] fontNames = {"微软雅黑", "Microsoft YaHei UI", "SimHei", "PingFang SC", "Hiragino Sans GB"};
        for (String fontName : fontNames) {
            Font font = new Font(fontName, Font.PLAIN, 12);
            if (font.canDisplay('中')) {
                return font;
            }
        }
        return new Font("Dialog", Font.PLAIN, 12);
    }

    // ===================== 工厂方法 =====================

    /**
     * 统一卡片边框：无边框 + 内边距，靠背景色差分层（白色卡片 vs SECTION_BG 页面）
     */
    public static Border createCardBorder() {
        return BorderFactory.createEmptyBorder(SPACING_LG, SPACING_LG, SPACING_LG, SPACING_LG);
    }

    /**
     * 统一卡片边框（自定义内边距）
     */
    public static Border createCardBorder(int paddingY, int paddingX) {
        return BorderFactory.createEmptyBorder(paddingY, paddingX, paddingY, paddingX);
    }

    /**
     * 统一卡片标题栏：蓝色装饰条 + 标题文字
     * 返回一个 JPanel，可直接 add 到卡片北部
     */
    public static JPanel createCardHeader(String title) {
        JPanel header = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
        header.setOpaque(false);
        header.setBorder(BorderFactory.createEmptyBorder(0, 0, SPACING_SM, 0));

        // 蓝色装饰条
        JLabel decorator = new JLabel("  ");
        decorator.setOpaque(true);
        decorator.setBackground(PRIMARY_COLOR);
        decorator.setPreferredSize(new Dimension(3, 14));
        header.add(decorator);

        // 标题文字
        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(SUBTITLE_FONT);
        titleLabel.setForeground(TEXT_PRIMARY);
        titleLabel.setBorder(BorderFactory.createEmptyBorder(0, SPACING_SM, 0, 0));
        header.add(titleLabel);

        return header;
    }

    // ===================== 语义颜色查询 =====================

    public static Color getSeverityColor(int severity) {
        switch (severity) {
            case 5: return DANGER_COLOR;
            case 4: return new Color(255, 120, 63);
            case 3: return WARNING_COLOR;
            case 2: return SUCCESS_COLOR;
            default: return TEXT_PRIMARY;
        }
    }

    public static Color getRiskLevelColor(String level) {
        if (level == null) return APP_BACKGROUND;
        if (level.contains("极高") || level.contains("CRITICAL") || level.contains("SEVERE")) {
            return DANGER_COLOR;
        } else if (level.contains("高") || level.contains("HIGH")) {
            return new Color(255, 120, 63);
        } else if (level.contains("中") || level.contains("MEDIUM")) {
            return WARNING_COLOR;
        } else {
            return SUCCESS_COLOR;
        }
    }
}
