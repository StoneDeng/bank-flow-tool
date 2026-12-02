package com.bankflow.ui.visualization;

import com.bankflow.analysis.CollisionAnalyzer.CollisionResult;
import com.bankflow.analysis.IncomeGapAnalyzer;
import com.bankflow.analysis.TransactionCategoryAnalyzer;
import com.bankflow.model.IncomeExpenseResult.CounterpartyStats;
import com.bankflow.model.CompanyRegistration;
import com.bankflow.model.CounterpartyRelation;
import com.bankflow.model.PersonInfo;
import com.bankflow.model.RelationshipInfo;
import com.bankflow.model.TransactionRecord;
import com.bankflow.risk.concern.ConcernItem;
import com.bankflow.risk.concern.ConcernLevel;
import com.bankflow.risk.concern.ConcernResult;
import com.bankflow.risk.concern.ConcernStatus;
import com.bankflow.risk.concern.EvidenceRef;
import com.bankflow.risk.concern.MetricValue;
import com.bankflow.ui.UIConstants;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.border.TitledBorder;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.JTableHeader;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import java.io.File;
import java.io.FileOutputStream;

import static com.bankflow.ui.visualization.TabUIHelper.*;

/**
 * 综合概览页签 - 30秒快速研判面板
 * 第1行：风险关注摘要 + 总流入 + 总流出（3列）
 * 第2行：分析主体信息（全宽）
 * 第3行：关键发现 | 个人资产情况（2列）
 */
public class OverviewTab extends JPanel {

    /** 风险卡入口文案与配色：中性灰蓝，不与主题蓝、等级橙抢重心 */
    private static final String RISK_ENTRY_TEXT = "查看依据 ›";
    private static final Color RISK_ENTRY_COLOR = new Color(0x5C, 0x6B, 0x7D);
    private static final Color RISK_ENTRY_HOVER_COLOR = new Color(0x33, 0x3D, 0x4A);
    /** 「待核实」大类的五个子类（与交易类型统计的子类口径一致） */
    private static final String[] PENDING_SUBS = {
            TransactionCategoryAnalyzer.SUB_CASH,
            TransactionCategoryAnalyzer.SUB_BANK_INTERNAL,
            TransactionCategoryAnalyzer.SUB_ACCOUNT,
            TransactionCategoryAnalyzer.SUB_MISSING_PARTY,
            TransactionCategoryAnalyzer.SUB_UNKNOWN
    };
    /** 企业概览金额统一万元两位小数 */
    private static final DecimalFormat WAN_FMT = new DecimalFormat("#,##0.00");

    // 风险关注
    private JLabel riskLevelLabel;
    private JLabel riskSummaryLabel;
    private JLabel riskExplainLink;
    private ConcernResult storedConcernResult;
    private EvidenceHandler evidenceHandler;
    /** 收支缺口审计结果（与「收支缺口」页签同源），弹窗与卡片小字只读此结果 */

    // 收支
    private JLabel totalIncomeLabel;
    private JLabel totalIncomeFlowLabel;
    private JLabel totalExpenseLabel;
    private JLabel totalExpenseFlowLabel;
    /** 分析层唯一结果：对划、理财、保险、五桶拆分都从这里取，界面不再现算 */
    private IncomeGapAnalyzer.Result storedGap;
    /** 交易类型分类结果：收支缺口结论按六类净额口径展示（与「收支缺口」页签同源） */
    private com.bankflow.analysis.TransactionCategoryAnalyzer.Summary storedCategorySummary;

    // 面板
    private JPanel findingsPanel;
    private JPanel targetPersonPanel;
    private JPanel familyAssetPanel;
    private JLabel familyCardTitle;

    // 数据缓存
    private Map<String, CounterpartyStats> incomeStatsMap;
    private Map<String, CounterpartyStats> expenseStatsMap;
    private BigDecimal storedTotalIncome = BigDecimal.ZERO;
    private BigDecimal storedTotalExpense = BigDecimal.ZERO;
    private CollisionResult collisionResult;
    private Map<String, CompanyRegistration> companyRegistrationMap = new LinkedHashMap<>(); // 企业登记信息（key=清洗后企业名）
    private List<RelationshipInfo> multiSourceRelationships;
    private Map<String, PersonInfo> allPersonsMap;

    // 企业版综合概览：个人版保持原布局，仅企业主体切到三段式页面
    private JPanel overviewHost;
    private CardLayout overviewCards;
    private JPanel enterprisePage;
    private Boolean subjectOrganization;
    private List<TransactionRecord> subjectTransactions = Collections.emptyList();
    private CompanyOperationMetrics enterpriseMetrics;
    private SwingWorker<CompanyOperationMetrics, Void> enterpriseMetricsWorker;
    private int enterpriseMetricsGeneration;
    /** 明细弹窗行 → 汇总流水穿透：由 VisualizationPanel 注入，按原始行号定位 */
    private FlowPenetrationHandler flowPenetrationHandler;

    // 颜色方案已统一到 UIConstants

    public OverviewTab() {
        setLayout(new BorderLayout(0, 10));
        // 下边距为 0：左侧「分析主体」卡片贴到分栏底部，概览最后一行也要贴同一基线
        // 左右边距 0：内容卡片直接贴到面板左右边缘
        setBorder(new EmptyBorder(8, 0, 0, 0));
        setBackground(UIConstants.PAGE_BG);
        initUI();
    }

    private void initUI() {
        // 内容区域（标题栏和导出按钮已移除，节省空间）

        // ===== 第1行：风险评估 + 总流入 + 总流出 =====
        JPanel topRow = new JPanel(new GridLayout(1, 3, 10, 0));
        topRow.setBackground(UIConstants.PAGE_BG);
        topRow.add(createRiskCard());
        topRow.add(createFlowCard("总流入", true));
        topRow.add(createFlowCard("总流出", false));

        // ===== 中间内容区 =====
        // 竖向余量统一给「分析主体信息」卡吸收：末行（关键发现 / 个人资产）保持按内容取高，
        // 因此其下边框与左栏「分析主体」卡片落在同一条底部基线上。
        // 高度不足时整页滚动：末行高度固定，不能让信息卡被裁切。
        JPanel contentPanel = new OverviewContentPanel(new GridBagLayout());
        contentPanel.setBackground(UIConstants.PAGE_BG);

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.weightx = 1.0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.insets = new Insets(0, 0, 10, 0);

        gbc.gridy = 0;
        contentPanel.add(topRow, gbc);

        // 第2行：目标人员信息（唯一参与纵向分配的行）
        gbc.gridy = 1;
        gbc.weighty = 1.0;
        gbc.fill = GridBagConstraints.BOTH;
        gbc.insets = new Insets(0, 0, 10, 0);
        contentPanel.add(createTargetPersonCard(), gbc);

        // 第3行：关键发现 + 个人资产
        gbc.gridy = 2;
        gbc.weighty = 0.0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.insets = new Insets(0, 0, 0, 0);
        JPanel bottomRow = new JPanel(new GridLayout(1, 2, 10, 0));
        bottomRow.setBackground(UIConstants.PAGE_BG);
        bottomRow.add(createFindingsCard());
        bottomRow.add(createFamilyCard());
        contentPanel.add(bottomRow, gbc);

        JScrollPane pageScroll = new JScrollPane(contentPanel);
        pageScroll.setBorder(null);
        pageScroll.setOpaque(false);
        pageScroll.getViewport().setOpaque(false);
        pageScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        pageScroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        pageScroll.getVerticalScrollBar().setUnitIncrement(16);

        // 企业版高度分配：第一排复用个人版 KPI 高度，第二排企业身份卡吸收剩余高度，
        // 第三排四张经营指标卡按内容取高；总高不足时整页滚动，不压缩身份卡文字。
        enterprisePage = new JPanel(new GridBagLayout()) {
            @Override
            public Dimension getPreferredSize() {
                Dimension size = super.getPreferredSize();
                if (getParent() instanceof JViewport) {
                    size.width = getParent().getWidth();
                    size.height = Math.max(size.height, getParent().getHeight());
                }
                return size;
            }
        };
        enterprisePage.setBackground(UIConstants.PAGE_BG);
        JScrollPane enterpriseScroll = new JScrollPane(enterprisePage);
        enterpriseScroll.setBorder(null);
        enterpriseScroll.setOpaque(false);
        enterpriseScroll.getViewport().setOpaque(false);
        enterpriseScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        enterpriseScroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        enterpriseScroll.getVerticalScrollBar().setUnitIncrement(16);

        overviewCards = new CardLayout();
        overviewHost = new JPanel(overviewCards);
        overviewHost.setBackground(UIConstants.PAGE_BG);
        overviewHost.add(pageScroll, "personal");
        overviewHost.add(enterpriseScroll, "enterprise");
        add(overviewHost, BorderLayout.CENTER);
    }

    /**
     * 概览内容容器：视口高度富余时撑满视口（余量交给分析主体信息卡，末行贴左栏底部），
     * 视口高度不足时按内容首选高度展示并整页滚动，避免信息卡被裁切。
     */
    private static class OverviewContentPanel extends JPanel implements Scrollable {
        OverviewContentPanel(LayoutManager layout) {
            super(layout);
        }

        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }

