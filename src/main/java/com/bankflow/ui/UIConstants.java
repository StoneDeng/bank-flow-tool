package com.bankflow.ui;

import java.awt.Color;
import java.awt.Font;

import javax.swing.BorderFactory;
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
    // 状态色统一按「深字浅底」：这三个值只用于文字/图标/描边，不再作正文浅色
    public static final Color SUCCESS_COLOR   = new Color(46, 125, 50);   // 成功绿文字 #2E7D32（白底 5.13:1）
    public static final Color WARNING_COLOR   = new Color(161, 98, 7);    // 警告橙文字 #A16207（白底 4.92:1）
    public static final Color DANGER_COLOR    = new Color(198, 40, 40);   // 危险红唯一值 #C62828（白底 5.62:1）
    public static final Color DANGER_HOVER    = new Color(180, 35, 24);   // 危险红悬停 #B42318
    public static final Color INFO_COLOR      = new Color(22, 119, 255);

    // ===================== 语义色：风险等级（履历时间轴 / 异常标注） =====================
    public static final Color RISK_LOW_FG    = new Color(91, 112, 131);   // 低风险文字
    public static final Color RISK_LOW_BG    = new Color(238, 242, 246);  // 低风险底色
    public static final Color RISK_MID_FG    = WARNING_COLOR;            // 中风险文字（与警告橙同色阶）
    public static final Color RISK_MID_BG    = new Color(255, 248, 225);  // 中风险底色
    public static final Color RISK_HIGH_FG   = new Color(194, 65, 12);    // 高风险文字 #C2410C（白底 5.18:1，独立于危险红）
    public static final Color RISK_HIGH_BG   = new Color(255, 240, 232);  // 高风险底色
    public static final Color RISK_SEVERE_FG = DANGER_COLOR;             // 极高风险文字（收敛到危险红）
    public static final Color RISK_SEVERE_BG = new Color(253, 236, 236);  // 极高风险底色
    public static final Color RISK_ORANGE    = new Color(255, 120, 63);   // 4 级严重 / 高风险橙红（原散在 getSeverityColor/getRiskLevelColor 内联）

    // ===================== 语义色：现金 / 资金方向 =====================
    public static final Color CASH_FG      = new Color(114, 46, 209);    // 现金标记文字
    public static final Color CASH_BG      = new Color(243, 232, 255);   // 现金标记底色
    public static final Color MONEY_IN_FG  = SUCCESS_COLOR;              // 流入文字（与成功绿同色阶）
    public static final Color MONEY_IN_BG  = new Color(232, 245, 233);   // 流入底色（浅绿）
    public static final Color MONEY_OUT_FG = DANGER_COLOR;               // 流出文字（收敛到危险红）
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
    public static final Color PROFILE_RED_FG    = DANGER_COLOR;            // 收敛到危险红
    public static final Color PROFILE_RED_BG    = new Color(255, 242, 240);
    public static final Color PROFILE_ORANGE_FG = new Color(250, 140, 22);
    public static final Color PROFILE_ORANGE_BG = new Color(255, 247, 230);
    public static final Color PROFILE_PURPLE_BG = new Color(249, 240, 255);  // 字色复用 TAG_PURPLE_FG
    public static final Color PROFILE_BLUE_FG   = new Color(25, 118, 210);
    public static final Color PROFILE_BLUE_BG   = new Color(230, 244, 255);
    public static final Color PROFILE_GREEN_FG  = SUCCESS_COLOR;          // 收敛到成功绿
    public static final Color PROFILE_GREEN_BG  = new Color(246, 255, 237);

    // 关联强度星级（1~2 级复用 TEXT_PLACEHOLDER / WARNING_COLOR，4 级复用 DANGER_COLOR）
    public static final Color STAR_ORANGE   = new Color(255, 152, 0);    // 3 星
    public static final Color STAR_DEEP_RED = new Color(183, 28, 28);    // 5 星
    public static final Color STAR_DARK_RED = new Color(120, 0, 0);      // 6 星

    // ===================== 语义色：高亮 / 命中 / 核查标注（汇总流水、碰撞分析） =====================
    public static final Color HIGHLIGHT_PENETRATE_BG = new Color(255, 235, 156); // 穿透高亮（汇总流水）
    public static final Color HIGHLIGHT_SEARCH_BG    = new Color(187, 222, 251); // 条件搜索高亮 #BBDEFB
    public static final Color HIGHLIGHT_LATEST_BG    = new Color(255, 215, 64);  // 最新追踪步骤（金黄）
    public static final Color DANGER_BG              = new Color(255, 235, 238); // 浅红底 #FFEBEE：异常高/极高行底、重点标注、单项转账标记
    public static final Color ANOMALY_LOW_BG         = new Color(255, 253, 231); // 低风险行底 #FFFDE7
    public static final Color COLLISION_HIT_BG       = new Color(253, 236, 234); // 碰撞命中行底
    public static final Color COLLISION_HIT_BORDER   = new Color(255, 205, 210); // 命中卡片描边
    public static final Color DIVIDER_DARK           = new Color(200, 200, 200); // 自绘分割线（比 BORDER_COLOR 深）

    // ===================== 语义色：关系类型 / 统计卡片配色 =====================
    public static final Color RELATION_ORANGE  = new Color(255, 112, 67);  // 关系类型-深橙
    public static final Color RELATION_PINK    = new Color(233, 30, 99);   // 关系类型-粉（兼重要标记字色）
    public static final Color RELATION_TEAL    = new Color(0, 150, 136);   // 关系类型-青
    public static final Color RELATION_MARK_BG = new Color(255, 236, 240); // 重要标记行底
    public static final Color RELATION_ROW_BG  = new Color(0xFD, 0xEC, 0xEA); // 亲密行整行浅粉底 #FDECEA
    public static final Color RELATION_PINK_BG     = new Color(252, 228, 236); // 亲密关系提示框底 #FCE4EC
    public static final Color RELATION_PINK_BORDER = new Color(244, 143, 177); // 亲密关系提示框描边 #F48FB1
    public static final Color RELATION_PINK_DEEP   = new Color(194, 24, 91);   // 亲密关系标题字 #C2185B
    public static final Color RELATION_PINK_TEXT   = new Color(136, 14, 79);   // 亲密关系明细字 #880E4F
    public static final Color RELATION_AMBER_BORDER = new Color(255, 224, 130); // 专家提示框描边 #FFE082
    public static final Color STAT_BLUE        = new Color(33, 150, 243);  // 房产统计卡
    public static final Color WITHDRAW_COLOR   = new Color(134, 100, 180); // 取现异常统计紫
    public static final Color WARNING_DARK     = WARNING_COLOR;            // 深色警告文字（收敛到警告橙）

    // ===================== 语义色：内联 HTML（键值对 / 提示卡） =====================
    public static final Color HTML_KV_KEY_FG  = new Color(0x88, 0x88, 0x88); // 键值对键名灰
    public static final Color HTML_VALUE_FG   = new Color(0x33, 0x33, 0x33); // 键值对/提示卡正文深灰
    public static final Color HTML_LABEL_FG   = new Color(0x66, 0x66, 0x66); // 提示卡字段名灰
    public static final Color HTML_DIVIDER    = new Color(0xDD, 0xDD, 0xDD); // 提示卡区块分割线
    public static final Color WARNING_ICON_FG = new Color(0xF5, 0x7F, 0x17); // 警示图标橙

    // ===================== 语义色：资金链路提示卡 =====================
    public static final Color FLOW_LOOP_FG      = new Color(0xD3, 0x2F, 0x2F); // 循环回流警示红
    public static final Color FLOW_BACKFLOW_FG  = new Color(0xF5, 0x7C, 0x00); // 疑似回流警示橙
    public static final Color FLOW_RISK_BORDER  = new Color(0xFF, 0xE0, 0xB2); // 风险原因卡描边
    public static final Color FLOW_BREAK_BG     = new Color(0xFD, 0xEC, 0xEA); // 断链提示卡浅红底
    public static final Color FLOW_BREAK_BORDER = new Color(0xF5, 0xC6, 0xCB); // 断链提示卡描边

    // ===================== 语义色：账户/履历状态（Element 色板） =====================
    public static final Color STATE_GOOD_FG = new Color(0x67, 0xC2, 0x3A); // 正常 / 低风险
    public static final Color STATE_WARN_FG = new Color(0xE6, 0xA2, 0x3C); // 异常 / 中风险
    public static final Color STATE_BAD_FG  = new Color(0xF5, 0x6C, 0x6C); // 高风险
    public static final Color COLLISION_ARROW_FG = new Color(0xFA, 0x8C, 0x16); // 碰撞路径箭头橙

    // ===================== 背景色层级 =====================
    public static final Color APP_BACKGROUND  = new Color(245, 245, 245); // 页面背景 #F5F5F5
    public static final Color CARD_BG         = Color.WHITE;              // 卡片背景
    public static final Color SECTION_BG      = new Color(250, 250, 250); // 区域背景 #FAFAFA
    public static final Color PAGE_BG         = APP_BACKGROUND;            // 页签页面底色（与窗口外框一致的灰）
    public static final Color HOVER_BG        = new Color(245, 245, 245); // 行/项悬停背景

    // ===================== 文字色层级（Ant Design 文字透明度体系） =====================
    public static final Color TEXT_PRIMARY      = new Color(20, 20, 20);    // 主文字 rgba(0,0,0,0.88)
    public static final Color TEXT_SECONDARY    = new Color(89, 89, 89);    // 次要文字 rgba(0,0,0,0.65)
    public static final Color TEXT_PLACEHOLDER  = new Color(108, 108, 108); // 占位/辅助 #6C6C6C（对白底 4.6:1，满足 WCAG AA）
    public static final Color TEXT_DISABLED     = new Color(191, 191, 191); // 禁用 rgba(0,0,0,0.25)
    public static final Color TEXT_ON_PRIMARY   = Color.WHITE;              // 蓝底上的文字

    // ===================== 边框 / 分割线 =====================
    public static final Color BORDER_COLOR  = new Color(217, 217, 217); // 默认描边 #D9D9D9
    public static final Color BORDER_LIGHT  = new Color(240, 240, 240); // 浅描边/分割线 #F0F0F0
    public static final Color DIVIDER_COLOR = BORDER_LIGHT;

    // 核查标注状态底色（值复用现有色板，按语义独立命名）
    public static final Color ANNOTATION_VERIFIED_BG  = MONEY_IN_BG;   // 已核实（浅绿）
    public static final Color ANNOTATION_ATTENTION_BG = TAG_ORANGE_BG; // 关注（浅橙）
    public static final Color ANNOTATION_KEY_BG       = DANGER_BG;     // 重点（浅红）
    public static final Color ANNOTATION_EXCLUDED_BG  = BORDER_LIGHT;  // 排除（浅灰）

    // 关联人详情弹窗设计令牌（原 RelatedPersonAnalysisTab 内 DT_* 私有常量，值保持不变）
    public static final Color DETAIL_TEXT_FG    = new Color(0x1F, 0x23, 0x29); // 详情主文字
    public static final Color DETAIL_WEAK_FG    = new Color(0x8F, 0x95, 0x9E); // 详情次要文字
    public static final Color DETAIL_FAINT_FG   = new Color(0xB7, 0xBC, 0xC4); // 详情弱化/空态文字
    public static final Color DETAIL_BORDER     = new Color(0xEE, 0xF0, 0xF3); // 详情卡片描边
    public static final Color DETAIL_FILL_BG    = new Color(0xFA, 0xFB, 0xFC); // 详情备注/信息区浅色填充底
    public static final Color DETAIL_INFO_BG    = new Color(0xEA, 0xF2, 0xFF); // 详情信息标签浅蓝底
    public static final Color DETAIL_DANGER_BG  = new Color(0xFF, 0xF1, 0xF0); // 详情风险标签浅红底
    public static final Color DETAIL_DANGER_FG  = DANGER_COLOR;               // 详情风险文字（收敛到危险红）
    public static final Color DETAIL_ACCENT_DOT = new Color(0x91, 0xC4, 0xFF); // 详情时间轴/点缀圆点

    // ===================== 表格样式（Ant 风格：浅灰表头、斑马纹、蓝色选中） =====================
    public static final Color TABLE_HEADER_BG    = new Color(250, 250, 250); // 表头底 #FAFAFA
    public static final Color TABLE_HEADER_FG    = new Color(31, 31, 31);    // 表头字
    public static final Color TABLE_ROW_ALT_BG   = new Color(252, 252, 252); // 斑马纹（极淡）
    public static final Color TABLE_HOVER_BG     = new Color(245, 250, 255); // 行悬停（淡蓝）
    public static final Color TABLE_SELECTED_BG  = PRIMARY_LIGHT;
    public static final Color TABLE_GRID_COLOR   = BORDER_LIGHT;

    // ===================== 阴影（供自定义阴影边框使用） =====================
    public static final Color SHADOW_COLOR = new Color(0, 0, 0, 18);

    // ===================== 标题装饰条 =====================
    /** 标题前竖条宽（px），全工程统一 */
    public static final int SECTION_BAR_W = 3;
    /** 标题前竖条高（px），全工程统一 */
    public static final int SECTION_BAR_H = 14;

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

    // ===================== 表格专用字号（与标签/按钮令牌解耦） =====================
    // 表格字号单独成套：以后只调表格字号时，不会连带改掉标签、按钮、复选框、文本域、JList 的字号。
    // 表内单元格字号一律引用下列三个常量，禁止再写 13f / LABEL_FONT / BODY_BOLD_FONT。
    public static final Font TABLE_BODY_FONT   = new Font(CHINESE_FONT.getName(), Font.PLAIN, 13); // 表格正文
    public static final Font TABLE_HEADER_FONT = new Font(CHINESE_FONT.getName(), Font.BOLD, 13);  // 表格表头（浅灰底）
    public static final Font TABLE_BOLD_FONT   = new Font(CHINESE_FONT.getName(), Font.BOLD, 13);  // 表格正文加粗（金额/方向/风险等级列）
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

    // ===================== 行高（基于字体动态计算，适配高 DPI / 系统缩放） =====================
    /**
     * 按字体度量计算行高：字高 + 上下留白，避免写死像素在高 DPI 下文字被裁。
     */
    public static int computeRowHeight(Font font) {
        return computeRowHeight(font, 14);
    }

    /** 按字体度量计算行高（自定义上下留白） */
    public static int computeRowHeight(Font font, int verticalPadding) {
        javax.swing.JLabel probe = new javax.swing.JLabel();
        java.awt.FontMetrics fm = probe.getFontMetrics(font);
        return Math.max(fm.getHeight() + verticalPadding, 26);
    }

    public static final int TABLE_ROW_HEIGHT    = computeRowHeight(TABLE_BODY_FONT);
    public static final int TABLE_HEADER_HEIGHT = 36;   // 全工程唯一表头高度，不再按 DPI 计算
    public static final int LIST_CELL_HEIGHT    = computeRowHeight(LABEL_FONT);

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

    // ===================== 语义颜色查询 =====================

    public static Color getSeverityColor(int severity) {
        switch (severity) {
            case 5: return DANGER_COLOR;
            case 4: return RISK_ORANGE;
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
            return RISK_ORANGE;
        } else if (level.contains("中") || level.contains("MEDIUM")) {
            return WARNING_COLOR;
        } else {
            return SUCCESS_COLOR;
        }
    }
}