        @Override public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 16;
        }

        @Override public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return Math.max(16, visibleRect.height - 40);
        }

        @Override public boolean getScrollableTracksViewportWidth() { return true; }

        @Override public boolean getScrollableTracksViewportHeight() {
            Container parent = getParent();
            return parent instanceof JViewport && parent.getHeight() >= getPreferredSize().height;
        }
    }

    // ==================== 卡片创建 ====================

    /**
     * 创建现代化卡片容器（带阴影和圆角效果）
     */
    private JPanel createModernCard() {
        return createModernCard(16, 18);
    }

    /**
     * 创建现代化卡片容器（可自定义内边距）
     */
    private JPanel createModernCard(int paddingY, int paddingX) {
        return styleCard(new JPanel(), paddingY, paddingX);
    }

    /** 卡片底纹与边框（统一圆角浅边，飞书/Ant 风格） */
    private static JPanel styleCard(JPanel card, int paddingY, int paddingX) {
        card.setBackground(UIConstants.CARD_BG);
        card.setBorder(BorderFactory.createCompoundBorder(
            new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_LG),
            new EmptyBorder(paddingY, paddingX, paddingY, paddingX)
        ));
        return card;
    }

    /**
     * 创建卡片标题栏
     */
    private JPanel createCardHeader(String title) {
        JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        header.setBackground(UIConstants.CARD_BG);
        header.setBorder(new EmptyBorder(0, 0, 12, 0));
        
        // 标题左侧的装饰条
        JLabel decorator = new JLabel("  ");
        decorator.setOpaque(true);
        decorator.setBackground(UIConstants.PRIMARY_COLOR);
        decorator.setPreferredSize(new Dimension(UIConstants.SECTION_BAR_W, UIConstants.SECTION_BAR_H));
        header.add(decorator);
        
        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(SUBTITLE_FONT);
        titleLabel.setForeground(UIConstants.TEXT_PRIMARY);
        titleLabel.setBorder(new EmptyBorder(0, 8, 0, 0));
        header.add(titleLabel);
        
        return header;
    }

    private JPanel createRiskCard() {
        // 与「分析主体信息」「关键发现」等卡片使用同一内边距，保证标题距上/左的距离一致
        JPanel card = createModernCard();
        card.setLayout(new BorderLayout(0, 4));

        // 标题栏：右侧留出低权重入口，不再与分数挤在一行
        card.add(createRiskCardHeader(), BorderLayout.NORTH);

        JPanel contentPanel = new JPanel(new BorderLayout(0, 6));
        contentPanel.setBackground(UIConstants.CARD_BG);

        riskLevelLabel = new JLabel("未生成关注点");
        riskLevelLabel.setFont(TITLE_FONT);
        riskLevelLabel.setForeground(UIConstants.TEXT_SECONDARY);
        contentPanel.add(riskLevelLabel, BorderLayout.NORTH);

        riskSummaryLabel = new JLabel("重点 0 · 建议 0 · 无法判断 0");
        riskSummaryLabel.setFont(CAPTION_FONT);
        riskSummaryLabel.setForeground(UIConstants.TEXT_SECONDARY);
        contentPanel.add(riskSummaryLabel, BorderLayout.CENTER);

        card.add(contentPanel, BorderLayout.CENTER);

        installRiskCardInteraction(card);
        return card;
    }

    /**
     * 风险卡标题行：左侧与其它卡片一致，右侧放中性灰蓝的「查看依据」入口。
     * 入口不抢分数与等级的重心，也不与主题蓝混用。
     */
    private JPanel createRiskCardHeader() {
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(UIConstants.CARD_BG);
        header.setBorder(new EmptyBorder(0, 0, 12, 0));

        JPanel titleGroup = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        titleGroup.setBackground(UIConstants.CARD_BG);

        JLabel decorator = new JLabel("  ");
        decorator.setOpaque(true);
        decorator.setBackground(UIConstants.PRIMARY_COLOR);
        decorator.setPreferredSize(new Dimension(UIConstants.SECTION_BAR_W, UIConstants.SECTION_BAR_H));
        titleGroup.add(decorator);

        JLabel titleLabel = new JLabel("风险关注");
        titleLabel.setFont(SUBTITLE_FONT);
        titleLabel.setForeground(UIConstants.TEXT_PRIMARY);
        titleLabel.setBorder(new EmptyBorder(0, 8, 0, 0));
        titleGroup.add(titleLabel);
        header.add(titleGroup, BorderLayout.WEST);

        // 与两张资金卡同一创建路径：灰色 #5C6B7D、CAPTION_FONT、手型、同一悬停色
        riskExplainLink = createCardEntryLabel(RISK_ENTRY_TEXT, this::showRiskExplainDialog);
        riskExplainLink.setToolTipText("查看关注点依据");
        header.add(riskExplainLink, BorderLayout.EAST);
        return header;
    }

    /**
     * 风险卡整卡可点：手型光标 + 入口文字悬停变色（底色始终纯白），点击打开同一弹窗；
     * 卡片内若出现可交互控件则跳过，避免吞掉其自身操作；回车/空格同样可开。
     */
    private void installRiskCardInteraction(final JPanel card) {
        card.setFocusable(true);
        card.getAccessibleContext().setAccessibleName("风险关注，查看依据");

        MouseAdapter opener = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                card.requestFocusInWindow();
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 1) {
                    showRiskExplainDialog();
                }
            }
        };
        bindRiskCardOpen(card, opener);

        card.getInputMap(JComponent.WHEN_FOCUSED)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "open-risk-explain");
        card.getInputMap(JComponent.WHEN_FOCUSED)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), "open-risk-explain");
        card.getActionMap().put("open-risk-explain", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                showRiskExplainDialog();
            }
        });
    }

    /** 递归挂载整卡点击/悬停；入口自身与卡片内真实控件不重复挂载 */
    private void bindRiskCardOpen(Component c, MouseAdapter opener) {
        bindCardOpen(c, opener, riskExplainLink);
    }

    /** 整卡点击/悬停通用绑定：skip 为自带点击语义的入口，控件本身也不接管 */
    private void bindCardOpen(Component c, MouseAdapter opener, Component skip) {
        if (c != skip && !isCardInteractiveControl(c)) {
            c.addMouseListener(opener);
            c.setCursor(new Cursor(Cursor.HAND_CURSOR));
        }
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) bindCardOpen(child, opener, skip);
        }
    }

    /** 卡片内可能有自带交互语义的控件：不接管其鼠标事件 */
    private static boolean isCardInteractiveControl(Component c) {
        return c instanceof AbstractButton || c instanceof JComboBox
                || c instanceof JTextField || c instanceof JTextArea
                || c instanceof JTable || c instanceof JList
                || c instanceof JScrollBar || c instanceof JScrollPane;
    }

    public interface EvidenceHandler {
        void openEvidence(EvidenceRef evidence);
    }

    public void setEvidenceHandler(EvidenceHandler handler) {
        this.evidenceHandler = handler;
    }

    /** 企业概览明细弹窗的行穿透：subject=当前主体，counterparty 可空，sourceRows=原始明细行号 */
    public interface FlowPenetrationHandler {
        void open(String subject, String counterparty, java.util.Collection<Integer> sourceRows);
    }

    /** 企业概览明细弹窗行穿透入口 */
    public void setFlowPenetrationHandler(FlowPenetrationHandler handler) {
        this.flowPenetrationHandler = handler;
    }

    private JPanel createFlowCard(String title, boolean isIncome) {
        // 与「风险评估」及其他卡片同一内边距，标题距上/左保持一致
        JPanel card = createModernCard();
        card.setLayout(new BorderLayout(0, 4));

        // 标题栏：右端入口与风险评估卡「查看依据 ›」同一样式、同一水平位置
        JLabel entry = createCardEntryLabel(isIncome ? "钱从哪来 ›" : "钱去了哪 ›",
                () -> showFlowDetailDialog(isIncome));
        card.add(createCardHeaderWithEntry(title, entry), BorderLayout.NORTH);

        // 金额（与加入口径说明之前完全相同的单行结构，卡片高度不变）
        JLabel valueLabel = new JLabel("¥0");
        valueLabel.setFont(VALUE_SM_FONT);
        valueLabel.setForeground(isIncome ? UIConstants.SUCCESS_COLOR : UIConstants.DANGER_COLOR);
        card.add(valueLabel, BorderLayout.CENTER);

        // 底部提示
        JLabel flowLabel = new JLabel(" ");
        flowLabel.setFont(CAPTION_FONT);
        flowLabel.setForeground(UIConstants.TEXT_SECONDARY);
        card.add(flowLabel, BorderLayout.SOUTH);

        if (isIncome) {
            totalIncomeLabel = valueLabel;
            totalIncomeFlowLabel = flowLabel;
        } else {
            totalExpenseLabel = valueLabel;
            totalExpenseFlowLabel = flowLabel;
        }

        // 与风险评估卡一致：整卡任意位置可点，入口自身不重复绑定
        installFlowCardOpen(card, isIncome, entry);
        return card;
    }

    /** 卡片标题栏：左端标题装饰条 + 右端入口 */
    private JPanel createCardHeaderWithEntry(String title, JLabel entry) {
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(UIConstants.CARD_BG);
        header.setBorder(new EmptyBorder(0, 0, 12, 0));

        JPanel titleGroup = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        titleGroup.setBackground(UIConstants.CARD_BG);

        JLabel decorator = new JLabel("  ");
        decorator.setOpaque(true);
        decorator.setBackground(UIConstants.PRIMARY_COLOR);
        decorator.setPreferredSize(new Dimension(UIConstants.SECTION_BAR_W, UIConstants.SECTION_BAR_H));
        titleGroup.add(decorator);

        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(SUBTITLE_FONT);
        titleLabel.setForeground(UIConstants.TEXT_PRIMARY);
        titleLabel.setBorder(new EmptyBorder(0, 8, 0, 0));
        titleGroup.add(titleLabel);
        header.add(titleGroup, BorderLayout.WEST);
        header.add(entry, BorderLayout.EAST);
        return header;
    }

    /** 与风险评估卡「查看依据 ›」同一套字体、颜色、边距与悬停效果 */
    private JLabel createCardEntryLabel(String text, Runnable onClick) {
        JLabel entry = new JLabel(text);
        entry.setFont(CAPTION_FONT);
        entry.setForeground(RISK_ENTRY_COLOR);
        entry.setCursor(new Cursor(Cursor.HAND_CURSOR));
        entry.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) onClick.run();
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                entry.setForeground(RISK_ENTRY_HOVER_COLOR);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                entry.setForeground(RISK_ENTRY_COLOR);
            }
        });
        return entry;
    }

    /** 资金卡整卡可点：与风险评估卡同一交互，入口自身不重复挂载 */
    private void installFlowCardOpen(final JPanel card, final boolean income, Component skip) {
        MouseAdapter opener = new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 1) {
                    showFlowDetailDialog(income);
                }
            }
        };
        bindCardOpen(card, opener, skip);
    }

    private JPanel createFindingsCard() {
        JPanel card = createModernCard();
        card.setLayout(new BorderLayout(0, 12));

        // 标题栏
        card.add(createCardHeader("关键发现"), BorderLayout.NORTH);

        // 内容区（添加滚动支持）
        findingsPanel = new JPanel();
        findingsPanel.setLayout(new BoxLayout(findingsPanel, BoxLayout.Y_AXIS));
        findingsPanel.setBackground(UIConstants.CARD_BG);
        JLabel emptyHint = new JLabel("暂无分析数据");
        emptyHint.setFont(LABEL_FONT);
        emptyHint.setForeground(UIConstants.TEXT_SECONDARY);
        findingsPanel.add(emptyHint);

        JScrollPane scrollPane = new JScrollPane(findingsPanel);
        scrollPane.setBorder(null);
        // 固定高度：条目再多也只滚动，不把整张卡撑高
        scrollPane.setPreferredSize(new Dimension(100, 180));
        scrollPane.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scrollPane.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        scrollPane.getViewport().setBackground(UIConstants.CARD_BG);

        // 底部提示
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        footer.setBackground(UIConstants.CARD_BG);
        footer.setBorder(new EmptyBorder(8, 0, 0, 0));
        JLabel hint = new JLabel("详见「银行流水分析」页签");
        hint.setFont(CAPTION_FONT.deriveFont(Font.ITALIC));
        hint.setForeground(UIConstants.TEXT_SECONDARY);
        footer.add(hint);

        JPanel contentWrapper = new JPanel(new BorderLayout());
        contentWrapper.setBackground(UIConstants.CARD_BG);
        contentWrapper.add(scrollPane, BorderLayout.CENTER);
        contentWrapper.add(footer, BorderLayout.SOUTH);
        card.add(contentWrapper, BorderLayout.CENTER);

        return card;
    }

    private JPanel createTargetPersonCard() {
        // 竖向余量由本卡吸收：不再限制高度上限，卡片随窗口高度长高，把末行推到与左栏同底
        JPanel card = createModernCard();
        card.setLayout(new BorderLayout(0, 12));

        // 标题栏
        card.add(createCardHeader("分析主体信息"), BorderLayout.NORTH);

        // 内容区
        targetPersonPanel = new JPanel();
        targetPersonPanel.setLayout(new BoxLayout(targetPersonPanel, BoxLayout.Y_AXIS));
        targetPersonPanel.setBackground(UIConstants.CARD_BG);
        JLabel tpHint = new JLabel("请在左侧选择分析主体");
        tpHint.setFont(LABEL_FONT);
        tpHint.setForeground(UIConstants.TEXT_SECONDARY);
        targetPersonPanel.add(tpHint);
        card.add(targetPersonPanel, BorderLayout.CENTER);

        return card;
    }

    private JPanel createFamilyCard() {
        JPanel card = createModernCard();
        card.setLayout(new BorderLayout(0, 12));

        // 标题栏（持有标题引用：企业主体时切换为「法定代表人资产 · XXX」）
        JPanel header = createCardHeader("个人资产情况");
        familyCardTitle = (JLabel) header.getComponent(1);
        card.add(header, BorderLayout.NORTH);

        // 内容区
        familyAssetPanel = new JPanel(new BorderLayout());
        familyAssetPanel.setBackground(UIConstants.CARD_BG);
        JLabel faHint = new JLabel("暂无个人资产数据");
        faHint.setFont(LABEL_FONT);
        faHint.setForeground(UIConstants.TEXT_SECONDARY);
        familyAssetPanel.add(faHint);
        card.add(familyAssetPanel, BorderLayout.CENTER);

        // 底部提示
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        footer.setBackground(UIConstants.CARD_BG);
        footer.setBorder(new EmptyBorder(8, 0, 0, 0));
        JLabel hint = new JLabel("详见「人物画像分析」页签");
        hint.setFont(CAPTION_FONT.deriveFont(Font.ITALIC));
        hint.setForeground(UIConstants.TEXT_SECONDARY);
        footer.add(hint);
        card.add(footer, BorderLayout.SOUTH);

        return card;
    }

    // ==================== 公共更新方法 ====================

    public void updateOverview(
            BigDecimal totalIncome, BigDecimal totalExpense,
            int transactionCount, int largeAmountCount,
            int anomalyCount, int highRiskCount,
            double concentrationRate,
            ConcernResult concernResult,
            Map<String, Integer> anomalyTypeCountMap) {

        // 收支卡片统一读分类：totalIncome/totalExpense 已剔除本人互转（对划 + 同名本人划转），
        // 分类未就绪时回退到原始扫描值，保证卡片与「钱从哪来/去哪」同源
        this.storedTotalIncome = storedCategorySummary != null
                ? storedCategorySummary.totalIncome
                : (totalIncome != null ? totalIncome : BigDecimal.ZERO);
        this.storedTotalExpense = storedCategorySummary != null
                ? storedCategorySummary.totalExpense
                : (totalExpense != null ? totalExpense : BigDecimal.ZERO);

        updateRiskDashboard(concernResult);
        updateIncomeExpenseCards(storedTotalIncome, storedTotalExpense);
        generateKeyFindings(anomalyTypeCountMap);
        updateTargetPersonInfo();
    }

    public void setMultiSourceRelationships(List<RelationshipInfo> rels) {
        this.multiSourceRelationships = rels;
    }

    private Map<String, List<CounterpartyRelation>> counterpartyRels;
    private String targetPerson; // 当前选中的目标人员，用于过滤数据
    /** 主体名 → 已缩放的证件照。切换主体时信息卡会被重建多次，避免重复解码同一张照片 */
    private final Map<String, ImageIcon> photoIconCache = new ConcurrentHashMap<>();
    /** 正在后台解码的主体名，避免同一张照片被重复解码 */
    private final Set<String> decodingPhotos = ConcurrentHashMap.newKeySet();
    /** 解码失败（含无有效图像）的主体名，避免失败后反复重试 */
    private final Set<String> photoDecodeFailed = ConcurrentHashMap.newKeySet();
    /** 照片缓存代次：清空缓存时自增，用于作废仍在后台解码的旧任务结果 */
    private int photoCacheGeneration;

    public void setAllPersonsMap(Map<String, PersonInfo> personsMap) {
        // 全量人员信息换了一批（新案件/重新分析）：按人名缓存的照片必须失效，否则会串用上一案件的照片
        if (this.allPersonsMap != personsMap) {
            clearPhotoCache();
        }
        this.allPersonsMap = personsMap;
        updateTargetPersonInfo();
    }

    private void clearPhotoCache() {
        photoCacheGeneration++;
        photoIconCache.clear();
        decodingPhotos.clear();
        photoDecodeFailed.clear();
    }

    public void setCounterpartyRelations(Map<String, List<CounterpartyRelation>> relations) {
        this.counterpartyRels = relations;
    }

    public void setTargetPerson(String person) {
        if (!Objects.equals(this.targetPerson, person)) {
            invalidateEnterpriseMetrics();
        }
        this.targetPerson = person;
    }

    /** 分析主体是否为企业（与左侧主体树/企业页签的判定保持一致） */
    public void setSubjectOrganization(boolean organization) {
        if (this.subjectOrganization == null || this.subjectOrganization != organization) {
            this.subjectOrganization = organization;
            invalidateEnterpriseMetrics();
            updateTargetPersonInfo();
        }
    }

    /** 静默换型：只落标记，不触发刷新（由随后的统一渲染负责） */
    public void setSubjectOrganizationQuiet(boolean organization) {
        if (this.subjectOrganization == null || this.subjectOrganization != organization) {
            this.subjectOrganization = organization;
            invalidateEnterpriseMetrics();
        }
    }

    /** 当前主体的流水；企业概览的壳指数、刚性支出、对手方、留存率、等额进出都从这里算 */
    public void setSubjectTransactions(List<TransactionRecord> transactions) {
        List<TransactionRecord> next = transactions != null ? transactions : Collections.emptyList();
        if (this.subjectTransactions == next) return;
        this.subjectTransactions = next;
        invalidateEnterpriseMetrics();
        if (isCompanySubject()) updateTargetPersonInfo();
    }


    /** 企业登记信息（市场监管统一社会信用代码），企业主体的信息卡优先使用 */
    public void setCompanyRegistrations(Map<String, CompanyRegistration> map) {
        this.companyRegistrationMap = map != null ? map : new LinkedHashMap<>();
        if (isCompanySubject()) updateTargetPersonInfo();
    }

    public void clearOverview() {
        // 切换案件时清空照片缓存，避免新案件主体复用上一案件同名人物的照片
        clearPhotoCache();
        updateRiskDashboard(null);
        updateIncomeExpenseCards(BigDecimal.ZERO, BigDecimal.ZERO);
        incomeStatsMap = null;
        expenseStatsMap = null;
        collisionResult = null;
        multiSourceRelationships = null;
        storedTotalIncome = BigDecimal.ZERO;
        storedTotalExpense = BigDecimal.ZERO;
        storedGap = null;
        storedCategorySummary = null;
        subjectOrganization = null;
        subjectTransactions = Collections.emptyList();
        invalidateEnterpriseMetrics();
        showOverviewCard("personal");

        findingsPanel.removeAll();
        JLabel hint = new JLabel("暂无分析数据");
        hint.setFont(LABEL_FONT);
        hint.setForeground(UIConstants.TEXT_SECONDARY);
        findingsPanel.add(hint);

        resetPanel(targetPersonPanel, "暂无分析主体信息");
        resetPanel(familyAssetPanel, "暂无个人资产数据");
        if (familyCardTitle != null) familyCardTitle.setText("个人资产情况");

        findingsPanel.revalidate();
        targetPersonPanel.revalidate();
        familyAssetPanel.revalidate();
    }

    public void setCounterpartyStats(Map<String, CounterpartyStats> income, Map<String, CounterpartyStats> expense) {
        this.incomeStatsMap = income;
        this.expenseStatsMap = expense;
    }

    public void setCollisionResult(CollisionResult result) {
        this.collisionResult = result;
    }

    /**
     * 资产摘要卡。legalRepName 非空时切换为法定代表人口径（企业主体场景）：
     * 标题变为「法定代表人资产 · XXX」，数据为法人的房产/车辆/工资/理财。
     * legalRepInCase=false 表示法人不在案件数据中，仅显示提示。
     */
    public void updateFamilyAssetSummary(int propertyCount, BigDecimal totalArea, int vehicleCount,
                                         BigDecimal salaryAmount, BigDecimal investmentAmount, boolean hasInvestRecord,
                                         String legalRepName, boolean legalRepInCase) {
        if (familyCardTitle != null) {
            familyCardTitle.setText(legalRepName != null ? "法定代表人资产 · " + legalRepName : "个人资产情况");
        }
        familyAssetPanel.removeAll();
        if (legalRepName != null && !legalRepInCase) {
            JLabel hint = new JLabel("法定代表人 " + legalRepName + " 不在案件数据中，如需核查其资产请补充调证");
            hint.setFont(LABEL_FONT);
            hint.setForeground(UIConstants.TEXT_SECONDARY);
            hint.setHorizontalAlignment(SwingConstants.CENTER);
            familyAssetPanel.add(hint);
            familyAssetPanel.revalidate();
            familyAssetPanel.repaint();
            return;
        }
        boolean hasSalary = salaryAmount != null && salaryAmount.compareTo(BigDecimal.ZERO) > 0;
        boolean hasInvest = investmentAmount != null && investmentAmount.compareTo(BigDecimal.ZERO) > 0;
        if (propertyCount == 0 && vehicleCount == 0 && !hasSalary && !hasInvest && !hasInvestRecord) {
            JLabel hint = new JLabel(legalRepName != null ? "法定代表人暂无资产数据检出" : "暂无个人资产数据");
            hint.setFont(LABEL_FONT);
            hint.setForeground(UIConstants.TEXT_SECONDARY);
            hint.setHorizontalAlignment(SwingConstants.CENTER);
            familyAssetPanel.add(hint);
        } else {
            JPanel grid = new JPanel(new GridLayout(2, 2, 10, 10));
            grid.setBackground(UIConstants.CARD_BG);
            grid.setBorder(new EmptyBorder(4, 14, 10, 14));
            String propText = propertyCount + " 套";
            if (totalArea != null && totalArea.compareTo(BigDecimal.ZERO) > 0) {
                propText += " / " + String.format("%.0f m\u00B2", totalArea.doubleValue());
            }
            grid.add(createMiniStatCard("房产", propText, UIConstants.STAT_BLUE));
            grid.add(createMiniStatCard("车辆", vehicleCount + " 辆", UIConstants.STAR_ORANGE));
            String salaryText = hasSalary ? String.format("%.2f 万元", salaryAmount.doubleValue() / 10000.0) : "未检出";
            grid.add(createMiniStatCard("工资收入", salaryText, hasSalary ? UIConstants.DANGER_COLOR : UIConstants.TEXT_SECONDARY));
            String investText;
            Color investColor;
            if (hasInvest) {
                investText = String.format("%.2f 万元", investmentAmount.doubleValue() / 10000.0);
                investColor = UIConstants.SALARY_FG;
            } else if (hasInvestRecord) {
                investText = "已赎回";
                investColor = UIConstants.TEXT_SECONDARY;
            } else {
                investText = "未检出";
                investColor = UIConstants.TEXT_SECONDARY;
            }
            grid.add(createMiniStatCard("理财", investText, investColor));
            familyAssetPanel.add(grid, BorderLayout.CENTER);
        }
        familyAssetPanel.revalidate();
        familyAssetPanel.repaint();
    }

    public void refreshComponents() {
        revalidate();
        repaint();
    }

    // ==================== 内部更新方法 ====================

    private void updateRiskDashboard(ConcernResult result) {
        this.storedConcernResult = result;
        boolean available = result != null;
        riskExplainLink.setForeground(RISK_ENTRY_COLOR);
        riskExplainLink.setCursor(new Cursor(available ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
        riskExplainLink.setToolTipText(available ? "查看关注点依据" : "暂无关注点结果");
        if (!available) {
            riskLevelLabel.setText("未评估");
            riskLevelLabel.setForeground(UIConstants.TEXT_SECONDARY);
            riskSummaryLabel.setText("暂无关注点结果");
            return;
        }
        ConcernLevel level = result.getOverallLevel();
        if (level == ConcernLevel.NONE && result.getUnknownCount() > 0) {
            riskLevelLabel.setText("未见关注点");
            riskLevelLabel.setForeground(UIConstants.TEXT_SECONDARY);
            riskSummaryLabel.setText("当前数据下未见关注点 · " + result.getUnknownCount() + " 项无法判断");
            return;
        }
        riskLevelLabel.setText(level.getLabel());
        riskLevelLabel.setForeground(concernColor(level));
        riskSummaryLabel.setText("重点 " + result.getKeyCount() + " · 建议 " + result.getSuggestedCount()
                + " · 无法判断 " + result.getUnknownCount());
    }

    private static Color concernColor(ConcernLevel level) {
        if (level == ConcernLevel.KEY) return UIConstants.DANGER_COLOR;
        if (level == ConcernLevel.SUGGESTED) return UIConstants.WARNING_COLOR;
        return UIConstants.SUCCESS_COLOR;
    }

    private static final int CONCERN_LABEL_WIDTH = 120;
    private static final int CONCERN_STATUS_WIDTH = 96;
    private static final int CONCERN_TEXT_WIDTH = 690;

    private JPanel createConcernItemCard(ConcernItem item) {
        boolean expanded = item.getStatus() == ConcernStatus.HIT;
        JPanel card = new JPanel(new BorderLayout(0, 8)) {
            @Override
            public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        card.setBackground(UIConstants.CARD_BG);
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 3, 0, 0, concernColor(item.getLevel())),
                new EmptyBorder(12, 16, 12, 16)));

        JPanel head = new JPanel(new BorderLayout(12, 0));
        head.setOpaque(false);
        JLabel title = new JLabel(item.getId() + "  " + item.getName());
        title.setFont(BODY_BOLD_FONT);
        title.setForeground(UIConstants.TEXT_PRIMARY);
        head.add(title, BorderLayout.CENTER);

        Color statusColor = item.getStatus() == ConcernStatus.HIT
                ? concernColor(item.getLevel())
                : (item.getStatus() == ConcernStatus.UNKNOWN ? UIConstants.TEXT_SECONDARY : UIConstants.TEXT_PLACEHOLDER);
        JPanel rail = new JPanel(new BorderLayout(6, 0));
        rail.setOpaque(false);
        rail.setPreferredSize(new Dimension(CONCERN_STATUS_WIDTH, 24));
        rail.setMinimumSize(new Dimension(CONCERN_STATUS_WIDTH, 24));
        rail.setMaximumSize(new Dimension(CONCERN_STATUS_WIDTH, 24));
        JLabel pill = new StatusPill(item.getStatus().getLabel(), statusColor);
        pill.setToolTipText("数据状态：" + item.getDataStatus().getLabel());
        rail.add(pill, BorderLayout.CENTER);

        JButton toggle = new JButton(new ChevronIcon(expanded));
        toggle.setBorder(null);
        toggle.setContentAreaFilled(false);
        toggle.setFocusPainted(false);
        toggle.setCursor(new Cursor(Cursor.HAND_CURSOR));
        toggle.setPreferredSize(new Dimension(24, 24));
        toggle.setToolTipText(expanded ? "收起" : "展开");
        rail.add(toggle, BorderLayout.EAST);
        head.add(rail, BorderLayout.EAST);
        card.add(head, BorderLayout.NORTH);

        JPanel body = new JPanel(new GridBagLayout());
        body.setOpaque(false);
        int row = 0;
        for (MetricValue value : item.getActualValues()) {
            if (value.getNumericValue() != null) {
                addNumericMetricRow(body, row++, value);
            } else {
                String text = value.getTextValue() == null ? "" : value.getTextValue().replace("；", "\n");
                addTextMetricRow(body, row++, value.getName(), text, UIConstants.TEXT_PRIMARY);
            }
        }
        String note = item.getStatus() == ConcernStatus.UNKNOWN
                ? item.getUnknownReason() : item.getTriggerCondition();
        if (note != null && !note.isEmpty()) {
            addTextMetricRow(body, row++, item.getStatus() == ConcernStatus.UNKNOWN ? "无法判断" : "触发条件",
                    note, UIConstants.TEXT_SECONDARY);
        }
        String basis = item.getBasisNote();
        if (basis != null && !basis.isEmpty()) {
            addTextMetricRow(body, row++, "依据", basis, UIConstants.TEXT_SECONDARY);
        }
        addTextMetricRow(body, row++, "数据状态", item.getDataStatus().getLabel(), UIConstants.TEXT_SECONDARY);
        if (!item.getEvidence().isEmpty()) {
            addEvidenceRow(body, row++, item);
        }
        card.add(body, BorderLayout.CENTER);

        // 默认只展开命中的关注点；未命中/无法判断折叠，避免长列表淹没重点
        body.setVisible(expanded);
        toggle.addActionListener(e -> {
            boolean next = !body.isVisible();
            body.setVisible(next);
            toggle.setIcon(new ChevronIcon(next));
            toggle.setToolTipText(next ? "收起" : "展开");
            card.revalidate();
            card.repaint();
        });
        return card;
    }

    private static GridBagConstraints metricConstraints(int x, int y, int gridWidth) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = x;
        c.gridy = y;
        c.gridwidth = gridWidth;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(0, 0, 4, 8);
        return c;
    }

    private static void addNumericMetricRow(JPanel body, int row, MetricValue value) {
        JLabel label = new JLabel(value.getName());
        label.setFont(CAPTION_FONT.deriveFont(12f));
        label.setForeground(UIConstants.TEXT_SECONDARY);
        label.setPreferredSize(new Dimension(CONCERN_LABEL_WIDTH, 20));
        label.setMinimumSize(new Dimension(CONCERN_LABEL_WIDTH, 20));
        GridBagConstraints c = metricConstraints(0, row, 1);
        c.insets = new Insets(0, 0, 4, 10);
        body.add(label, c);

        JLabel number = new JLabel(formatMetricNumber(value) + formatMetricUnit(value));
        number.setFont(SMALL_FONT);
        number.setForeground(UIConstants.TEXT_PRIMARY);
        // 所有值统一从标签列右侧起始，不再右推到卡片边缘
        number.setHorizontalAlignment(SwingConstants.LEFT);
        c = metricConstraints(1, row, 2);
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(0, 0, 4, 0);
        body.add(number, c);
    }

    /** 数值与单位合并到同一个值标签，单位不再单独占一列 */
    private static String formatMetricUnit(MetricValue value) {
        String unitText = metricUnit(value);
        return unitText.isEmpty() ? "" : " " + unitText;
    }

    private static void addTextMetricRow(JPanel body, int row, String name, String text, Color valueColor) {
        JLabel label = new JLabel(name);
        label.setFont(CAPTION_FONT.deriveFont(12f));
        label.setForeground(UIConstants.TEXT_SECONDARY);
        label.setPreferredSize(new Dimension(CONCERN_LABEL_WIDTH, 20));
        label.setMinimumSize(new Dimension(CONCERN_LABEL_WIDTH, 20));
        label.setToolTipText(name);
        GridBagConstraints c = metricConstraints(0, row, 1);
        c.anchor = GridBagConstraints.NORTHWEST;
        c.insets = new Insets(3, 0, 7, 10);
        body.add(label, c);

        CardTextArea area = new CardTextArea(text, SMALL_FONT, valueColor);
        c = metricConstraints(1, row, 2);
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(0, 0, 7, 0);
        body.add(area, c);
    }

    private void addEvidenceRow(JPanel body, int row, ConcernItem item) {
        JLabel label = new JLabel("证据");
        label.setFont(CAPTION_FONT.deriveFont(12f));
        label.setForeground(UIConstants.TEXT_SECONDARY);
        label.setPreferredSize(new Dimension(CONCERN_LABEL_WIDTH, 20));
        label.setMinimumSize(new Dimension(CONCERN_LABEL_WIDTH, 20));
        GridBagConstraints c = metricConstraints(0, row, 1);
        c.insets = new Insets(2, 0, 0, 10);
        body.add(label, c);

        JPanel links = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        links.setOpaque(false);
        for (EvidenceRef evidence : item.getEvidence()) {
            if (links.getComponentCount() > 0) links.add(Box.createHorizontalStrut(16));
            JButton link = new JButton(evidence.getLabel() + " ›");
            link.setFont(CAPTION_FONT);
            link.setForeground(RISK_ENTRY_COLOR);
            link.setBorder(new EmptyBorder(0, 0, 0, 0));
            link.setMargin(new Insets(0, 0, 0, 0));
            link.setBorderPainted(false);
            link.setContentAreaFilled(false);
            link.setFocusPainted(false);
            link.setCursor(new Cursor(Cursor.HAND_CURSOR));
            link.addActionListener(e -> openEvidence(evidence));
            links.add(link);
        }
        c = metricConstraints(1, row, 2);
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(0, 0, 0, 0);
        body.add(links, c);
    }

    /** 纯绘制三角图标，避免依赖字体里的 ⌄/⌃ 字符 */
    private static final class ChevronIcon implements Icon {
        private final boolean up;

        ChevronIcon(boolean up) {
            this.up = up;
        }

        @Override
        public int getIconWidth() {
            return 10;
        }

        @Override
        public int getIconHeight() {
            return 6;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(RISK_ENTRY_COLOR);
            int mid = x + 5;
            if (up) {
                g2.fillPolygon(new int[]{x, x + 10, mid}, new int[]{y + 6, y + 6, y}, 3);
            } else {
                g2.fillPolygon(new int[]{x, x + 10, mid}, new int[]{y, y, y + 6}, 3);
            }
            g2.dispose();
        }
    }

    /** 状态胶囊：固定宽度，避免“已触发 / 收起”挤压正文 */
    private static final class StatusPill extends JLabel {
        private final Color accent;

        StatusPill(String text, Color accent) {
            super(text);
            this.accent = accent;
            setOpaque(false);
            setFont(CAPTION_FONT.deriveFont(Font.BOLD));
            setForeground(accent);
            setHorizontalAlignment(SwingConstants.CENTER);
            setBorder(new EmptyBorder(2, 8, 2, 8));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 26));
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** 卡片正文换行文本：按当前宽度缓存高度，避免反复整段重排 */
    private static final class CardTextArea extends JTextArea {
        private int cachedWidth = -1;
        private int cachedHeight = 16;

        CardTextArea(String text, Font font, Color color) {
            super(text == null ? "" : text);
            setLineWrap(true);
            setWrapStyleWord(true);
            setEditable(false);
            setFocusable(false);
            setOpaque(false);
            setBorder(null);
            setMargin(new Insets(0, 0, 0, 0));
            setFont(font);
            setForeground(color);
        }

        @Override
        public Dimension getPreferredSize() {
            int width = getWidth() > 0 ? getWidth() : CONCERN_TEXT_WIDTH;
            if (width != cachedWidth) {
                cachedWidth = width;
                super.setSize(width, Integer.MAX_VALUE);
                cachedHeight = super.getPreferredSize().height;
            }
            return new Dimension(width, cachedHeight);
        }

        @Override
        public Dimension getMinimumSize() {
            return new Dimension(0, getPreferredSize().height);
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    private void openEvidence(EvidenceRef evidence) {
        if (evidenceHandler != null) {
            evidenceHandler.openEvidence(evidence);
        } else {
            JOptionPane.showMessageDialog(this, "证据位置：" + evidence.getLabel());
        }
    }

    private static String formatMetricNumber(MetricValue value) {
        BigDecimal number = value.getNumericValue();
        if (number == null) return value.getTextValue() == null ? "" : value.getTextValue();
        String field = value.getSourceField() == null ? "" : value.getSourceField();
        // 资产/收入倍数按“倍”展示，别落到普通金额或百分比
        if ("registeredAssetValue/periodTaxIncome".equals(field)) {
            return number.setScale(2, RoundingMode.HALF_UP).toPlainString() + " 倍";
        }
        if (isRatioMetric(value)) {
            return number.multiply(new BigDecimal("100")).setScale(2, RoundingMode.HALF_UP).toPlainString() + "%";
        }
        if (isCountUnit(value.getUnit())) {
            return new DecimalFormat("#,##0").format(number);
        }
        // 风险卡片金额统一万元口径：元先除以 1 万，万元保留两位
        if ("元".equals(value.getUnit())) {
            number = number.divide(new BigDecimal("10000"), 2, RoundingMode.HALF_UP);
        } else if ("万元".equals(value.getUnit())) {
            number = number.setScale(2, RoundingMode.HALF_UP);
        }
        return new DecimalFormat("#,##0.00").format(number);
    }

    private static String metricUnit(MetricValue value) {
        if (value.getNumericValue() == null) return "";
        String field = value.getSourceField() == null ? "" : value.getSourceField();
        if ("registeredAssetValue/periodTaxIncome".equals(field) || isRatioMetric(value)) return "";
        String unit = value.getUnit() == null ? "" : value.getUnit();
        return "元".equals(unit) || "万元".equals(unit) ? "万元" : unit;
    }

    private static boolean isRatioMetric(MetricValue value) {
        String field = value.getSourceField() == null ? "" : value.getSourceField();
        return field.contains("Rate") || field.contains("Share") || field.contains("Ratio")
                || field.contains("Density") || value.getName().contains("占比") || value.getName().contains("率");
    }

    private static boolean isCountUnit(String unit) {
        if (unit == null) return false;
        return "笔".equals(unit) || "套".equals(unit) || "辆".equals(unit) || "组".equals(unit)
                || "年".equals(unit) || "个".equals(unit) || "次".equals(unit) || "人".equals(unit)
                || "户".equals(unit) || "条".equals(unit);
    }

    private static String dataStatusText(ConcernResult result) {
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, com.bankflow.model.DataSourceStatus> entry : result.getDataStatuses().entrySet()) {
            com.bankflow.model.DataSourceStatus status = entry.getValue();
            if (status != null && !status.isJudgable()) missing.add(status.getLabel() + "（" + status.getState().getLabel() + "）");
        }
        return missing.isEmpty() ? "数据状态：所需数据均已采集或确认无记录"
                : "数据状态：部分来源不可判断 — " + String.join("、", missing);
    }

    private static class WrapTextArea extends JTextArea {
        private int appliedWidth = 640;
        private int prefHeight = 16;

        WrapTextArea(String text, Color color) {
            super(text);
            setLineWrap(true);
            setWrapStyleWord(true);
            setEditable(false);
            setFocusable(false);
            setOpaque(false);
            setBorder(null);
            setMargin(new Insets(0, 0, 0, 0));
            setForeground(color);
            setMaximumSize(new Dimension(appliedWidth, Integer.MAX_VALUE));
        }

        void applyWidth(int width) {
            int w = Math.max(120, width);
            if (w == appliedWidth && getWidth() == w) return;
            appliedWidth = w;
            setMaximumSize(new Dimension(w, Integer.MAX_VALUE));
            refreshHeight();
            revalidate();
            repaint();
        }

        @Override
        public void scrollRectToVisible(Rectangle rect) {
        }

        @Override
        public void setFont(Font font) {
            super.setFont(font);
            refreshHeight();
        }

        @Override
        public Dimension getPreferredSize() {
            Insets in = getInsets();
            return new Dimension(appliedWidth, prefHeight + in.top + in.bottom);
        }

        private void refreshHeight() {
            Insets in = getInsets();
            int textWidth = Math.max(1, appliedWidth - in.left - in.right);
            setSize(textWidth, Short.MAX_VALUE);
            prefHeight = super.getPreferredSize().height - in.top - in.bottom;
        }
    }

    // ==================== 风险关注点依据弹窗 ====================

    private void showRiskExplainDialog() {
        ConcernResult result = storedConcernResult;
        if (result == null) return;
        Window owner = SwingUtilities.getWindowAncestor(this);
        JDialog dialog = owner instanceof Frame ? new JDialog((Frame) owner, "风险关注点与依据", false)
                : new JDialog((Dialog) owner, "风险关注点与依据", false);
        dialog.setSize(920, 760);
        dialog.setResizable(false);
        dialog.setLocationRelativeTo(owner);
        dialog.getRootPane().setDoubleBuffered(true);
        dialog.getLayeredPane().setDoubleBuffered(true);

        JPanel head = new JPanel(new BorderLayout(0, 8));
        head.setBackground(UIConstants.CARD_BG);
        head.setBorder(new EmptyBorder(20, 24, 16, 24));
        JLabel level = new JLabel(result.getOverallLevel().getLabel());
        level.setFont(DISPLAY_FONT.deriveFont(Font.BOLD, 28f));
        level.setForeground(concernColor(result.getOverallLevel()));
        head.add(level, BorderLayout.NORTH);
        JLabel summary = new JLabel("重点 " + result.getKeyCount() + " · 建议 " + result.getSuggestedCount()
                + " · 无法判断 " + result.getUnknownCount());
        summary.setFont(BODY_BOLD_FONT);
        summary.setForeground(UIConstants.TEXT_SECONDARY);
        head.add(summary, BorderLayout.CENTER);
        JLabel status = new JLabel(dataStatusText(result));
        status.setFont(CAPTION_FONT);
        status.setForeground(UIConstants.TEXT_PLACEHOLDER);
        head.add(status, BorderLayout.SOUTH);
        dialog.add(head, BorderLayout.NORTH);

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBackground(UIConstants.CARD_BG);
        body.setBorder(new EmptyBorder(4, 16, 16, 16));
        body.setDoubleBuffered(true);
        boolean first = true;
        for (ConcernItem item : result.getItems()) {
            if (item.getStatus() != ConcernStatus.NOT_HIT) {
                if (!first) body.add(Box.createVerticalStrut(8));
                body.add(createConcernItemCard(item));
                first = false;
            }
        }
        List<ConcernItem> notHit = new ArrayList<>();
        for (ConcernItem item : result.getItems()) {
            if (item.getStatus() == ConcernStatus.NOT_HIT) notHit.add(item);
        }
        if (!notHit.isEmpty()) {
            if (!first) body.add(Box.createVerticalStrut(12));
            JComponent section = sectionTitle("未触发关注点（" + notHit.size() + "）");
            section.setBorder(new EmptyBorder(16, 6, 6, 0));
            body.add(section);
            for (ConcernItem item : notHit) {
                body.add(Box.createVerticalStrut(8));
                body.add(createConcernItemCard(item));
            }
        }
        JScrollPane scroll = new JScrollPane(body);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(UIConstants.CARD_BG);
        scroll.getViewport().setScrollMode(JViewport.BLIT_SCROLL_MODE);
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        scroll.setDoubleBuffered(true);
        dialog.add(scroll, BorderLayout.CENTER);
        dialog.setVisible(true);
        SwingUtilities.invokeLater(() -> scroll.getViewport().setViewPosition(new Point(0, 0)));
    }


    // ==================== 资金叙事（总述原文，供卡片浮层引用） ====================

    /**
     * 「钱从哪来」浮层的对手方段：只拼分析层结果里的这一段，梯子已表达的汇总句不再出现在正文。
     */
    private String sourceCounterpartyText(IncomeGapAnalyzer.Result gap) {
        SourceBlocks b = sourceBlocks(gap);
        if (b.raw.signum() <= 0) return "";

        // 分类 totalIncome 已剔除本人互转，外部来源再扣理财赎回、保险、贷款放款与家庭往来；
        // 通道回流按口径留在外部来源里，由浮层末尾的「重点」行提示核实
        BigDecimal external = b.raw.subtract(b.redeem).subtract(b.insurance)
                .subtract(b.loanInflow).subtract(b.familyInflow);
        if (external.signum() <= 0) return "";

        StringBuilder sb = new StringBuilder();
        sb.append("这 ").append(wan(external)).append(" 万元里，");
        IncomeGapAnalyzer.OutflowSplit split = gap.outflowSplit;
        // 「对手方缺失」与交易类型统计同一个子类、同一个数，概览不再单独按空桶统计
        BigDecimal missingInflow = missingSubAmount(true);
        boolean hasMissingInflow = missingInflow.signum() > 0;
        if (b.salaryGross.signum() > 0) {
            sb.append("工资代发 ").append(wan(b.salaryGross)).append(" 万元，其余来自其他对手方");
        } else {
            sb.append("其余来自其他对手方");
        }
        if (hasMissingInflow) sb.append("及对手方缺失的进账");
        List<IncomeGapAnalyzer.CounterpartyFlow> named = externalNamedSources(gap);
        if (!named.isEmpty()) {
            List<String> items = new ArrayList<>();
            for (int i = 0; i < Math.min(3, named.size()); i++) {
                items.add(named.get(i).name + " " + wan(named.get(i).inflow) + " 万元");
            }
            sb.append("，主要是 ").append(String.join("、", items));
        }
        // 对手方缺失单列：说明这部分不是「钱说不清来源」，而是流水本身没记对手方
        if (hasMissingInflow) {
            sb.append("；其中 ").append(wan(missingInflow)).append(" 万元进账对手方缺失");
            if (split != null && split.blankCashIn.signum() > 0) {
                sb.append("（含现金存入 ").append(wan(split.blankCashIn)).append(" 万元等）");
            }
            sb.append("，无法归到具体对手方");
        }
        sb.append("。");
        if (b.selfTransfer.signum() > 0) {
            sb.append("另本人账户互转 ").append(wan(b.selfTransfer)).append(" 万元（")
                    .append(b.selfTransferCount).append(" 笔，已配对对划 + 同名本人划转）")
                    .append("已在分类口径中剔除，不计入上述转入。");
        }
        appendTaxSentence(sb, gap);
        return sb.toString();
    }

    /** 真实外部对手方：剔除空名、本人、工资/代发与理财/基金/保险/资管产品（沿用统一判定） */
    private List<IncomeGapAnalyzer.CounterpartyFlow> externalNamedSources(IncomeGapAnalyzer.Result gap) {
        String person = gap.person == null ? "" : gap.person.replaceAll("[\\s\\u3000\\u200B]", "");
        List<IncomeGapAnalyzer.CounterpartyFlow> named = new ArrayList<>();
        for (IncomeGapAnalyzer.CounterpartyFlow flow : gap.topByInflow(0)) {
            if (flow.blank() || flow.inflow.signum() <= 0) continue;
            if (flow.salarySource || flow.investment) continue;
            if (flow.name.equals(person)) continue;
            named.add(flow);
        }
        return named;
    }

    /** 同期申报收入与倍数；无申报数据时整句替换为固定说明，不留占位符 */
    private void appendTaxSentence(StringBuilder sb, IncomeGapAnalyzer.Result gap) {
        if (gap.hasTaxData) {
            int start = Integer.MAX_VALUE;
            int end = Integer.MIN_VALUE;
            for (IncomeGapAnalyzer.GapRow row : gap.years) {
                if (row != null && row.taxIncome != null && row.taxIncome.signum() > 0) {
                    start = Math.min(start, row.year);
                    end = Math.max(end, row.year);
                }
            }
            if (start <= end) {
                // 与收入申报评分/风险叙事同一口径：分类「其他转入」（已扣工资/理财/保险/证券），逐年汇总
                BigDecimal pending = BigDecimal.ZERO;
                BigDecimal tax = BigDecimal.ZERO;
                for (IncomeGapAnalyzer.GapRow row : gap.years) {
                    if (row == null || row.year < start || row.year > end) continue;
                    tax = tax.add(row.taxIncome != null ? row.taxIncome : BigDecimal.ZERO);
                }
                if (storedCategorySummary != null) {
                    for (TransactionCategoryAnalyzer.PeriodStat stat : storedCategorySummary.yearStats) {
                        if (stat.year < start || stat.year > end) continue;
                        pending = pending.add(stat.otherInflow());
                    }
                }
                if (tax.signum() > 0) {
                    sb.append("同期申报收入 ").append(wan(tax)).append(" 万元");
                    if (pending.signum() > 0) {
                        sb.append("，申报之外的其他转入是它的 ")
                                .append(String.format("%.2f",
                                        pending.divide(tax, 2, RoundingMode.HALF_UP)))
                                .append(" 倍。");
                    } else {
                        sb.append("。");
                    }
                    return;
                }
            }
        }
        sb.append("未导入个税申报数据，无法与同期申报收入对比");
    }

    /**
     * 「钱去了哪」浮层的对手方段：金额全部取自分析层结果，
     * 付给外人的钱 = 收款方 + 对手方缺失（含取现）；梯子已表达的汇总句不再出现在正文。
     */
    private String destinationCounterpartyText(DestinationBreakdown b) {
        if (b.rawOut.signum() <= 0) return "";

        // 用展示值（万元两位小数）做加减，保证正文分项与合计对得上；还贷单列，与梯子一致
        BigDecimal paid = wan2(b.netOut).subtract(wan2(b.wealthOut)).subtract(wan2(b.insuranceOut))
                .subtract(wan2(b.loanRepayOut));
        if (paid.signum() <= 0) return "";

        List<String> blocks = new ArrayList<>();
        if (b.receiverTotal.signum() > 0) {
            StringBuilder block = new StringBuilder();
            block.append(wan(b.receiverTotal)).append(" 万元查得到收款方");
            List<String> items = new ArrayList<>();
            for (int i = 0; i < Math.min(3, b.receivers.size()); i++) {
                Receiver receiver = b.receivers.get(i);
                items.add(receiver.name + " " + wan(receiver.outflow) + " 万元");
            }
            if (!items.isEmpty()) block.append("，主要是 ").append(String.join("、", items));
            blocks.add(block.toString());
        }
        if (b.blankOut.signum() > 0) {
            StringBuilder block = new StringBuilder();
            if (!blocks.isEmpty()) block.append("另外 ");
            block.append(wan(b.blankOut)).append(" 万元流水对手方缺失");
            // 「其中取现」改读分类「现金存取」子类的转出额，界面不再自己扫流水判断
            BigDecimal cashOut = cashSubExpense();
            if (cashOut.signum() > 0) {
                block.append("（其中取现 ").append(wan(cashOut))
                        .append(" 万元，其余多为 POS 消费、手续费等）");
            } else {
                block.append("（多为 ATM 取款、POS 消费、手续费等）");
            }
            blocks.add(block.toString());
        }
        if (b.unassigned.compareTo(new BigDecimal("100")) >= 0) {
            blocks.add("另有 " + wan(b.unassigned) + " 万元未能归入任何一类");
        }
        if (blocks.isEmpty()) return "";
        return "付给外人的 " + wan2Text(paid) + " 万元里，" + String.join("；", blocks) + "。";
    }

    /** 浮层末尾「重点」：来源侧只点出需要核实的那一块，不重复梯子已经说过的数字 */
    private String sourceHighlight(IncomeGapAnalyzer.Result gap) {
        SourceBlocks b = sourceBlocks(gap);
        // 与梯子同一精度：先按分类原值相减，展示时再统一取万元
        BigDecimal external = b.raw.subtract(b.redeem).subtract(b.insurance)
                .subtract(b.loanInflow).subtract(b.familyInflow);
        if (external.signum() <= 0) return "";
        BigDecimal salary = b.salaryGross;
        BigDecimal salaryRatio = salary.multiply(new BigDecimal("100"))
                .divide(external, 1, RoundingMode.HALF_UP);
        if (salary.signum() > 0 && salaryRatio.compareTo(new BigDecimal("50")) >= 0) {
            return "外部来源以工资代发为主（占 " + salaryRatio + "%），其余 "
                    + wan(external.subtract(salary)) + " 万元为非薪资对手方转入，可按对手方逐户穿透。";
        }
        BigDecimal loan = b.loanInflow;
        if (loan.signum() > 0 && loan.compareTo(external.multiply(new BigDecimal("0.3"))) >= 0) {
            return "外部来源里贷款放款 " + wan(loan) + " 万元占比偏高，属于举债而非收入，需核实借款用途与还款来源。";
        }
        return "外部来源 " + wan(external) + " 万元中工资代发仅占 " + salaryRatio + "%，"
                + "其余均为非薪资对手方转入，是资金来源的主要疑点。";
    }

    /** 浮层末尾「重点」：去向侧优先点出无法落到对象的部分 */
    private String destinationHighlight(IncomeGapAnalyzer.Result gap) {
        DestinationBreakdown b = destinationBreakdown(gap);
        BigDecimal net = wan2(b.netOut);
        if (net.signum() <= 0) return "";
        BigDecimal loan = wan2(b.loanRepayOut);
        BigDecimal blank = wan2(b.blankOut);
        if (blank.signum() > 0) {
            BigDecimal blankRatio = blank.multiply(new BigDecimal("100"))
                    .divide(net, 1, RoundingMode.HALF_UP);
            if (blankRatio.compareTo(new BigDecimal("20")) >= 0) {
                BigDecimal cash = wan2(cashSubExpense());
                return "对手方缺失 " + wan(blank) + " 万元占账户总流出的 " + blankRatio + "%"
                        + (cash.signum() > 0 ? "（含取现 " + wan(cash) + " 万元）" : "")
                        + "，去向落不到具体对象，建议调取银行凭证或支付平台明细补充。";
            }
        }
        if (loan.signum() > 0 && loan.compareTo(net.multiply(new BigDecimal("0.3"))) >= 0) {
            return "账户总流出以还贷为主（" + wan(loan) + " 万元），需核对其债务规模与还款资金来源。";
        }
        if (b.receiverTotal.signum() > 0) {
            return "查得到收款方的对外转出 " + wan(b.receiverTotal) + " 万元，建议按前三大收款方逐户穿透。";
        }
        return "";
    }

    /** 去向金额拆分：总述与结论共用同一份计算，避免上下两处口径打架 */
    private DestinationBreakdown destinationBreakdown(IncomeGapAnalyzer.Result gap) {
        DestinationBreakdown b = new DestinationBreakdown();
        if (gap == null) return b;

        IncomeGapAnalyzer.OutflowSplit split = gap.outflowSplit;
        if (split == null || split.total.signum() <= 0) {
            b.rawOut = storedTotalExpense != null ? storedTotalExpense : BigDecimal.ZERO;
            return b;
        }

        // 五桶同源：账户原始总流出、对划、收款方、无交易对方、保险、理财申购都来自同一批记录；
        // 保险改取分类落库的「家庭保险」子类，与收支缺口页签同一个数
        b.rawOut = split.total;
        // 账户总流出与顶部卡片统一读分类 totalExpense（已剔除本人互转）；
        // 梯子里的「减本人互转」用两者差值，保证逐行相减与卡片一致
        b.netOut = storedCategorySummary != null
                ? storedCategorySummary.totalExpense : split.externalOut();
        b.pairOut = b.rawOut.subtract(b.netOut).max(BigDecimal.ZERO);
        b.selfUnpaired = BigDecimal.ZERO;
        // 对手方缺失取分类落库的「对手方缺失」子类，与交易类型统计同一个数
        b.blankOut = missingSubAmount(false);
        // 保险支出改取分类落库的「家庭保险」子类，与交易类型统计、收支缺口页签同一个数
        b.insuranceOut = insuranceOutflow();
        b.wealthOut = split.wealth;
        // 贷款还款取贷款类六个子类的转出，去向梯子里单列一档，不进「付给外人」
        b.loanRepayOut = loanSubAmount(false);
        // 对手方桶改读分类落库的对手方汇总，不再从流水重建收款方名单
        fillReceiversFromCategory(b);

        b.unassigned = split.residual();
        return b;
    }

    /**
     * 概览「对手方」桶：分类落库的有名对手方转出（剔除本人对划、对手方缺失、保险、理财）。
     * 与风险层集中度、收支缺口对手方名单读同一份 {@code Summary.partyStats}，界面不再单独统计。
     */
    private void fillReceiversFromCategory(DestinationBreakdown b) {
        if (storedCategorySummary == null) return;
        BigDecimal total = BigDecimal.ZERO;
        for (TransactionCategoryAnalyzer.PartyStat party : storedCategorySummary.partyStats.values()) {
            BigDecimal outflow = party.receiverExpense();
            if (outflow.signum() <= 0) continue;
            total = total.add(outflow);
            b.receivers.add(new Receiver(party.displayName, outflow, party.receiverCount(), party.income));
        }
        b.receivers.sort((x, y) -> y.outflow.compareTo(x.outflow));
        b.receiverTotal = total;
    }

    /** 去向拆分结果：字段均为现成结果对象取数，不做新计算 */
    private static class DestinationBreakdown {
        BigDecimal rawOut = BigDecimal.ZERO;
        BigDecimal pairOut = BigDecimal.ZERO;
        /** 对手方为本人姓名但未配上对的转出，已并入对划口径 */
        BigDecimal selfUnpaired = BigDecimal.ZERO;
        BigDecimal wealthOut = BigDecimal.ZERO;
        BigDecimal netOut = BigDecimal.ZERO;
        /** 查得到收款方的对外转出（OutflowSplit.receiver），与 blankOut 互斥 */
        BigDecimal receiverTotal = BigDecimal.ZERO;
        /** 对手方缺失转出：取分类落库的「对手方缺失」子类 */
        BigDecimal blankOut = BigDecimal.ZERO;
        BigDecimal insuranceOut = BigDecimal.ZERO;
        /** 贷款类六个子类的转出合计（还本付息）：单列一档，不计入付给外人 */
        BigDecimal loanRepayOut = BigDecimal.ZERO;
        BigDecimal unassigned = BigDecimal.ZERO;
        final List<Receiver> receivers = new ArrayList<>();

        BigDecimal selfTransferTotal() {
            return pairOut.add(selfUnpaired);
        }
    }

    /** 收款方（已剔除对划、同名、空名、保险、理财），inflow 用于展示双向回流 */
    private static class Receiver {
        final String name;
        final BigDecimal outflow;
        final int count;
        final BigDecimal inflow;

        Receiver(String name, BigDecimal outflow, int count, BigDecimal inflow) {
            this.name = name;
            this.outflow = outflow != null ? outflow : BigDecimal.ZERO;
            this.count = count;
            this.inflow = inflow != null ? inflow : BigDecimal.ZERO;
        }
    }

    /** 来源条与浮层共用的拆块口径 */
    private static final class SourceBlocks {
        BigDecimal raw = BigDecimal.ZERO;
        BigDecimal salaryGross = BigDecimal.ZERO;
        BigDecimal insurance = BigDecimal.ZERO;
        BigDecimal redeem = BigDecimal.ZERO;
        /** 贷款类转入合计（放款/退款）：从外部来源里单列减掉，避免举债被读成收入 */
        BigDecimal loanInflow = BigDecimal.ZERO;
        /** 家庭往来转入：家庭成员给的钱单独一档 */
        BigDecimal familyInflow = BigDecimal.ZERO;
        /** 本人互转（已配对对划 + 同名本人划转）转入：已剔除在总流入外，单列展示 */
        BigDecimal selfTransfer = BigDecimal.ZERO;
        int selfTransferCount;
    }

    /**
     * 按分类口径拆来源：总流入 = 分类 totalIncome（已剔除本人互转）；
     * 外部来源 = 总流入 − 理财赎回 − 保险流入 − 贷款放款 − 家庭往来。
     * 工资代发、理财赎回、保险流入、贷款放款、家庭往来全部取分类落库子类，
     * 与交易类型统计、收支缺口页签同一个数；通道回流不再单列扣除，按用户口径留在外部来源里，
     * 由浮层末尾的「重点」行提示核实。本人互转单独取分类剔除项，单列展示、不并入总流入。
     */
    private SourceBlocks sourceBlocks(IncomeGapAnalyzer.Result gap) {
        SourceBlocks b = new SourceBlocks();
        b.raw = storedTotalIncome != null ? storedTotalIncome : BigDecimal.ZERO;
        b.salaryGross = subIncome(TransactionCategoryAnalyzer.SUB_SALARY);
        b.insurance = insuranceInflow();
        b.redeem = subIncome(TransactionCategoryAnalyzer.SUB_FINANCE);
        b.loanInflow = loanSubAmount(true);
        b.familyInflow = subIncome(TransactionCategoryAnalyzer.SUB_FAMILY);
        if (storedCategorySummary != null) {
            b.selfTransfer = storedCategorySummary.excludedInflow != null
                    ? storedCategorySummary.excludedInflow : BigDecimal.ZERO;
            b.selfTransferCount = storedCategorySummary.excludedInflowCount;
        }
        return b;
    }

    /** 全期子类转入：来源拆分与交易类型统计同源，取分类落库子类 */
    private BigDecimal subIncome(String subType) {
        if (storedCategorySummary == null) return BigDecimal.ZERO;
        TransactionCategoryAnalyzer.SubStat sub = storedCategorySummary.getSub(subType);
        return sub != null ? sub.income : BigDecimal.ZERO;
    }

    /** 贷款类六个子类：放款看转入、还贷看转出，与交易类型统计的贷款类同源 */
    private static final String[] LOAN_SUBS = {
            TransactionCategoryAnalyzer.SUB_CREDIT_CARD_REPAY,
            TransactionCategoryAnalyzer.SUB_MORTGAGE,
            TransactionCategoryAnalyzer.SUB_CAR_LOAN,
            TransactionCategoryAnalyzer.SUB_BUSINESS_LOAN,
            TransactionCategoryAnalyzer.SUB_CONSUMER_LOAN,
            TransactionCategoryAnalyzer.SUB_LOAN};

    /** 贷款类六个子类的转入或转出合计 */
    private BigDecimal loanSubAmount(boolean income) {
        if (storedCategorySummary == null) return BigDecimal.ZERO;
        BigDecimal total = BigDecimal.ZERO;
        for (String subType : LOAN_SUBS) {
            TransactionCategoryAnalyzer.SubStat sub = storedCategorySummary.getSub(subType);
            if (sub == null) continue;
            total = total.add(income ? sub.income : sub.expense);
        }
        return total;
    }

    /** 元 → 万元，保留两位小数并加千分位 */
    private static String wan(BigDecimal amount) {
        return new DecimalFormat("#,##0.00").format(amount == null ? BigDecimal.ZERO : amount.movePointLeft(4));
    }

    /** 元 → 万元（两位小数），用于按展示值做分项加减 */
    private static BigDecimal wan2(BigDecimal amount) {
        return (amount == null ? BigDecimal.ZERO : amount)
                .movePointLeft(4).setScale(2, RoundingMode.HALF_UP);
    }

    private static String wan2Text(BigDecimal wanAmount) {
        return new DecimalFormat("#,##0.00").format(wanAmount);
    }

    /** 统一细分割线：1px，铺满可用宽度，用于分数区与正文、总述与因子区的分区 */
    private static JComponent divider() {
        JPanel line = new JPanel();
        line.setBackground(UIConstants.BORDER_LIGHT);
        line.setAlignmentX(Component.LEFT_ALIGNMENT);
        line.setPreferredSize(new Dimension(0, 1));
        line.setMinimumSize(new Dimension(0, 1));
        line.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1));
        return line;
    }

    private static JComponent sectionTitle(String text) {
        JLabel label = new JLabel(text);
        label.setFont(SMALL_BOLD_FONT);
        label.setForeground(UIConstants.TEXT_SECONDARY);
        label.setBorder(new EmptyBorder(16, 28, 6, 28));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private static JComponent hintRow(String text) {
        JLabel label = new JLabel(text);
        label.setFont(CAPTION_FONT);
        label.setForeground(UIConstants.TEXT_PLACEHOLDER);
        label.setBorder(new EmptyBorder(8, 28, 16, 28));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }


    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /**
     * 卡片口径小字所需的剔除金额（流入/流出侧的本人账户间划转、理财申赎）。
     * 取自 InternalTransferAnalyzer 现值，与弹窗首屏、收支缺口页同一口径。
     */
    /** 注入分析层唯一结果（与收支缺口、评分同源），界面只读；主体不一致时丢弃，避免串数据 */
    public void setIncomeGapResult(IncomeGapAnalyzer.Result gap) {
        if (gap != null && targetPerson != null && gap.person != null
                && !com.bankflow.util.DataFilterUtil.normalizePersonName(gap.person)
                        .equals(com.bankflow.util.DataFilterUtil.normalizePersonName(targetPerson))) {
            gap = null;
        }
        this.storedGap = gap;
    }

    /** 注入交易类型分类结果：收支缺口结论文案按六类净额口径出数 */
    public void setCategorySummary(com.bankflow.analysis.TransactionCategoryAnalyzer.Summary summary) {
        if (summary != null && summary.person != null && targetPerson != null
                && !com.bankflow.util.DataFilterUtil.normalizePersonName(summary.person)
                        .equals(com.bankflow.util.DataFilterUtil.normalizePersonName(targetPerson))) {
            summary = null;
        }
        this.storedCategorySummary = summary;
        if (isCompanySubject()) refreshEnterpriseOverview();
    }

    /** 全期家庭保险转入：与交易类型统计、收支缺口页签同源，取分类落库子类；分类缺失时为空态 */
    private BigDecimal insuranceInflow() {
        if (storedCategorySummary == null) return BigDecimal.ZERO;
        TransactionCategoryAnalyzer.SubStat sub =
                storedCategorySummary.getSub(TransactionCategoryAnalyzer.SUB_INSURANCE);
        return sub != null ? sub.income : BigDecimal.ZERO;
    }

    /** 全期家庭保险转出：与交易类型统计、收支缺口页签同源，取分类落库子类；分类缺失时为空态 */
    private BigDecimal insuranceOutflow() {
        if (storedCategorySummary == null) return BigDecimal.ZERO;
        TransactionCategoryAnalyzer.SubStat sub =
                storedCategorySummary.getSub(TransactionCategoryAnalyzer.SUB_INSURANCE);
        return sub != null ? sub.expense : BigDecimal.ZERO;
    }

    /** 「对手方缺失」全期金额：转入/转出都取分类落库子类，概览与交易类型统计同一个数 */
    private BigDecimal missingSubAmount(boolean income) {
        if (storedCategorySummary == null) return BigDecimal.ZERO;
        TransactionCategoryAnalyzer.CellStat cell =
                storedCategorySummary.allPeriod.subCells.get(TransactionCategoryAnalyzer.SUB_MISSING_PARTY);
        if (cell == null) return BigDecimal.ZERO;
        return income ? cell.income : cell.expense;
    }

    /** 「现金存取」全期转出：分类落库子类，概览「其中取现」不再自己扫流水 */
    private BigDecimal cashSubExpense() {
        if (storedCategorySummary == null) return BigDecimal.ZERO;
        TransactionCategoryAnalyzer.CellStat cell =
                storedCategorySummary.allPeriod.subCells.get(TransactionCategoryAnalyzer.SUB_CASH);
        return cell != null ? cell.expense : BigDecimal.ZERO;
    }

    /** 待核实净额及五类构成：全部取分类落库结果，界面不再从逐笔流水重新聚合 */
    private PendingBreakdown pendingBreakdown() {
        PendingBreakdown b = new PendingBreakdown();
        if (storedCategorySummary == null) return b;
        b.total = storedCategorySummary.netOf(TransactionCategoryAnalyzer.MAJOR_PENDING);
        for (String sub : PENDING_SUBS) {
            TransactionCategoryAnalyzer.CellStat cell =
                    storedCategorySummary.allPeriod.subCells.get(sub);
            b.parts.put(sub, cell != null ? cell.net() : BigDecimal.ZERO);
        }
        return b;
    }

    /** 待核实构成：净额合计 + 现金存取/银行内部户/账户类/对手方缺失/其他未识别 */
    private static final class PendingBreakdown {
        BigDecimal total = BigDecimal.ZERO;
        final Map<String, BigDecimal> parts = new LinkedHashMap<>();

        String detailText() {
            List<String> items = new ArrayList<>();
            for (Map.Entry<String, BigDecimal> e : parts.entrySet()) {
                items.add(e.getKey() + " " + wan(e.getValue()) + " 万元");
            }
            return String.join("、", items);
        }
    }

    private IncomeGapAnalyzer.Result currentGap() {
        // 只认分析层落 store 的主体结果，不再回落到其他页签的临时结果
        return storedGap;
    }

    /** 梯子行：左侧动作、右侧金额（万元） */
    private static final class LadderRow {
        final String action;
        final String amount;
        final boolean emphasis;
        /** 悬停提示（如待核实五类构成），null 表示无 */
        final String tip;

        LadderRow(String action, String amount, boolean emphasis) {
            this(action, amount, emphasis, null);
        }

        LadderRow(String action, String amount, boolean emphasis, String tip) {
            this.action = action;
            this.amount = amount;
            this.emphasis = emphasis;
            this.tip = tip;
        }
    }

    /** 梯子行：与「分析结论与依据」因子行同一栅格（1px 分隔线 + 左右 28px 内边距） */
    private JComponent ladderRow(LadderRow row, boolean withDivider) {
        JPanel line = new JPanel(new BorderLayout(12, 0));
        line.setBackground(UIConstants.CARD_BG);
        line.setAlignmentX(Component.LEFT_ALIGNMENT);
        line.setBorder(withDivider
                ? BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(0, 0, 1, 0, UIConstants.BORDER_LIGHT),
                        new EmptyBorder(12, 28, 12, 28))
                : new EmptyBorder(12, 28, 12, 28));
        line.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        Color color = row.emphasis ? UIConstants.PRIMARY_COLOR : UIConstants.TEXT_SECONDARY;
        JLabel action = new JLabel(row.action);
        action.setFont(row.emphasis ? SMALL_BOLD_FONT : SMALL_FONT);
        action.setForeground(color);
        JLabel amount = new JLabel(row.amount);
        amount.setFont(row.emphasis ? SMALL_BOLD_FONT : SMALL_FONT);
        amount.setForeground(color);
        if (row.tip != null) {
            action.setToolTipText(row.tip);
            amount.setToolTipText(row.tip);
        }
        line.add(action, BorderLayout.WEST);
        line.add(amount, BorderLayout.EAST);
        return line;
    }

    /** 卡片入口浮层：窗口标题即「钱从哪来」「钱去了哪」，内层不再重复标题 */
    private void showFlowDetailDialog(boolean income) {
        IncomeGapAnalyzer.Result gap = currentGap();
        String title = income ? "钱从哪来" : "钱去了哪";
        String narrative = gap == null ? ""
                : income ? sourceCounterpartyText(gap)
                        : destinationCounterpartyText(destinationBreakdown(gap));

        Window owner = SwingUtilities.getWindowAncestor(this);
        JDialog dialog = new JDialog(owner, title, Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setLayout(new BorderLayout());
        dialog.getContentPane().setBackground(UIConstants.CARD_BG);

        int dialogWidth = 580;
        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBackground(UIConstants.CARD_BG);

        List<LadderRow> rows = gap == null ? new ArrayList<>()
                : income ? sourceLadderRows(gap) : destinationLadderRows(gap);
        if (rows.isEmpty()) {
            body.add(hintRow("暂无该主体的分析结果"));
        } else {
            for (int i = 0; i < rows.size(); i++) {
                body.add(ladderRow(rows.get(i), i < rows.size() - 1));
            }
        }

        WrapTextArea narrativeArea = null;
        if (!narrative.isEmpty()) {
            body.add(divider());
            narrativeArea = new WrapTextArea(narrative, UIConstants.TEXT_SECONDARY);
            narrativeArea.setFont(SMALL_FONT);
            narrativeArea.setAlignmentX(Component.LEFT_ALIGNMENT);
            // 先设内边距再量宽度：折行宽度要扣掉左右 28px，否则少算行数、末行被裁
            narrativeArea.setBorder(new EmptyBorder(12, 28, 16, 28));
            narrativeArea.applyWidth(Math.max(120, dialogWidth - 80));
            body.add(narrativeArea);
        }

        // 末尾一行明示重点：只给需要核实的方向，不重复梯子数字
        WrapTextArea highlightArea = null;
        String highlight = gap == null ? ""
                : income ? sourceHighlight(gap) : destinationHighlight(gap);
        if (!highlight.isEmpty()) {
            body.add(divider());
            highlightArea = new WrapTextArea("重点：" + highlight, UIConstants.PRIMARY_COLOR);
            highlightArea.setFont(SMALL_BOLD_FONT);
            highlightArea.setAlignmentX(Component.LEFT_ALIGNMENT);
            highlightArea.setBorder(new EmptyBorder(12, 28, 16, 28));
            highlightArea.applyWidth(Math.max(120, dialogWidth - 80));
            body.add(highlightArea);
        }

        JScrollPane scroll = new JScrollPane(body);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(UIConstants.CARD_BG);
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        // 滚动区首选高度＝内容首选高度：pack 时按内容一屏放全，不再撑满剩余高度留白
        scroll.setPreferredSize(new Dimension(dialogWidth, body.getPreferredSize().height));
        dialog.add(scroll, BorderLayout.CENTER);

        JButton close = new JButton("关闭");
        close.addActionListener(e -> dialog.dispose());
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        footer.setBackground(UIConstants.CARD_BG);
        footer.setBorder(new EmptyBorder(0, 28, 16, 28));
        footer.add(close);
        dialog.add(footer, BorderLayout.SOUTH);

        // 高度按内容自适应：先 pack 取窗口边框，再按内容面板真实可用宽度重排段落，二次 pack 收紧高度
        dialog.pack();
        if (narrativeArea != null || highlightArea != null) {
            Insets frame = dialog.getInsets();
            int contentWidth = Math.max(120, dialogWidth - frame.left - frame.right);
            if (narrativeArea != null) narrativeArea.applyWidth(contentWidth);
            if (highlightArea != null) highlightArea.applyWidth(contentWidth);
            scroll.setPreferredSize(new Dimension(dialogWidth, body.getPreferredSize().height));
            dialog.pack();
        }
        int maxHeight = flowDialogMaxHeight(owner);
        boolean needScroll = dialog.getHeight() > maxHeight;
        scroll.setVerticalScrollBarPolicy(needScroll
                ? JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED
                : JScrollPane.VERTICAL_SCROLLBAR_NEVER);
        dialog.setSize(dialogWidth, Math.min(dialog.getHeight(), maxHeight));
        dialog.setResizable(false);
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
    }

    /** 浮层高度上限：主窗口高度的 80%，且不超过屏幕可用高度减上下边距，最低保留 240px */
    private static int flowDialogMaxHeight(Window owner) {
        Rectangle usable = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        int screenCap = Math.max(240, usable.height - 80);
        int ownerCap = owner != null && owner.getHeight() > 0
                ? (int) Math.floor(owner.getHeight() * 0.8)
                : screenCap;
        return Math.max(240, Math.min(ownerCap, screenCap));
    }

    /** 来源梯子：总流入 → 本人互转单列 → 减理财赎回/保险/贷款放款/家庭往来 → 外部来源（通道回流留在外部来源里） */
    private List<LadderRow> sourceLadderRows(IncomeGapAnalyzer.Result gap) {
        SourceBlocks b = sourceBlocks(gap);
        BigDecimal external = b.raw.subtract(b.redeem).subtract(b.insurance)
                .subtract(b.loanInflow).subtract(b.familyInflow);

        List<LadderRow> rows = new ArrayList<>();
        rows.add(new LadderRow("总流入", wan(b.raw) + " 万元", false));
        if (b.selfTransfer.signum() > 0 || b.selfTransferCount > 0) {
            rows.add(new LadderRow("本人互转（已配对对划 + 同名本人划转）",
                    wan(b.selfTransfer) + " 万元 / " + b.selfTransferCount + " 笔", false,
                    "本人账户之间的划转，已从总流入中剔除，不并进上项"));
        }
        if (b.redeem.signum() > 0) {
            rows.add(new LadderRow("减 理财赎回", wan(b.redeem) + " 万元", false));
        }
        if (b.insurance.signum() > 0) {
            rows.add(new LadderRow("减 保险流入（家庭保险）", wan(b.insurance) + " 万元", false));
        }
        if (b.loanInflow.signum() > 0) {
            rows.add(new LadderRow("减 贷款放款", wan(b.loanInflow) + " 万元", false,
                    "贷款类六个子类的转入，属于举债不是收入"));
        }
        if (b.familyInflow.signum() > 0) {
            rows.add(new LadderRow("减 家庭往来", wan(b.familyInflow) + " 万元", false));
        }
        rows.add(new LadderRow("＝ 外部来源", wan(external) + " 万元", true));
        // 待核实净额单列：取分类落库的待核实大类，悬停可看五类构成
        PendingBreakdown pending = pendingBreakdown();
        if (storedCategorySummary != null) {
            rows.add(new LadderRow("待核实净额",
                    wan(pending.total) + " 万元", false,
                    "待核实五类构成：" + pending.detailText()));
        }
        return rows;
    }

    /** 去向梯子：账户原始总流出（含本人互转）→ 账户总流出 → 付给外人，逐级取 OutflowSplit */
    private List<LadderRow> destinationLadderRows(IncomeGapAnalyzer.Result gap) {
        DestinationBreakdown b = destinationBreakdown(gap);
        List<LadderRow> rows = new ArrayList<>();
        if (b.rawOut.signum() <= 0) return rows;

        BigDecimal net = wan2(b.netOut);
        BigDecimal paid = net.subtract(wan2(b.wealthOut)).subtract(wan2(b.insuranceOut))
                .subtract(wan2(b.loanRepayOut));
        rows.add(new LadderRow("账户原始总流出（含本人互转）",
                wan2Text(wan2(b.rawOut)) + " 万元", false));
        rows.add(new LadderRow("减 本人账户对划及本人账户往来（未配对）",
                wan2Text(wan2(b.selfTransferTotal())) + " 万元", false));
        rows.add(new LadderRow("＝ 账户总流出（卡片数）", wan2Text(net) + " 万元", false));
        rows.add(new LadderRow("减 理财申购", wan2Text(wan2(b.wealthOut)) + " 万元", false));
        rows.add(new LadderRow("减 保险支出（家庭保险）", wan2Text(wan2(b.insuranceOut)) + " 万元", false));
        if (wan2(b.loanRepayOut).signum() > 0) {
            rows.add(new LadderRow("减 贷款还款（信用卡 / 房贷 / 车贷 / 经营贷 / 消费贷）",
                    wan2Text(wan2(b.loanRepayOut)) + " 万元", false));
        }
        rows.add(new LadderRow("＝ 付给外人", wan2Text(paid) + " 万元", true));
        return rows;
    }

    /** 按量级切单位：≥1 亿用亿元，≥1 万用万元，否则元 */
    private static BigDecimal cardUnitDivisor(BigDecimal amount) {
        BigDecimal abs = amount.abs();
        if (abs.compareTo(new BigDecimal("100000000")) >= 0) return new BigDecimal("100000000");
        if (abs.compareTo(new BigDecimal("10000")) >= 0) return new BigDecimal("10000");
        return BigDecimal.ONE;
    }

    private static String cardUnitLabel(BigDecimal amount) {
        BigDecimal abs = amount.abs();
        if (abs.compareTo(new BigDecimal("100000000")) >= 0) return "亿元";
        if (abs.compareTo(new BigDecimal("10000")) >= 0) return "万元";
        return "元";
    }

    private static String inUnit(BigDecimal amount, BigDecimal divisor) {
        BigDecimal value = amount != null ? amount : BigDecimal.ZERO;
        return new DecimalFormat("0.00").format(value.divide(divisor, 2, RoundingMode.HALF_UP));
    }

    private static String cardAmountText(BigDecimal total) {
        if (total == null) return "¥0.00 元";
        return "¥" + inUnit(total, cardUnitDivisor(total)) + " " + cardUnitLabel(total);
    }

    private void updateIncomeExpenseCards(BigDecimal totalIncome, BigDecimal totalExpense) {
        // 主数字与下方口径小字同一单位（亿元/万元/元），两位小数
        totalIncomeLabel.setText(cardAmountText(totalIncome));
        totalExpenseLabel.setText(cardAmountText(totalExpense));

        BigDecimal netFlow = totalIncome.subtract(totalExpense);
        if (netFlow.compareTo(BigDecimal.ZERO) >= 0) {
            totalIncomeFlowLabel.setText("净流入 " + formatCompactAmount(netFlow).substring(1));
            totalIncomeFlowLabel.setForeground(UIConstants.SUCCESS_COLOR);
            totalExpenseFlowLabel.setText(" ");
        } else {
            totalIncomeFlowLabel.setText(" ");
            totalExpenseFlowLabel.setText("净流出 " + formatCompactAmount(netFlow.abs()).substring(1));
            totalExpenseFlowLabel.setForeground(UIConstants.DANGER_COLOR);
        }
    }

    private void generateKeyFindings(Map<String, Integer> anomalyTypeCountMap) {
        findingsPanel.removeAll();
        List<String> findings = new ArrayList<>();

        if (anomalyTypeCountMap != null && !anomalyTypeCountMap.isEmpty()) {
            int totalAnomaly = anomalyTypeCountMap.values().stream().mapToInt(Integer::intValue).sum();
            String topType = null;
            int topCount = 0;
            for (Map.Entry<String, Integer> e : anomalyTypeCountMap.entrySet()) {
                if (e.getValue() > topCount) { topCount = e.getValue(); topType = e.getKey(); }
            }
            if (topType != null && topCount > 0) {
                findings.add(String.format("%s %d 笔（占异常交易 %d%%）", topType, topCount,
                    totalAnomaly > 0 ? (topCount * 100 / totalAnomaly) : 0));
            }
            if (totalAnomaly > 0) {
                findings.add(String.format("共检出 %d 笔异常交易，涉及 %d 种类型", totalAnomaly, anomalyTypeCountMap.size()));
            }
        }

        // 收支缺口结论与「收支缺口」页签同口径：交易类型分类六类净额相加
        if (storedCategorySummary != null) {
            BigDecimal total = storedCategorySummary.netTotal();
            BigDecimal totalWan = total.divide(WAN, 2, RoundingMode.HALF_UP);
            if (total.abs().compareTo(WAN) > 0) {
                findings.add(String.format(
                        "按交易分类六类净额口径（收入类 %s 万、理财类 %s 万、贷款类 %s 万、资金往来 %s 万、消费类 %s 万、待核实 %s 万），差额为%s %.2f 万元",
                        IncomeGapAnalyzer.wan(storedCategorySummary.netOf(
                                com.bankflow.analysis.TransactionCategoryAnalyzer.MAJOR_INCOME)),
                        IncomeGapAnalyzer.wan(storedCategorySummary.netOf(
                                com.bankflow.analysis.TransactionCategoryAnalyzer.MAJOR_WEALTH)),
                        IncomeGapAnalyzer.wan(storedCategorySummary.netOf(
                                com.bankflow.analysis.TransactionCategoryAnalyzer.MAJOR_LOAN)),
                        IncomeGapAnalyzer.wan(storedCategorySummary.netOf(
                                com.bankflow.analysis.TransactionCategoryAnalyzer.MAJOR_TRANSFER)),
                        IncomeGapAnalyzer.wan(storedCategorySummary.netOf(
                                com.bankflow.analysis.TransactionCategoryAnalyzer.MAJOR_CONSUME)),
                        IncomeGapAnalyzer.wan(storedCategorySummary.netOf(
                                com.bankflow.analysis.TransactionCategoryAnalyzer.MAJOR_PENDING)),
                        total.signum() > 0 ? "净流入" : "净流出",
                        totalWan.abs().doubleValue()));
            }
            // 待核实净额与五类构成（现金存取/银行内部户/账户类/对手方缺失/其他未识别）
            PendingBreakdown pending = pendingBreakdown();
            if (pending.total.signum() != 0) {
                findings.add("待核实净额 " + wan(pending.total) + " 万元（"
                        + pending.detailText() + "）");
            }
        }

        if (incomeStatsMap != null && !incomeStatsMap.isEmpty()) {
            Map.Entry<String, CounterpartyStats> top = incomeStatsMap.entrySet().iterator().next();
            double amtWan = top.getValue().getAmount().divide(WAN, 2, RoundingMode.HALF_UP).doubleValue();
            findings.add(String.format("最大收入来源：%s，%.2f 万元（%d 笔）",
                top.getKey(), amtWan, top.getValue().getCount()));
        }
        if (expenseStatsMap != null && !expenseStatsMap.isEmpty()) {
            Map.Entry<String, CounterpartyStats> top = expenseStatsMap.entrySet().iterator().next();
            double amtWan = top.getValue().getAmount().divide(WAN, 2, RoundingMode.HALF_UP).doubleValue();
            findings.add(String.format("最大支出去向：%s，%.2f 万元（%d 笔）",
                top.getKey(), amtWan, top.getValue().getCount()));
        }

        if (collisionResult != null && collisionResult.getCollisionPoints() != null
                && !collisionResult.getCollisionPoints().isEmpty()) {
            // 按当前目标人员过滤碰撞点
            List<com.bankflow.analysis.CollisionAnalyzer.CollisionPoint> filteredPoints = new ArrayList<>();
            if (targetPerson != null && !targetPerson.isEmpty()) {
                for (com.bankflow.analysis.CollisionAnalyzer.CollisionPoint cp : collisionResult.getCollisionPoints()) {
                    for (com.bankflow.analysis.CollisionAnalyzer.CollisionEntry e : cp.getEntries()) {
                        if (targetPerson.equals(e.getSubjectName())) {
                            filteredPoints.add(cp);
                            break;
                        }
                    }
                }
            } else {
                filteredPoints = collisionResult.getCollisionPoints();
            }
            if (!filteredPoints.isEmpty()) {
                int count = filteredPoints.size();
                double maxScore = filteredPoints.stream()
                    .mapToDouble(cp -> cp.getCollisionScore()).max().orElse(0);
                findings.add(String.format("跨主体碰撞关联 %d 组，最高碰撞强度 %.1f", count, maxScore));
            }
        }

        if (findings.isEmpty()) {
            JLabel hint = new JLabel("暂无关键发现");
            hint.setFont(LABEL_FONT);
            hint.setForeground(UIConstants.TEXT_SECONDARY);
            findingsPanel.add(hint);
        } else {
            for (String finding : findings) {
                JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
                row.setBackground(UIConstants.CARD_BG);
                row.setAlignmentX(Component.LEFT_ALIGNMENT);
                row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28)); // 增加行高从24到28
                JLabel bullet = new JLabel("\u2022");
                bullet.setFont(SMALL_BOLD_FONT);
                bullet.setForeground(UIConstants.PRIMARY_COLOR);
                row.add(bullet);
                JLabel text = new JLabel(finding);
                text.setFont(LABEL_FONT);
                text.setForeground(UIConstants.TEXT_PRIMARY);
                row.add(text);
                findingsPanel.add(row);
            }
        }
        findingsPanel.revalidate();
        findingsPanel.repaint();
    }

    private void updateTargetPersonInfo() {
        if (isCompanySubject()) {
            showOverviewCard("enterprise");
            refreshEnterpriseOverview();
            return;
        }
        showOverviewCard("personal");

        targetPersonPanel.removeAll();
        if (targetPerson == null || targetPerson.isEmpty()) {
            JLabel hint = new JLabel("请在左侧选择分析主体");
            hint.setFont(LABEL_FONT);
            hint.setForeground(UIConstants.TEXT_SECONDARY);
            targetPersonPanel.add(hint);
            targetPersonPanel.revalidate();
            targetPersonPanel.repaint();
            return;
        }

        if (allPersonsMap == null) {
            JLabel hint = new JLabel("请在左侧选择分析主体");
            hint.setFont(LABEL_FONT);
            hint.setForeground(UIConstants.TEXT_SECONDARY);
            targetPersonPanel.add(hint);
            targetPersonPanel.revalidate();
            targetPersonPanel.repaint();
            return;
        }
        PersonInfo person = allPersonsMap.get(targetPerson);
        if (person == null) {
            JLabel hint = new JLabel("未找到分析主体信息");
            hint.setFont(LABEL_FONT);
            hint.setForeground(UIConstants.TEXT_SECONDARY);
            targetPersonPanel.add(hint);
            targetPersonPanel.revalidate();
            targetPersonPanel.repaint();
            return;
        }

        // 构建字段列表
        List<String[]> fields = new ArrayList<>();
        
        // 身份证号
        if (person.getIdCard() != null && !person.getIdCard().isEmpty()) {
            fields.add(new String[]{"身份证号", person.getIdCard()});
        }
        
        // 其他属性（精简版）
        String[] fieldNames = {"性别", "民族", "出生日期", "文化程度", "婚姻状况",
            "身高", "从业单位", "户籍地", "籍贯", "曾用名"};
        for (String name : fieldNames) {
            Object val = person.getAttribute(name);
            if (val == null) continue;
            String s = String.valueOf(val);
            if (s.isEmpty() || "null".equalsIgnoreCase(s)) continue;
            fields.add(new String[]{name, s});
        }

        // 检查是否有照片数据
        // 照片解码（ImageIO + 平滑缩放）较重，且切换主体时本方法会被调用多次：按主体名缓存缩放结果，
        // 解码放到后台执行，EDT 只负责把解码好的图标挂到标签上，避免卡住界面
        JLabel photoLabel = null;
        ImageIcon cachedPhoto = photoIconCache.get(targetPerson);
        if (cachedPhoto != null) {
            photoLabel = new JLabel(cachedPhoto);
            photoLabel.setBorder(BorderFactory.createLineBorder(UIConstants.BORDER_LIGHT));
        } else if (!photoDecodeFailed.contains(targetPerson)) {
            Object photoObj = person.getAttribute("照片");
            if (photoObj instanceof byte[] && decodingPhotos.add(targetPerson)) {
                startPhotoDecode(targetPerson, (byte[]) photoObj);
                // 解码期间先占位，解码完成后回填缓存并重绘本卡
                photoLabel = new JLabel("照片加载中…");
                photoLabel.setFont(CAPTION_FONT);
                photoLabel.setForeground(UIConstants.TEXT_SECONDARY);
                photoLabel.setHorizontalAlignment(SwingConstants.CENTER);
                photoLabel.setPreferredSize(new Dimension(120, 150));
                photoLabel.setBorder(BorderFactory.createLineBorder(UIConstants.BORDER_LIGHT));
            }
        }

        if (fields.isEmpty() && photoLabel == null) {
            JLabel hint = new JLabel("无多源身份信息");
            hint.setFont(LABEL_FONT);
            hint.setForeground(UIConstants.TEXT_SECONDARY);
            targetPersonPanel.add(hint);
        } else {
            // 左图右文布局
            JPanel contentPanel = new JPanel(new BorderLayout(12, 0));
            contentPanel.setBackground(UIConstants.CARD_BG);

            // 左侧照片
            if (photoLabel != null) {
                JPanel photoPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
                photoPanel.setBackground(UIConstants.CARD_BG);
                photoPanel.add(photoLabel);
                contentPanel.add(photoPanel, BorderLayout.WEST);
            }

            // 右侧字段信息
            if (!fields.isEmpty()) {
                JPanel gridPanel = new JPanel(new GridLayout(0, 2, 16, 8));
                gridPanel.setBackground(UIConstants.CARD_BG);
                
                for (String[] field : fields) {
                    // 用 BorderLayout 让文本框占满整行剩余宽度：
                    // FlowLayout 下文本框宽度=文本长度，拖拽稍一出边界选区就中断
                    JPanel row = new JPanel(new BorderLayout(6, 0));
                    row.setBackground(UIConstants.CARD_BG);
                    row.setAlignmentX(Component.LEFT_ALIGNMENT);
                    row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28));
                    JLabel bullet = new JLabel("\u2022");
                    bullet.setFont(SMALL_BOLD_FONT);
                    bullet.setForeground(UIConstants.PRIMARY_COLOR);
                    row.add(bullet, BorderLayout.WEST);
                    JTextField label = new JTextField(field[0] + "：" + field[1]);
                    label.setEditable(false);
                    label.setOpaque(false);
                    label.setBorder(null);
                    label.setFont(LABEL_FONT);
                    label.setForeground(UIConstants.TEXT_PRIMARY);
                    row.add(label, BorderLayout.CENTER);
                    gridPanel.add(row);
                }
                
                contentPanel.add(gridPanel, BorderLayout.CENTER);
            }

            targetPersonPanel.add(contentPanel);
        }
        targetPersonPanel.revalidate();
        targetPersonPanel.repaint();
    }

    /**
     * 证件照后台解码：ImageIO 解码与 SMOOTH 缩放都不在 EDT 上执行，
     * 完成后回填缓存并重绘信息卡；同一主体只解码一次，失败后不再重试。
     */
    private void startPhotoDecode(final String personKey, final byte[] photoBytes) {
        // 记录发起解码时的缓存代次，用于识别「案件已切换、缓存已清空」导致的结果作废
        final int generation = photoCacheGeneration;
        SwingWorker<ImageIcon, Void> task = new SwingWorker<ImageIcon, Void>() {
            @Override
            protected ImageIcon doInBackground() {
                try {
                    BufferedImage originalImage = ImageIO.read(new ByteArrayInputStream(photoBytes));
                    if (originalImage == null) return null;
                    // 在后台把懒加载的缩放图真正渲染出来，避免缩放计算落回 EDT
                    int targetW = 120, targetH = 150;
                    BufferedImage scaled = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_ARGB);
                    Graphics2D g = scaled.createGraphics();
                    g.drawImage(originalImage.getScaledInstance(targetW, targetH, Image.SCALE_SMOOTH), 0, 0, null);
                    g.dispose();
                    return new ImageIcon(scaled);
                } catch (Exception e) {
                    return null;
                }
            }

            @Override
            protected void done() {
                ImageIcon icon = null;
                try {
                    icon = get();
                } catch (Exception e) {
                    // 取消/中断：按解码失败处理，不打断信息卡展示
                }
                // 案件已切换（缓存已清空并换代）：丢弃本次结果，避免旧案件照片写进新案件缓存
                if (generation != photoCacheGeneration) return;
                decodingPhotos.remove(personKey);
                if (icon != null) {
                    photoIconCache.put(personKey, icon);
                } else {
                    // 记录失败，避免失败后反复重试
                    photoDecodeFailed.add(personKey);
                }
                updateTargetPersonInfo();
            }
        };
        task.execute();
    }

    /**
     * 企业主体信息卡：市场监管登记信息（法定代表人/注册资本/成立日期/经营范围等）。
     * 与人员卡同一行式风格：bullet + 只读文本框；经营范围单独占整行。
     */
    private boolean isCompanySubject() {
        if (targetPerson == null || targetPerson.isEmpty()) return false;
        if (subjectOrganization != null) return subjectOrganization;
        return companyRegistrationMap.containsKey(CompanyRegistration.cleanName(targetPerson));
    }

    private void showOverviewCard(String card) {
        if (overviewCards != null && overviewHost != null) {
            overviewCards.show(overviewHost, card);
        }
    }

    /**
     * 企业概览：直接复用本页既有 createModernCard()/createCardHeader() 与字体颜色令牌，
     * 不新建独立面板样式。第一排与个人版 KPI 同构，第二排身份卡吸收余量。
     */
    private void refreshEnterpriseOverview() {
        if (enterprisePage == null || !isCompanySubject()) return;
        CompanyRegistration reg = companyRegistrationMap.get(CompanyRegistration.cleanName(targetPerson));
        enterprisePage.removeAll();

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.weightx = 1;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.insets = new Insets(0, 0, 10, 0);

        // 第一排：按内容取高，与个人版三个 KPI 卡等高
        gbc.gridy = 0;
        gbc.weighty = 0;
        enterprisePage.add(buildEnterpriseTopRow(enterpriseMetrics, storedCategorySummary), gbc);

        // 第二排：企业身份卡吃掉剩余高度，地址/经营范围完整显示
        gbc.gridy = 1;
        gbc.weighty = 1;
        gbc.fill = GridBagConstraints.BOTH;
        enterprisePage.add(buildEnterpriseIdentityCard(reg), gbc);

        // 第三排：四张经营指标卡保持按内容取高
        gbc.gridy = 2;
        gbc.weighty = 0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.insets = new Insets(0, 0, 0, 0);
        enterprisePage.add(buildEnterpriseMetricRow(enterpriseMetrics), gbc);

        enterprisePage.revalidate();
        enterprisePage.repaint();
        if (enterpriseMetrics == null && !subjectTransactions.isEmpty()
                && (enterpriseMetricsWorker == null || enterpriseMetricsWorker.isDone())) {
            scheduleEnterpriseMetrics();
        }
    }

    private JPanel buildEnterpriseTopRow(CompanyOperationMetrics metrics,
                                         TransactionCategoryAnalyzer.Summary summary) {
        JPanel row = new JPanel(new GridLayout(1, 3, 10, 0));
        row.setOpaque(false);
        row.add(buildEnterpriseShellCard(metrics));
        row.add(buildEnterpriseFlowCard("总流入", true, summary));
        row.add(buildEnterpriseFlowCard("总流出", false, summary));
        return row;
    }

    /**
     * 壳指数卡：只保留标题与核心数值，结构与个人版风险卡一致
     * （标题 bar + 一行主数值），高度与个人版第一排对齐。
     */
    private JPanel buildEnterpriseShellCard(CompanyOperationMetrics metrics) {
        JPanel card = createModernCard();
        card.setLayout(new BorderLayout(0, 4));
        card.add(createCardHeaderWithEntry("壳指数",
                createCardEntryLabel("查看明细 ›", this::showEnterpriseShellDetail)), BorderLayout.NORTH);

        com.bankflow.analysis.ShellIndexCalculator.Result shell =
                metrics != null ? metrics.shellResult : null;
        String level = shell != null ? shell.getLevel() : "计算中";
        Color levelColor = enterpriseShellColor(level);

        // 与个人版风险卡主数值同字号字重（TITLE_FONT），仅按等级换颜色
        JLabel value = new JLabel(shell != null ? shell.getScore() + " 分 · " + level : level);
        value.setFont(TITLE_FONT);
        value.setForeground(shell != null ? levelColor : UIConstants.TEXT_SECONDARY);
        card.add(value, BorderLayout.CENTER);
        return card;
    }

    /**
     * 收支卡：只保留标题与金额，结构与个人版收支卡一致
     * （主数值 VALUE_SM_FONT + 底部同字号占位），不再显示口径、笔数与净额小字。
     */
    private JPanel buildEnterpriseFlowCard(String title, boolean income,
                                           TransactionCategoryAnalyzer.Summary summary) {
        JPanel card = createModernCard();
        card.setLayout(new BorderLayout(0, 4));
        card.add(createCardHeader(title), BorderLayout.NORTH);

        BigDecimal amount = summary != null
                ? (income ? summary.totalIncome : summary.totalExpense) : null;
        JLabel value = new JLabel(amount != null ? enterpriseWan(amount) + " 万元" : "—");
        value.setFont(VALUE_SM_FONT);
        value.setForeground(income ? UIConstants.SUCCESS_COLOR : UIConstants.DANGER_COLOR);
        card.add(value, BorderLayout.CENTER);

        // 与个人版收支卡底部小字同位置、同字号；留空占位，保证两张卡等高
        JLabel foot = new JLabel(" ");
        foot.setFont(CAPTION_FONT);
        foot.setForeground(UIConstants.TEXT_SECONDARY);
        card.add(foot, BorderLayout.SOUTH);
        return card;
    }

    private JPanel buildEnterpriseIdentityCard(CompanyRegistration reg) {
        JPanel card = createModernCard();
        card.setLayout(new BorderLayout(0, 4));
        card.add(createCardHeader("企业身份"), BorderLayout.NORTH);

        // 与个人版「分析主体信息」一致：圆点 + 「标签：值」同一行，左右两列排布、中间留白。
        // 用 GridBagLayout 而非 GridLayout：GridLayout 会把每行拉成最高行的统一高度，造成行间大片空白。
        JPanel items = new JPanel(new GridBagLayout());
        items.setOpaque(false);
        GridBagConstraints gc = new GridBagConstraints();
        addEnterpriseInfoItem(items, gc, 0, 0, "统一社会信用代码", reg != null ? reg.getCreditCode() : null);
        addEnterpriseInfoItem(items, gc, 1, 0, "法定代表人", reg != null ? reg.getLegalRep() : null);
        addEnterpriseInfoItem(items, gc, 0, 1, "注册资本", reg != null
                ? enterpriseCapital(reg.getRegCapital(), reg.getCapitalCurrency()) : null);
        addEnterpriseInfoItem(items, gc, 1, 1, "实收资本", reg != null
                ? enterpriseMoneyWan(reg.getPaidInCapital()) : null);
        addEnterpriseInfoItem(items, gc, 0, 2, "成立日期", reg != null ? reg.getEstablishDate() : null);
        addEnterpriseInfoItem(items, gc, 1, 2, "经营期限", reg != null
                ? buildPeriod(reg.getPeriodFrom(), reg.getPeriodTo()) : null);
        addEnterpriseInfoItem(items, gc, 0, 3, "经营状态", reg != null ? reg.getStatus() : null);
        addEnterpriseInfoItem(items, gc, 1, 3, "登记机关", reg != null ? reg.getRegAuthority() : null);
        addEnterpriseInfoItem(items, gc, 0, 4, "机构地址", reg != null ? reg.getAddress() : null);

        // 经营范围内容较长：独占最后一行整宽，圆点、标签、内容都从最左起同一行，长文本自然换行
        gc.gridx = 0;
        gc.gridy = 5;
        gc.gridwidth = 2;
        gc.weightx = 1;
        gc.fill = GridBagConstraints.HORIZONTAL;
        gc.anchor = GridBagConstraints.NORTHWEST;
        gc.insets = new Insets(0, 0, 0, 0);
        items.add(buildEnterpriseInfoRow("经营范围", reg != null ? reg.getBusinessScope() : null), gc);

        // 标题占 NORTH；正文再包一层 NORTH，避免正文被拉伸，也避免两个 NORTH 互相覆盖
        JPanel bodyHolder = new JPanel(new BorderLayout());
        bodyHolder.setOpaque(false);
        bodyHolder.add(items, BorderLayout.NORTH);
        card.add(bodyHolder, BorderLayout.CENTER);
        return card;
    }

    /** 企业身份两列中的一项：左右列等宽，列间留白 24px */
    private void addEnterpriseInfoItem(JPanel items, GridBagConstraints gc,
                                       int col, int row, String label, String value) {
        gc.gridx = col;
        gc.gridy = row;
        gc.gridwidth = 1;
        gc.weightx = 1;
        gc.fill = GridBagConstraints.HORIZONTAL;
        gc.anchor = GridBagConstraints.NORTHWEST;
        gc.insets = new Insets(0, col == 0 ? 0 : 12, 8, col == 0 ? 12 : 0);
        items.add(buildEnterpriseInfoRow(label, value), gc);
    }

    /**
     * 企业身份单项：圆点 + 「标签：值」同行，长文本按列宽自然换行，不再另起一行。
     * 字体颜色与个人版「分析主体信息」字段一致（LABEL_FONT / TEXT_PRIMARY）。
     */
    private JPanel buildEnterpriseInfoRow(String label, String value) {
        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.setOpaque(false);
        JLabel bullet = new JLabel("\u2022");
        bullet.setFont(SMALL_BOLD_FONT);
        bullet.setForeground(UIConstants.PRIMARY_COLOR);
        bullet.setVerticalAlignment(SwingConstants.TOP);
        row.add(bullet, BorderLayout.WEST);

        String text = enterpriseClean(value);
        if (text == null) {
            JPanel line = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            line.setOpaque(false);
            JLabel name = new JLabel(label + "：");
            name.setFont(LABEL_FONT);
            name.setForeground(UIConstants.TEXT_PRIMARY);
            line.add(name);
            line.add(enterpriseEmpty());
            row.add(line, BorderLayout.CENTER);
            return row;
        }
        WrapTextArea area = new WrapTextArea(label + "：" + text, UIConstants.TEXT_PRIMARY);
        area.setFont(LABEL_FONT);
        // 列宽由 GridLayout 决定：布局完成后按实际宽度重算行数，长文本自然换行
        area.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                area.applyWidth(area.getWidth());
            }
        });
        // 先按一个合法宽度量一次高度，避免首次布局前只剩单行高度
        area.applyWidth(area.getWidth());
        row.add(area, BorderLayout.CENTER);
        return row;
    }

    private JLabel enterpriseEmpty() {
        JLabel empty = new JLabel("— 空");
        empty.setFont(SMALL_BOLD_FONT);
        empty.setForeground(UIConstants.WARNING_COLOR);
        empty.setOpaque(true);
        empty.setBackground(UIConstants.RISK_MID_BG);
        empty.setBorder(new EmptyBorder(1, 6, 1, 6));
        empty.setHorizontalAlignment(SwingConstants.LEFT);
        return empty;
    }

    private JPanel buildEnterpriseMetricRow(CompanyOperationMetrics metrics) {
        JPanel row = new JPanel(new GridLayout(1, 4, 10, 0));
        row.setOpaque(false);
        row.add(buildEnterpriseRigidCard(metrics));
        row.add(buildEnterpriseCounterpartyCard(metrics));
        row.add(buildEnterpriseRetentionCard(metrics));
        row.add(buildEnterpriseEqualCard(metrics));
        return row;
    }

    private JPanel buildEnterpriseRigidCard(CompanyOperationMetrics metrics) {
        JPanel card = createModernCard();
        card.setLayout(new BorderLayout(0, 4));
        card.add(createCardHeaderWithEntry("刚性支出覆盖",
                createCardEntryLabel("查看明细 ›", this::showEnterpriseRigidDetail)), BorderLayout.NORTH);

        int hits = metrics != null ? metrics.rigidHitCount : 0;
        int missing = CompanyOperationMetrics.RIGID_CATEGORIES.length - hits;
        Color color = missing == 0 ? UIConstants.RISK_LOW_FG
                : missing <= 2 ? UIConstants.RISK_MID_FG : UIConstants.RISK_SEVERE_FG;

        JLabel value = new JLabel(hits + " / " + CompanyOperationMetrics.RIGID_CATEGORIES.length);
        value.setFont(VALUE_SM_FONT);
        value.setForeground(color);
        value.setHorizontalAlignment(SwingConstants.LEFT);

        List<String> missingNames = new ArrayList<>();
        for (int i = 0; i < CompanyOperationMetrics.RIGID_CATEGORIES.length; i++) {
            if (metrics == null || metrics.rigidHits[i] <= 0) {
                missingNames.add(CompanyOperationMetrics.RIGID_CATEGORIES[i][0]);
            }
        }
        JLabel note = new JLabel(missingNames.isEmpty() ? "六类均有对应流水"
                : "缺：" + String.join("、", missingNames));
        note.setFont(CAPTION_FONT);
        note.setForeground(missingNames.isEmpty() ? UIConstants.TEXT_SECONDARY : UIConstants.WARNING_COLOR);
        note.setHorizontalAlignment(SwingConstants.LEFT);

        // 分值 / 缺项说明铺满整行并左对齐，避免 BoxLayout 把内容居中
        JPanel head = new JPanel(new GridBagLayout());
        head.setOpaque(false);
        GridBagConstraints hc = new GridBagConstraints();
        hc.gridx = 0;
        hc.gridy = 0;
        hc.weightx = 1;
        hc.fill = GridBagConstraints.HORIZONTAL;
        hc.anchor = GridBagConstraints.WEST;
        head.add(value, hc);
        hc.gridy = 1;
        hc.insets = new Insets(3, 0, 0, 0);
        head.add(note, hc);

        JPanel tiles = new JPanel(new GridLayout(2, 3, 4, 4));
        tiles.setOpaque(false);
        for (int i = 0; i < CompanyOperationMetrics.RIGID_CATEGORIES.length; i++) {
            boolean hit = metrics != null && metrics.rigidHits[i] > 0;
            JLabel tile = new JLabel(CompanyOperationMetrics.RIGID_CATEGORIES[i][0]);
            tile.setFont(CAPTION_FONT);
            tile.setOpaque(true);
            tile.setBackground(hit ? UIConstants.SECTION_BG : UIConstants.MONEY_OUT_BG);
            tile.setForeground(hit ? UIConstants.TEXT_PRIMARY : UIConstants.MONEY_OUT_FG);
            tile.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(hit ? UIConstants.BORDER_LIGHT : UIConstants.COLLISION_HIT_BORDER),
                    new EmptyBorder(2, 6, 2, 6)));
            tile.setHorizontalAlignment(SwingConstants.LEFT);
            tiles.add(tile);
        }
        // 小格占满卡宽、顶部对齐，不再被纵向拉伸
        JPanel tilesHolder = new JPanel(new BorderLayout());
        tilesHolder.setOpaque(false);
        tilesHolder.add(tiles, BorderLayout.NORTH);

        JPanel body = new JPanel(new BorderLayout(0, 6));
        body.setOpaque(false);
        body.add(head, BorderLayout.NORTH);
        body.add(tilesHolder, BorderLayout.CENTER);
        card.add(body, BorderLayout.CENTER);
        return card;
    }

    private JPanel buildEnterpriseCounterpartyCard(CompanyOperationMetrics metrics) {
        JPanel card = createModernCard();
        card.setLayout(new BorderLayout(0, 4));
        card.add(createCardHeaderWithEntry("前 5 对手方占比",
                createCardEntryLabel("查看明细 ›", this::showEnterpriseCounterpartyDetail)), BorderLayout.NORTH);

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setOpaque(false);
        String ratio = metrics != null ? enterprisePercent(metrics.top5Ratio) : "—";
        JLabel value = new JLabel(ratio);
        value.setFont(VALUE_SM_FONT);
        value.setForeground(metrics != null && metrics.concentrationHigh
                ? UIConstants.WARNING_COLOR : UIConstants.TEXT_PRIMARY);
        value.setAlignmentX(Component.LEFT_ALIGNMENT);
        body.add(value);
        body.add(Box.createVerticalStrut(4));
        body.add(enterpriseDetail("最大单一", metrics != null && metrics.top1Ratio != null
                ? metrics.top1Ratio + "%" : "—"));
        body.add(enterpriseDetail("对手方", metrics != null ? metrics.counterpartyCount + " 个" : "—"));
        body.add(enterpriseDetail("判定", "按前 3 口径：≥80% / 单一 ≥40%"));
        card.add(body, BorderLayout.CENTER);
        return card;
    }

    private JPanel buildEnterpriseRetentionCard(CompanyOperationMetrics metrics) {
        JPanel card = createModernCard();
        card.setLayout(new BorderLayout(0, 4));
        card.add(createCardHeader("资金留存率"), BorderLayout.NORTH);

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setOpaque(false);
        String ratio = metrics != null && metrics.retentionPct != null ? metrics.retentionPct + "%" : "—";
        JLabel value = new JLabel(ratio);
        value.setFont(VALUE_SM_FONT);
        value.setForeground(metrics != null && metrics.retentionLow
                ? UIConstants.MONEY_OUT_FG : UIConstants.MONEY_IN_FG);
        value.setAlignmentX(Component.LEFT_ALIGNMENT);
        body.add(value);
        body.add(Box.createVerticalStrut(4));
        if (metrics != null) {
            body.add(enterpriseDetail("流入", enterpriseWan(metrics.inSum) + " 万"));
            body.add(enterpriseDetail("流出", enterpriseWan(metrics.outSum) + " 万"));
            body.add(enterpriseDetail("净额", (metrics.net().signum() >= 0 ? "+" : "")
                    + enterpriseWan(metrics.net()) + " 万"));
        }
        body.add(enterpriseDetail("口径", "本主体原始流水"));
        card.add(body, BorderLayout.CENTER);
        return card;
    }

    private JPanel buildEnterpriseEqualCard(CompanyOperationMetrics metrics) {
        JPanel card = createModernCard();
        card.setLayout(new BorderLayout(0, 4));
        card.add(createCardHeaderWithEntry("当日等额进出",
                createCardEntryLabel("查看明细 ›", this::showEnterpriseEqualDetail)), BorderLayout.NORTH);

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setOpaque(false);
        int days = metrics != null ? metrics.equalDays.size() : 0;
        JLabel value = new JLabel(days + " 天");
        value.setFont(VALUE_SM_FONT);
        value.setForeground(days >= 3 ? UIConstants.WARNING_COLOR : UIConstants.TEXT_PRIMARY);
        value.setAlignmentX(Component.LEFT_ALIGNMENT);
        body.add(value);
        body.add(Box.createVerticalStrut(4));
        body.add(enterpriseDetail("涉及金额", metrics != null
                ? enterpriseWan(metrics.equalAmount) + " 万" : "—"));
        body.add(enterpriseDetail("判定", "偏差 ≤1% 同额回转"));
        body.add(enterpriseDetail("明细", "日期列表见「查看明细」"));
        card.add(body, BorderLayout.CENTER);
        return card;
    }

    // ==================== 四张经营指标卡「查看明细」弹窗 ====================
    // 复用风险关注「查看依据」弹窗的头部、卡片与滚动结构，仅使用现有字体/颜色令牌。

    private static Color enterpriseShellColor(String level) {
        if ("高度疑似壳".equals(level)) return UIConstants.RISK_SEVERE_FG;
        if ("关注".equals(level)) return UIConstants.RISK_MID_FG;
        return UIConstants.RISK_LOW_FG;
    }

    private void showEnterpriseShellDetail() {
        CompanyOperationMetrics metrics = enterpriseMetrics;
        com.bankflow.analysis.ShellIndexCalculator.Result shell =
                metrics != null ? metrics.shellResult : null;
        List<JComponent> cards = new ArrayList<>();
        if (shell == null) {
            cards.add(enterpriseDetailCard("评分构成", UIConstants.BORDER_LIGHT,
                    Collections.singletonList(enterprisePlainRow("流水或登记信息未就绪"))));
        } else {
            List<JComponent> rows = new ArrayList<>();
            for (String line : shell.getDetailLines()) rows.add(enterprisePlainRow(line));
            cards.add(enterpriseDetailCard("评分构成（含资本匹配、快进快出）",
                    enterpriseShellColor(shell.getLevel()), rows));
        }
        showEnterpriseDetailDialog("壳指数 · 明细",
                shell != null ? shell.getScore() + " 分 · " + shell.getLevel() : "计算中",
                shell != null ? enterpriseShellColor(shell.getLevel()) : UIConstants.TEXT_SECONDARY,
                "评分构成、资本匹配与快进快出明细",
                metrics != null ? "刚性支出覆盖 " + metrics.rigidHitCount + " / "
                        + CompanyOperationMetrics.RIGID_CATEGORIES.length + " 类" : "",
                cards);
    }

    private void showEnterpriseRigidDetail() {
        CompanyOperationMetrics metrics = enterpriseMetrics;
        int total = CompanyOperationMetrics.RIGID_CATEGORIES.length;
        int hits = metrics != null ? metrics.rigidHitCount : 0;
        List<JComponent> rows = new ArrayList<>();
        for (int i = 0; i < total; i++) {
            String name = CompanyOperationMetrics.RIGID_CATEGORIES[i][0];
            boolean hit = metrics != null && metrics.rigidHits[i] > 0;
            String value = hit ? "命中 " + metrics.rigidHits[i] + " 笔 · "
                    + enterpriseWan(metrics.rigidAmount[i]) + " 万元" : "缺失";
            java.util.Set<Integer> sourceRows = hit
                    ? metrics.rigidSourceRows.get(i) : Collections.emptySet();
            rows.add(enterpriseDetailRow(name, value,
                    hit ? UIConstants.TEXT_PRIMARY : UIConstants.WARNING_COLOR,
                    hit ? "查看该类支出流水" : null,
                    hit ? () -> openEnterprisePenetration(null, sourceRows) : null));
        }
        List<JComponent> cards = new ArrayList<>();
        cards.add(enterpriseDetailCard("六类刚性支出（命中 " + hits + " / " + total + "）",
                hits == total ? UIConstants.SUCCESS_COLOR : UIConstants.WARNING_COLOR, rows));
        showEnterpriseDetailDialog("刚性支出覆盖 · 明细",
                hits + " / " + total,
                hits == total ? UIConstants.SUCCESS_COLOR : UIConstants.WARNING_COLOR,
                "工资、社保、公积金、房租、水电、税费",
                "命中行可点击穿透到对应流水", cards);
    }

    private void showEnterpriseCounterpartyDetail() {
        CompanyOperationMetrics metrics = enterpriseMetrics;
        List<JComponent> rows = new ArrayList<>();
        if (metrics != null) {
            int index = 0;
            for (CompanyOperationMetrics.CounterpartyAgg cp : metrics.topCounterparties) {
                index++;
                String value = "流入 " + enterpriseWan(cp.inflow) + " 万 · 流出 "
                        + enterpriseWan(cp.outflow) + " 万 · 占比 "
                        + cp.ratio.stripTrailingZeros().toPlainString() + "%";
                rows.add(enterpriseDetailRow(index + ". " + cp.name, value,
                        UIConstants.TEXT_PRIMARY, "查看该对手方流水",
                        () -> openEnterprisePenetration(cp.name, cp.sourceRows)));
            }
        }
        if (rows.isEmpty()) rows.add(enterprisePlainRow("暂无可分析的对手方"));
        List<JComponent> cards = new ArrayList<>();
        cards.add(enterpriseDetailCard("前 5 名对手方", UIConstants.INFO_COLOR, rows));
        String top5 = metrics != null ? enterprisePercent(metrics.top5Ratio) : "—";
        showEnterpriseDetailDialog("前 5 对手方 · 明细",
                "前 5 合计 " + top5, UIConstants.INFO_COLOR,
                "共 " + (metrics != null ? metrics.counterpartyCount : 0) + " 个对手方",
                "按进出总额降序，占比为该对手方对总量的占比",
                cards);
    }

    private static String enterprisePercent(BigDecimal percent) {
        return percent.stripTrailingZeros().toPlainString() + "%";
    }

    private void showEnterpriseEqualDetail() {
        CompanyOperationMetrics metrics = enterpriseMetrics;
        List<JComponent> rows = new ArrayList<>();
        if (metrics != null) {
            for (LocalDate day : metrics.equalDays) {
                BigDecimal amount = metrics.equalDayAmount.getOrDefault(day, BigDecimal.ZERO);
                java.util.Set<Integer> sourceRows = metrics.equalDayRows.getOrDefault(
                        day, Collections.emptySet());
                rows.add(enterpriseDetailRow(day.toString(),
                        "等额 " + enterpriseWan(amount) + " 万元", UIConstants.TEXT_PRIMARY,
                        "查看该日流水", () -> openEnterprisePenetration(null, sourceRows)));
            }
        }
        if (rows.isEmpty()) rows.add(enterprisePlainRow("暂无当日等额进出"));
        List<JComponent> cards = new ArrayList<>();
        cards.add(enterpriseDetailCard("等额进出日期（" + (metrics != null
                ? metrics.equalDays.size() : 0) + " 天）",
                UIConstants.WARNING_COLOR, rows));
        showEnterpriseDetailDialog("当日等额进出 · 明细",
                (metrics != null ? metrics.equalDays.size() : 0) + " 天",
                UIConstants.WARNING_COLOR,
                "偏差 ≤1% 视为同额回转",
                "日期行可点击穿透到当日流水", cards);
    }

    private void openEnterprisePenetration(String counterparty, java.util.Collection<Integer> rows) {
        if (flowPenetrationHandler == null || rows == null || rows.isEmpty()) return;
        flowPenetrationHandler.open(targetPerson, counterparty, rows);
    }

    /** 明细弹窗外壳：沿用风险关注弹窗的头部层级与滚动结构 */
    private void showEnterpriseDetailDialog(String title, String headline, Color headlineColor,
                                            String summary, String status, List<JComponent> cards) {
        Window owner = SwingUtilities.getWindowAncestor(this);
        JDialog dialog = owner instanceof Frame
                ? new JDialog((Frame) owner, title, false)
                : new JDialog((Dialog) owner, title, false);
        dialog.setResizable(false);

        JPanel head = new JPanel(new BorderLayout(0, 8));
        head.setBackground(UIConstants.CARD_BG);
        head.setBorder(new EmptyBorder(20, 24, 16, 24));
        JLabel level = new JLabel(headline);
        level.setFont(DISPLAY_FONT);
        level.setForeground(headlineColor);
        head.add(level, BorderLayout.NORTH);
        JLabel sum = new JLabel(summary);
        sum.setFont(BODY_BOLD_FONT);
        sum.setForeground(UIConstants.TEXT_SECONDARY);
        head.add(sum, BorderLayout.CENTER);
        JLabel st = new JLabel(status);
        st.setFont(CAPTION_FONT);
        st.setForeground(UIConstants.TEXT_PLACEHOLDER);
        head.add(st, BorderLayout.SOUTH);
        dialog.add(head, BorderLayout.NORTH);

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBackground(UIConstants.CARD_BG);
        body.setBorder(new EmptyBorder(4, 16, 16, 16));
        for (int i = 0; i < cards.size(); i++) {
            if (i > 0) body.add(Box.createVerticalStrut(8));
            cards.get(i).setAlignmentX(Component.LEFT_ALIGNMENT);
            body.add(cards.get(i));
        }
        JScrollPane scroll = new JScrollPane(body);
        scroll.setBorder(null);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.getViewport().setBackground(UIConstants.CARD_BG);
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        dialog.add(scroll, BorderLayout.CENTER);

        // 高度按内容自适应：窗口装饰高度 + 头部 + 内容面板实际高度；下限 320，上限为屏幕可用高度的 85%
        dialog.pack();
        Insets frameInsets = dialog.getInsets();
        int contentHeight = head.getPreferredSize().height + body.getPreferredSize().height + 2;
        int maxHeight = (int) Math.round(GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getMaximumWindowBounds().height * 0.85);
        int windowHeight = Math.max(320, Math.min(maxHeight, contentHeight
                + frameInsets.top + frameInsets.bottom));
        dialog.setSize(920, windowHeight);
        dialog.setLocationRelativeTo(owner);

        dialog.setVisible(true);
        scroll.getViewport().setViewPosition(new Point(0, 0));
    }

    private JPanel enterpriseDetailCard(String title, Color accent, List<JComponent> rows) {
        JPanel card = new JPanel(new BorderLayout(0, 8));
        card.setBackground(UIConstants.CARD_BG);
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 3, 0, 0, accent),
                new EmptyBorder(12, 16, 12, 16)));
        JLabel head = new JLabel(title);
        head.setFont(BODY_BOLD_FONT);
        head.setForeground(UIConstants.TEXT_PRIMARY);
        card.add(head, BorderLayout.NORTH);

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setOpaque(false);
        for (JComponent row : rows) {
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            body.add(row);
        }
        card.add(body, BorderLayout.CENTER);
        return card;
    }

    private JPanel enterpriseDetailRow(String label, String value, Color valueColor,
                                       String tooltip, Runnable action) {
        JPanel row = new JPanel(new BorderLayout(10, 0));
        row.setOpaque(false);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
        JLabel name = new JLabel(label);
        name.setFont(CAPTION_FONT);
        name.setForeground(UIConstants.TEXT_SECONDARY);
        name.setPreferredSize(new Dimension(200, 22));
        JLabel text = new JLabel(value);
        text.setFont(SMALL_FONT);
        text.setForeground(valueColor);
        row.add(name, BorderLayout.WEST);
        row.add(text, BorderLayout.CENTER);
        if (action != null) {
            row.setCursor(new Cursor(Cursor.HAND_CURSOR));
            row.setToolTipText(tooltip);
            MouseAdapter click = new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getButton() == MouseEvent.BUTTON1) action.run();
                }
            };
            row.addMouseListener(click);
            name.addMouseListener(click);
            text.addMouseListener(click);
        }
        return row;
    }

    private JPanel enterprisePlainRow(String text) {
        JPanel row = new JPanel(new BorderLayout());
        row.setOpaque(false);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 22));
        JLabel label = new JLabel(text);
        label.setFont(CAPTION_FONT);
        label.setForeground(UIConstants.TEXT_SECONDARY);
        row.add(label, BorderLayout.WEST);
        return row;
    }

    private JPanel enterpriseDetail(String label, String value) {
        JPanel line = new JPanel(new BorderLayout(8, 0));
        line.setOpaque(false);
        line.setAlignmentX(Component.LEFT_ALIGNMENT);
        line.setMaximumSize(new Dimension(Integer.MAX_VALUE, 18));
        JLabel name = new JLabel(label);
        name.setFont(CAPTION_FONT);
        name.setForeground(UIConstants.TEXT_PLACEHOLDER);
        name.setPreferredSize(new Dimension(60, 18));
        JLabel text = new JLabel(value);
        text.setFont(CAPTION_FONT);
        text.setForeground(UIConstants.TEXT_SECONDARY);
        text.setHorizontalAlignment(SwingConstants.LEFT);
        line.add(name, BorderLayout.WEST);
        line.add(text, BorderLayout.CENTER);
        return line;
    }

    private static String enterpriseClean(String value) {
        if (value == null) return null;
        String text = value.trim();
        return text.isEmpty() || "null".equalsIgnoreCase(text) ? null : text;
    }

    private static String enterpriseMoneyWan(String raw) {
        String value = enterpriseClean(raw);
        if (value == null) return null;
        try {
            return WAN_FMT.format(new BigDecimal(value.replace(",", ""))) + " 万元";
        } catch (NumberFormatException e) {
            return value + " 万元";
        }
    }

    private static String enterpriseCapital(String capital, String currency) {
        String value = enterpriseMoneyWan(capital);
        if (value == null) return null;
        return value + (enterpriseClean(currency) == null ? "" : "（" + currency.trim() + "）");
    }

    private static String enterpriseWan(BigDecimal amount) {
        return amount == null ? "—"
                : WAN_FMT.format(amount.divide(WAN, 2, RoundingMode.HALF_UP));
    }

    private void scheduleEnterpriseMetrics() {
        final int generation = ++enterpriseMetricsGeneration;
        final String person = targetPerson;
        final CompanyRegistration reg = person == null ? null
                : companyRegistrationMap.get(CompanyRegistration.cleanName(person));
        final List<TransactionRecord> data = new ArrayList<>(subjectTransactions);
        enterpriseMetricsWorker = new SwingWorker<CompanyOperationMetrics, Void>() {
            @Override
            protected CompanyOperationMetrics doInBackground() {
                return CompanyOperationMetrics.compute(data, reg);
            }

            @Override
            protected void done() {
                if (isCancelled() || generation != enterpriseMetricsGeneration) return;
                try {
                    enterpriseMetrics = get();
                    if (isCompanySubject() && Objects.equals(person, targetPerson)) {
                        refreshEnterpriseOverview();
                    }
                } catch (Exception e) {
                    com.bankflow.util.BankFlowLogger.error(OverviewTab.class, "企业概览指标计算失败", e);
                }
            }
        };
        enterpriseMetricsWorker.execute();
    }

    private void invalidateEnterpriseMetrics() {
        enterpriseMetricsGeneration++;
        if (enterpriseMetricsWorker != null) enterpriseMetricsWorker.cancel(true);
        enterpriseMetricsWorker = null;
        enterpriseMetrics = null;
    }

    private void renderCompanyInfo(CompanyRegistration reg) {
        List<String[]> fields = new ArrayList<>();
        addIfPresent(fields, "统一社会信用代码", reg.getCreditCode());
        addIfPresent(fields, "法定代表人", reg.getLegalRep());
        String capital = formatCapital(reg.getRegCapital(), reg.getCapitalCurrency());
        addIfPresent(fields, "注册资本", capital);
        String paidIn = reg.getPaidInCapital();
        if (paidIn != null && !paidIn.trim().isEmpty()) {
            paidIn = paidIn.replaceAll("0+$", "").replaceAll("\\.$", "");
            addIfPresent(fields, "实收资本", paidIn + " 万元");
        }
        addIfPresent(fields, "成立日期", reg.getEstablishDate());
        String period = buildPeriod(reg.getPeriodFrom(), reg.getPeriodTo());
        addIfPresent(fields, "经营期限", period);
        addIfPresent(fields, "经营状态", reg.getStatus());
        addIfPresent(fields, "登记机关", reg.getRegAuthority());
        addIfPresent(fields, "机构地址", reg.getAddress());

        JPanel gridPanel = new JPanel(new GridLayout(0, 2, 16, 8));
        gridPanel.setBackground(UIConstants.CARD_BG);
        for (String[] field : fields) {
            gridPanel.add(createInfoRow(field[0], field[1]));
        }

        JPanel contentPanel = new JPanel(new BorderLayout(12, 0));
        contentPanel.setBackground(UIConstants.CARD_BG);
        contentPanel.add(gridPanel, BorderLayout.CENTER);

        // 经营范围通常很长，单独一行放在字段网格下方
        String scope = reg.getBusinessScope();
        if (scope != null && !scope.trim().isEmpty()) {
            JPanel scopeRow = new JPanel(new BorderLayout(6, 0));
            scopeRow.setBackground(UIConstants.CARD_BG);
            JLabel bullet = new JLabel("\u2022");
            bullet.setFont(SMALL_BOLD_FONT);
            bullet.setForeground(UIConstants.PRIMARY_COLOR);
            scopeRow.add(bullet, BorderLayout.WEST);
            JTextArea scopeArea = new JTextArea("经营范围：" + scope.trim());
            scopeArea.setEditable(false);
            scopeArea.setOpaque(false);
            scopeArea.setLineWrap(true);
            scopeArea.setWrapStyleWord(true);
            scopeArea.setFont(LABEL_FONT);
            scopeArea.setForeground(UIConstants.TEXT_PRIMARY);
            scopeRow.add(scopeArea, BorderLayout.CENTER);
            scopeRow.setBorder(new EmptyBorder(4, 0, 0, 0));

            JPanel wrapper = new JPanel();
            wrapper.setLayout(new BoxLayout(wrapper, BoxLayout.Y_AXIS));
            wrapper.setBackground(UIConstants.CARD_BG);
            contentPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
            scopeRow.setAlignmentX(Component.LEFT_ALIGNMENT);
            wrapper.add(contentPanel);
            wrapper.add(scopeRow);
            targetPersonPanel.add(wrapper);
        } else {
            targetPersonPanel.add(contentPanel);
        }
        targetPersonPanel.revalidate();
        targetPersonPanel.repaint();
    }

    private JPanel createInfoRow(String label, String value) {
        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.setBackground(UIConstants.CARD_BG);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28));
        JLabel bullet = new JLabel("\u2022");
        bullet.setFont(SMALL_BOLD_FONT);
        bullet.setForeground(UIConstants.PRIMARY_COLOR);
        row.add(bullet, BorderLayout.WEST);
        JTextField text = new JTextField(label + "：" + value);
        text.setEditable(false);
        text.setOpaque(false);
        text.setBorder(null);
        text.setFont(LABEL_FONT);
        text.setForeground(UIConstants.TEXT_PRIMARY);
        row.add(text, BorderLayout.CENTER);
        return row;
    }

    private static void addIfPresent(List<String[]> fields, String name, String value) {
        if (value == null) return;
        String s = value.trim();
        if (s.isEmpty() || "null".equalsIgnoreCase(s)) return;
        fields.add(new String[]{name, s});
    }

    /** 注册资本原始值常为 "1000.000000" 形式，去尾零后拼接币种说明 */
    private static String formatCapital(String capital, String currency) {
        if (capital == null || capital.trim().isEmpty()) return null;
        String c = capital.trim().replaceAll("0+$", "").replaceAll("\\.$", "");
        String cur = (currency == null || currency.trim().isEmpty()) ? "" : "（" + currency.trim() + "）";
        return c + " 万元" + cur;
    }

    private static String buildPeriod(String from, String to) {
        boolean hasFrom = from != null && !from.trim().isEmpty();
        boolean hasTo = to != null && !to.trim().isEmpty();
        if (!hasFrom && !hasTo) return null;
        return (hasFrom ? from.trim() : "?") + " 至 " + (hasTo ? to.trim() : "?");
    }


    // ==================== 工具方法 ====================

    private String formatCompactAmount(BigDecimal amount) {
        if (amount == null) return "¥0";
        BigDecimal abs = amount.abs();
        double yi = abs.divide(YI, 2, RoundingMode.HALF_UP).doubleValue();
        if (yi >= 1) return String.format("¥%.2f亿", yi);
        double wan = abs.divide(WAN, 2, RoundingMode.HALF_UP).doubleValue();
        if (wan >= 1) return String.format("¥%.2f万", wan);
        DecimalFormat df = new DecimalFormat("#,###");
        return "¥" + df.format(abs);
    }

    private JPanel createMiniStatCard(String title, String value, Color color) {
        JPanel card = new JPanel(new BorderLayout(2, 2));
        card.setBackground(UIConstants.SECTION_BG);
        card.setBorder(BorderFactory.createCompoundBorder(
            new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_SM),
            new EmptyBorder(10, 12, 10, 12)
        ));
        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(UIConstants.SMALL_FONT);
        titleLabel.setForeground(UIConstants.TEXT_SECONDARY);
        card.add(titleLabel, BorderLayout.NORTH);
        JLabel valueLabel = new JLabel(value);
        valueLabel.setFont(UIConstants.PAGE_TITLE_FONT);
        valueLabel.setForeground(color);
        card.add(valueLabel, BorderLayout.CENTER);
        return card;
    }

    private void resetPanel(JPanel panel, String text) {
        panel.removeAll();
        JLabel hint = new JLabel(text);
        hint.setFont(LABEL_FONT);
        hint.setForeground(UIConstants.TEXT_SECONDARY);
        hint.setHorizontalAlignment(SwingConstants.CENTER);
        panel.add(hint);
    }

}
