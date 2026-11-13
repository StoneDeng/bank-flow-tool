package com.bankflow.ui.visualization;

import com.bankflow.analysis.CollisionAnalyzer.CollisionResult;
import com.bankflow.model.IncomeExpenseResult.CounterpartyStats;
import com.bankflow.model.CompanyRegistration;
import com.bankflow.model.CounterpartyRelation;
import com.bankflow.model.PersonInfo;
import com.bankflow.model.RelationshipInfo;
import com.bankflow.risk.RiskEvaluator;
import com.bankflow.risk.RiskLevel;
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
 * 第1行：风险评估横幅（全宽）
 * 第2行：总收入 | 总支出（2列）
 * 第3行：关键发现（全宽，紧凑列表）
 * 第4行：个人资产情况 | 关键关联人TOP5（2列）
 */
public class OverviewTab extends JPanel {

    /** 风险卡入口文案与配色：中性灰蓝，不与主题蓝、等级橙抢重心 */
    private static final String RISK_ENTRY_TEXT = "查看依据 ›";
    private static final Color RISK_ENTRY_COLOR = new Color(0x5C, 0x6B, 0x7D);
    private static final Color RISK_ENTRY_HOVER_COLOR = new Color(0x33, 0x3D, 0x4A);

    // 风险评估
    private JLabel riskLevelLabel;
    private JLabel riskScoreLabel;
    private JLabel riskExplainLink;
    private JProgressBar riskProgressBar;
    /** 当前风险评分结果（用于"看依据"弹窗） */
    private RiskEvaluator.RiskAssessment storedRiskAssessment;

    // 收支
    private JLabel totalIncomeLabel;
    private JLabel totalIncomeFlowLabel;
    private JLabel totalExpenseLabel;
    private JLabel totalExpenseFlowLabel;
    /** 卡片口径提示：标题行右侧显示「剔除后」金额，完整拆分放悬停提示（与弹窗同一分析接口现值） */
    private JLabel totalIncomeNote;
    private JLabel totalExpenseNote;
    /** 本人账户间划转与理财申赎金额（流入/流出侧），由 VisualizationPanel 用 InternalTransferAnalyzer 现算后传入 */
    private BigDecimal deductionPairIn;
    private BigDecimal deductionWealthIn;
    private BigDecimal deductionPairOut;
    private BigDecimal deductionWealthOut;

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

        // ===== 第1行：风险评估 + 总收入 + 总支出 =====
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

        add(pageScroll, BorderLayout.CENTER);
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
        decorator.setPreferredSize(new Dimension(4, 16));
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

        // 内容区
        JPanel contentPanel = new JPanel(new BorderLayout(0, 2));
        contentPanel.setBackground(UIConstants.CARD_BG);
        
        // 风险等级和分数
        JPanel valueRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        valueRow.setBackground(UIConstants.CARD_BG);
        
        riskLevelLabel = new JLabel("未评估");
        riskLevelLabel.setFont(TITLE_FONT);
        riskLevelLabel.setForeground(UIConstants.TEXT_SECONDARY);
        valueRow.add(riskLevelLabel);

        riskScoreLabel = new JLabel("0分");
        riskScoreLabel.setFont(TITLE_FONT);
        riskScoreLabel.setForeground(UIConstants.PRIMARY_COLOR);
        valueRow.add(riskScoreLabel);

        contentPanel.add(valueRow, BorderLayout.NORTH);

        // 进度条
        riskProgressBar = new JProgressBar(0, 100);
        riskProgressBar.setPreferredSize(new Dimension(0, 4)); // 更细的进度条
        riskProgressBar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 4));
        riskProgressBar.setValue(0);
        riskProgressBar.setBackground(UIConstants.BORDER_LIGHT);
        riskProgressBar.setForeground(UIConstants.PRIMARY_COLOR);
        riskProgressBar.setBorderPainted(false);
        riskProgressBar.setStringPainted(false);
        contentPanel.add(riskProgressBar, BorderLayout.SOUTH);
        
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
        decorator.setPreferredSize(new Dimension(4, 16));
        titleGroup.add(decorator);

        JLabel titleLabel = new JLabel("风险评估");
        titleLabel.setFont(SUBTITLE_FONT);
        titleLabel.setForeground(UIConstants.TEXT_PRIMARY);
        titleLabel.setBorder(new EmptyBorder(0, 8, 0, 0));
        titleGroup.add(titleLabel);
        header.add(titleGroup, BorderLayout.WEST);

        riskExplainLink = new JLabel(RISK_ENTRY_TEXT);
        riskExplainLink.setFont(CAPTION_FONT);
        riskExplainLink.setForeground(RISK_ENTRY_COLOR);
        riskExplainLink.setCursor(new Cursor(Cursor.HAND_CURSOR));
        riskExplainLink.setToolTipText("查看分析结论、资金叙事与评分依据");
        riskExplainLink.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) showRiskExplainDialog();
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                riskExplainLink.setForeground(RISK_ENTRY_HOVER_COLOR);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                riskExplainLink.setForeground(RISK_ENTRY_COLOR);
            }
        });
        header.add(riskExplainLink, BorderLayout.EAST);
        return header;
    }

    /**
     * 风险卡整卡可点：手型光标 + 入口文字悬停变色（底色始终纯白），点击打开同一弹窗；
     * 卡片内若出现可交互控件则跳过，避免吞掉其自身操作；回车/空格同样可开。
     */
    private void installRiskCardInteraction(final JPanel card) {
        card.setFocusable(true);
        card.getAccessibleContext().setAccessibleName("风险评估，查看依据");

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
        if (c != riskExplainLink && !isCardInteractiveControl(c)) {
            c.addMouseListener(opener);
            c.setCursor(new Cursor(Cursor.HAND_CURSOR));
        }
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) bindRiskCardOpen(child, opener);
        }
    }

    /** 卡片内可能有自带交互语义的控件：不接管其鼠标事件 */
    private static boolean isCardInteractiveControl(Component c) {
        return c instanceof AbstractButton || c instanceof JComboBox
                || c instanceof JTextField || c instanceof JTextArea
                || c instanceof JTable || c instanceof JList
                || c instanceof JScrollBar || c instanceof JScrollPane;
    }

    private JPanel createFlowCard(String title, boolean isIncome) {
        // 与「风险评估」及其他卡片同一内边距，标题距上/左保持一致
        JPanel card = createModernCard();
        card.setLayout(new BorderLayout(0, 4));

        // 标题栏：口径提示与标题同一行右侧，不新增行高
        JPanel header = createCardHeader(title);
        JLabel note = new JLabel(" ");
        note.setFont(CAPTION_FONT);
        note.setForeground(UIConstants.TEXT_SECONDARY);
        note.setBorder(new EmptyBorder(0, 10, 0, 0));
        header.add(note);
        card.add(header, BorderLayout.NORTH);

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
            totalIncomeNote = note;
        } else {
            totalExpenseLabel = valueLabel;
            totalExpenseFlowLabel = flowLabel;
            totalExpenseNote = note;
        }
        return card;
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
            RiskEvaluator.RiskAssessment riskAssessment,
            Map<String, Integer> anomalyTypeCountMap) {

        this.storedTotalIncome = totalIncome != null ? totalIncome : BigDecimal.ZERO;
        this.storedTotalExpense = totalExpense != null ? totalExpense : BigDecimal.ZERO;

        updateRiskDashboard(riskAssessment);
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
        this.targetPerson = person;
    }

    /** 企业登记信息（市场监管统一社会信用代码），企业主体的信息卡优先使用 */
    public void setCompanyRegistrations(Map<String, CompanyRegistration> map) {
        this.companyRegistrationMap = map != null ? map : new LinkedHashMap<>();
        updateTargetPersonInfo();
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
        deductionPairIn = deductionWealthIn = deductionPairOut = deductionWealthOut = null;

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

    private void updateRiskDashboard(RiskEvaluator.RiskAssessment assessment) {
        this.storedRiskAssessment = assessment;
        if (riskExplainLink != null) {
            boolean available = assessment != null;
            riskExplainLink.setForeground(available
                    ? UIConstants.PRIMARY_COLOR : UIConstants.TEXT_PLACEHOLDER);
            riskExplainLink.setCursor(new Cursor(available ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
            riskExplainLink.setToolTipText(available
                    ? "查看分析结论、资金叙事与评分依据" : "暂无评估结果");
        }
        if (assessment == null) {
            riskLevelLabel.setText("未评估");
            riskLevelLabel.setForeground(UIConstants.TEXT_SECONDARY);
            riskScoreLabel.setText("0分");
            riskScoreLabel.setForeground(UIConstants.TEXT_SECONDARY);
            riskProgressBar.setValue(0);
            riskProgressBar.setForeground(UIConstants.TEXT_SECONDARY);
            return;
        }
        int score = assessment.getScore();
        riskScoreLabel.setText(score + "分");
        riskScoreLabel.setForeground(UIConstants.PRIMARY_COLOR);
        riskProgressBar.setValue(score);
        RiskLevel level = assessment.getLevel();
        switch (level) {
            case LOW:
                riskLevelLabel.setText("低风险");
                riskLevelLabel.setForeground(UIConstants.SUCCESS_COLOR);
                riskProgressBar.setForeground(UIConstants.SUCCESS_COLOR);
                break;
            case MEDIUM:
                riskLevelLabel.setText("中等风险");
                riskLevelLabel.setForeground(UIConstants.WARNING_COLOR);
                riskProgressBar.setForeground(UIConstants.WARNING_COLOR);
                break;
            case HIGH:
                riskLevelLabel.setText("高风险");
                riskLevelLabel.setForeground(UIConstants.STAR_ORANGE);
                riskProgressBar.setForeground(UIConstants.STAR_ORANGE);
                break;
            case CRITICAL:
                riskLevelLabel.setText("极高风险");
                riskLevelLabel.setForeground(UIConstants.DANGER_COLOR);
                riskProgressBar.setForeground(UIConstants.DANGER_COLOR);
                break;
        }
    }

    // ==================== 风险评分依据弹窗 ====================

    private void showRiskExplainDialog() {
        RiskEvaluator.RiskAssessment assessment = storedRiskAssessment;
        if (assessment == null) return;

        List<RiskEvaluator.RiskPoint> hitPoints = new ArrayList<>();
        List<RiskEvaluator.RiskPoint> missedPoints = new ArrayList<>();
        for (RiskEvaluator.RiskPoint point : assessment.getRiskPoints()) {
            if (point.isHit()) hitPoints.add(point); else missedPoints.add(point);
        }
        // 说明：按因子得分排序（权重在引擎内部，界面不换算，故不称"贡献度"）
        Collections.sort(hitPoints, new Comparator<RiskEvaluator.RiskPoint>() {
            @Override
            public int compare(RiskEvaluator.RiskPoint a, RiskEvaluator.RiskPoint b) {
                return Integer.compare(b.getScore(), a.getScore());
            }
        });

        Window owner = SwingUtilities.getWindowAncestor(this);
        JDialog dialog;
        if (owner instanceof Frame) {
            dialog = new JDialog((Frame) owner, "分析结论与依据", false);
        } else if (owner instanceof Dialog) {
            dialog = new JDialog((Dialog) owner, "分析结论与依据", false);
        } else {
            dialog = new JDialog((Frame) null, "分析结论与依据", false);
        }
        dialog.setSize(780, 700);
        dialog.setMinimumSize(new Dimension(700, 520));
        dialog.setLocationRelativeTo(owner);

        // ===== 第一层：分数与档位（固定不滚动） =====
        JPanel head = new JPanel();
        head.setLayout(new BoxLayout(head, BoxLayout.Y_AXIS));
        head.setBackground(UIConstants.CARD_BG);
        head.setBorder(new EmptyBorder(18, 24, 12, 24));
        head.setAlignmentX(Component.LEFT_ALIGNMENT);
        final List<WrapTextArea> wrapLabels = new ArrayList<>();

        JPanel scoreRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        scoreRow.setBackground(UIConstants.CARD_BG);
        scoreRow.setAlignmentX(Component.LEFT_ALIGNMENT);

        Color levelColor = levelColor(assessment.getLevel());
        JLabel scoreLabel = new JLabel(String.valueOf(assessment.getScore()));
        scoreLabel.setFont(DISPLAY_FONT.deriveFont(Font.BOLD, 30f));
        scoreLabel.setForeground(levelColor);
        scoreRow.add(scoreLabel);

        JLabel scoreUnit = new JLabel("分");
        scoreUnit.setFont(SMALL_FONT);
        scoreUnit.setForeground(UIConstants.TEXT_SECONDARY);
        scoreUnit.setBorder(new EmptyBorder(10, 0, 0, 0));
        scoreRow.add(scoreUnit);

        JLabel levelLabel = new JLabel(assessment.getLevel().getDescription());
        levelLabel.setFont(SMALL_BOLD_FONT);
        levelLabel.setForeground(levelColor);
        levelLabel.setBorder(new EmptyBorder(9, 4, 0, 0));
        scoreRow.add(levelLabel);

        JLabel scoreHint = new JLabel("分数由因子加权得出，结论不计分");
        scoreHint.setFont(CAPTION_FONT);
        scoreHint.setForeground(UIConstants.TEXT_PLACEHOLDER);
        scoreHint.setBorder(new EmptyBorder(10, 12, 0, 0));
        scoreRow.add(scoreHint);
        head.add(scoreRow);
        head.add(Box.createVerticalStrut(8));

        // ===== 评分依据开关：紧跟首屏分数判断，展开后的明细仍在其下方 =====
        final JPanel scoreContent = new JPanel();
        scoreContent.setLayout(new BoxLayout(scoreContent, BoxLayout.Y_AXIS));
        scoreContent.setBackground(UIConstants.CARD_BG);
        scoreContent.setAlignmentX(Component.LEFT_ALIGNMENT);
        scoreContent.setVisible(false);

        final String collapsedText = "展开评分依据（命中 " + hitPoints.size() + " · 未命中 "
                + missedPoints.size() + "）  ›";
        final String expandedText = "收起评分依据  ⌃";
        final JButton toggleButton = new JButton(collapsedText);
        toggleButton.setFont(SMALL_BOLD_FONT);
        toggleButton.setForeground(UIConstants.PRIMARY_COLOR);
        toggleButton.setBackground(UIConstants.CARD_BG);
        toggleButton.setBorder(new EmptyBorder(4, 0, 4, 0));
        toggleButton.setContentAreaFilled(false);
        toggleButton.setFocusPainted(false);
        toggleButton.setCursor(new Cursor(Cursor.HAND_CURSOR));
        toggleButton.setHorizontalAlignment(SwingConstants.LEFT);

        JPanel scoreToggle = new JPanel(new BorderLayout());
        scoreToggle.setBackground(UIConstants.CARD_BG);
        scoreToggle.setBorder(new EmptyBorder(4, 24, 8, 24));
        scoreToggle.setAlignmentX(Component.LEFT_ALIGNMENT);
        scoreToggle.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        scoreToggle.add(toggleButton, BorderLayout.WEST);
        head.add(scoreToggle);

        dialog.add(head, BorderLayout.NORTH);

        // ===== 可滚动区：评分依据明细 → 资金叙事时间线 → 支撑事实 =====
        JPanel body = new ReflowBodyPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBackground(UIConstants.CARD_BG);

        body.add(scoreContent);

        if (hitPoints.isEmpty()) {
            scoreContent.add(hintRow("本主体未命中任何风险因子"));
        } else {
            for (RiskEvaluator.RiskPoint point : hitPoints) {
                scoreContent.add(hitRow(point));
            }
        }
        if (!missedPoints.isEmpty()) {
            scoreContent.add(sectionTitle("未命中因子（" + missedPoints.size() + "，0 分，未计入总分）"));
            for (RiskEvaluator.RiskPoint point : missedPoints) {
                scoreContent.add(missedRow(point));
            }
        }

        toggleButton.addActionListener(e -> {
            boolean show = !scoreContent.isVisible();
            scoreContent.setVisible(show);
            toggleButton.setText(show ? expandedText : collapsedText);
            body.revalidate();
            body.repaint();
        });

        // ===== 资金叙事时间线：按阶段分段展示陈述、关键数字与口径 =====
        List<RiskEvaluator.Narrative> narratives = assessment.getNarratives();
        body.add(sectionTitle("资金叙事时间线"));

        WrapTextArea phaseRuleLabel = new WrapTextArea(RiskEvaluator.phaseRuleDescription(),
                UIConstants.TEXT_PLACEHOLDER);
        phaseRuleLabel.setFont(CAPTION_FONT);
        phaseRuleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        phaseRuleLabel.setBorder(new EmptyBorder(0, 24, 6, 24));
        body.add(phaseRuleLabel);
        wrapLabels.add(phaseRuleLabel);

        if (narratives == null || narratives.isEmpty()) {
            body.add(hintRow("暂无可陈述的资金叙事"));
        } else {
            for (int i = 0; i < narratives.size(); i++) {
                body.add(narrativeCard(i + 1, narratives.get(i), wrapLabels));
            }
        }

        // ===== 支撑事实：按时间回溯到原始流水/资产登记 =====
        List<RiskEvaluator.FactRow> facts = supportFacts(assessment);
        body.add(sectionTitle("支撑事实"));
        if (facts.isEmpty()) {
            body.add(hintRow("暂无可回溯的支撑事实"));
        } else {
            body.add(factTable(facts));
        }

        final JScrollPane scroll = new JScrollPane(body);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(UIConstants.CARD_BG);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        // 文本在组件内换行，不靠横向滚动条兜底
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);

        final JViewport viewport = scroll.getViewport();
        final Runnable reflow = () -> {
            int width = viewport.getWidth() - 48;
            if (width <= 0) return;
            for (WrapTextArea label : wrapLabels) {
                label.applyWidth(width);
            }
        };
        viewport.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                reflow.run();
            }
        });

        dialog.add(scroll, BorderLayout.CENTER);
        // 打开即在顶部：焦点给固定头部，不让正文滚动区成为初始焦点
        head.setFocusable(true);
        dialog.setVisible(true);
        SwingUtilities.invokeLater(() -> {
            reflow.run();
            resetScrollToTop(viewport, scroll);
            head.requestFocusInWindow();
            // 首次布局稳定后再归零一次，兜住正文内部组件的延迟定位
            SwingUtilities.invokeLater(() -> resetScrollToTop(viewport, scroll));
        });
    }

    /** 视口归零：视图坐标与滚动条值一起复位，避免只改其一 */
    private static void resetScrollToTop(JViewport viewport, JScrollPane scroll) {
        viewport.setViewPosition(new Point(0, 0));
        if (scroll.getVerticalScrollBar() != null) {
            scroll.getVerticalScrollBar().setValue(0);
        }
    }

    private static Color levelColor(RiskLevel level) {
        if (level == null) return UIConstants.TEXT_SECONDARY;
        switch (level) {
            case CRITICAL: return UIConstants.DANGER_COLOR;
            case HIGH: return UIConstants.STAR_ORANGE;
            case MEDIUM: return UIConstants.WARNING_COLOR;
            default: return UIConstants.SUCCESS_COLOR;
        }
    }

    /**
     * 自适应宽度的文本块：按组件实际宽度换行，宽度随弹窗视口重排。
     * 窗口变窄时自动折行，变宽时重新利用空间，不依赖横向滚动条。
     */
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

        /**
         * 只读折行文本不参与滚动定位：默认 DefaultCaret 首次布局时的可见性调整
         * 会逐级冒泡到外层 JScrollPane，把弹窗视口滚到光标所在段落（打开即居中）。
         */
        @Override
        public void scrollRectToVisible(Rectangle rect) {
            // 有意吞掉，正文滚动只由用户驱动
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
            prefHeight = super.getPreferredSize().height;
        }
    }

    /** 纵向滚动内容容器：宽度始终跟随视口，文本按实际可用宽度折行 */
    private static class ReflowBodyPanel extends JPanel implements Scrollable {
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 16;
        }
        @Override public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return Math.max(16, visibleRect.height - 40);
        }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    /** 资金叙事卡片：序号 + 标题 / 主陈述 / 关键数字 / 口径，靠留白与细分隔线分层 */
    private JComponent narrativeCard(int index, RiskEvaluator.Narrative narrative,
                                     List<WrapTextArea> wrapLabels) {
        JPanel card = new JPanel();
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBackground(UIConstants.CARD_BG);
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, UIConstants.BORDER_LIGHT),
                new EmptyBorder(12, 24, 14, 24)));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel title = new JLabel(String.format("%02d", index) + "　" + narrative.getTitle());
        title.setFont(SMALL_BOLD_FONT);
        title.setForeground(UIConstants.PRIMARY_COLOR);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(title);
        card.add(Box.createVerticalStrut(6));

        String statement = sanitizeRiskText(narrative.getStatement());
        if (!statement.isEmpty()) {
            WrapTextArea statementLabel = new WrapTextArea(statement, UIConstants.TEXT_PRIMARY);
            statementLabel.setFont(SMALL_FONT);
            statementLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            card.add(statementLabel);
            wrapLabels.add(statementLabel);
        }

        List<String> metrics = narrative.getMetrics();
        if (metrics != null && !metrics.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String metric : metrics) {
                if (sb.length() > 0) sb.append("　·　");
                sb.append(sanitizeRiskText(metric));
            }
            WrapTextArea metricLabel = new WrapTextArea("关键数字　" + sb,
                    UIConstants.TEXT_SECONDARY);
            metricLabel.setFont(CAPTION_FONT);
            metricLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            metricLabel.setBorder(new EmptyBorder(6, 0, 0, 0));
            card.add(metricLabel);
            wrapLabels.add(metricLabel);
        }

        String caliber = sanitizeRiskText(narrative.getCaliber());
        if (!caliber.isEmpty()) {
            WrapTextArea caliberLabel = new WrapTextArea("口径　" + caliber,
                    UIConstants.TEXT_PLACEHOLDER);
            caliberLabel.setFont(CAPTION_FONT);
            caliberLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            caliberLabel.setBorder(new EmptyBorder(4, 0, 0, 0));
            card.add(caliberLabel);
            wrapLabels.add(caliberLabel);
        }
        return card;
    }

    /** 支撑事实：合并各维度引用的流水与资产登记，按时间回溯，去重后只保留一张表 */
    private static List<RiskEvaluator.FactRow> supportFacts(RiskEvaluator.RiskAssessment assessment) {
        List<RiskEvaluator.FactRow> rows = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (RiskEvaluator.MainIssue issue : assessment.getMainIssues()) {
            for (RiskEvaluator.FactRow fact : issue.getFacts()) {
                String key = fact.getTime() + "|" + fact.getDirection() + "|" + fact.getAmount()
                        + "|" + fact.getCounterparty() + "|" + fact.getRowIndex();
                if (seen.add(key)) rows.add(fact);
            }
        }
        Collections.sort(rows, new Comparator<RiskEvaluator.FactRow>() {
            @Override
            public int compare(RiskEvaluator.FactRow a, RiskEvaluator.FactRow b) {
                String ta = "—".equals(a.getTime()) || a.getTime() == null ? "9999" : a.getTime();
                String tb = "—".equals(b.getTime()) || b.getTime() == null ? "9999" : b.getTime();
                return ta.compareTo(tb);
            }
        });
        return rows;
    }

    /** 证据表：只保留发现需要的列，行高随证据笔数自适应，不出现横向滚动 */
    private JComponent factTable(List<RiskEvaluator.FactRow> facts) {
        String[] columns = {"时间", "方向", "标记", "金额（元）", "对象"};
        DefaultTableModel model = new DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable table = new JTable(model);
        styleDataTable(table);
        table.setFillsViewportHeight(true);
        table.getColumnModel().getColumn(0).setPreferredWidth(110);
        table.getColumnModel().getColumn(1).setPreferredWidth(40);
        table.getColumnModel().getColumn(2).setPreferredWidth(80);
        table.getColumnModel().getColumn(3).setPreferredWidth(110);
        table.getColumnModel().getColumn(4).setPreferredWidth(170);

        javax.swing.table.DefaultTableCellRenderer amountRenderer =
                new javax.swing.table.DefaultTableCellRenderer();
        amountRenderer.setHorizontalAlignment(SwingConstants.RIGHT);
        table.getColumnModel().getColumn(3).setCellRenderer(amountRenderer);

        javax.swing.table.DefaultTableCellRenderer tagRenderer =
                new javax.swing.table.DefaultTableCellRenderer();
        tagRenderer.setHorizontalAlignment(SwingConstants.CENTER);
        table.getColumnModel().getColumn(2).setCellRenderer(tagRenderer);

        DecimalFormat amountFormat = new DecimalFormat("#,##0.00");
        int rows = 0;
        if (facts != null) {
            for (RiskEvaluator.FactRow fact : facts) {
                model.addRow(new Object[]{
                        fact.getTime(),
                        fact.getDirection(),
                        fact.getTag() != null ? fact.getTag() : "—",
                        fact.getAmount() != null ? amountFormat.format(fact.getAmount()) : "—",
                        fact.getCounterparty()
                });
                rows++;
            }
        }

        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, UIConstants.BORDER_LIGHT));
        int height = Math.min(300, 34 + rows * 26);
        scroll.setPreferredSize(new Dimension(560, height));
        scroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
        scroll.setAlignmentX(Component.LEFT_ALIGNMENT);
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        return scroll;
    }

    private static String money(BigDecimal amount) {
        return new DecimalFormat("#,##0.00").format(amount != null ? amount : BigDecimal.ZERO);
    }

    private static JComponent sectionTitle(String text) {
        JLabel label = new JLabel(text);
        label.setFont(SMALL_BOLD_FONT);
        label.setForeground(UIConstants.TEXT_SECONDARY);
        label.setBorder(new EmptyBorder(14, 24, 6, 24));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private static JComponent hintRow(String text) {
        JLabel label = new JLabel(text);
        label.setFont(CAPTION_FONT);
        label.setForeground(UIConstants.TEXT_PLACEHOLDER);
        label.setBorder(new EmptyBorder(4, 24, 10, 24));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    /** 命中因子：因子名 + 得分 + 档位 + 规则描述 + 中性化处理提示 */
    private JComponent hitRow(RiskEvaluator.RiskPoint point) {
        JPanel row = new JPanel(new BorderLayout(12, 0));
        row.setBackground(UIConstants.CARD_BG);
        row.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, UIConstants.BORDER_LIGHT),
                new EmptyBorder(10, 20, 10, 20)));
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));

        JPanel textCol = new JPanel();
        textCol.setLayout(new BoxLayout(textCol, BoxLayout.Y_AXIS));
        textCol.setBackground(UIConstants.CARD_BG);

        JLabel name = new JLabel(point.getType() + "　" + point.getScore() + " 分");
        name.setFont(BODY_BOLD_FONT);
        name.setForeground(UIConstants.TEXT_PRIMARY);
        name.setAlignmentX(Component.LEFT_ALIGNMENT);
        textCol.add(name);

        String desc = sanitizeRiskText(point.getDescription());
        if (!desc.isEmpty()) {
            JLabel descLabel = new JLabel("<html><div style='width:340px'>" + escapeHtml(desc) + "</div></html>");
            descLabel.setFont(SMALL_FONT);
            descLabel.setForeground(UIConstants.TEXT_SECONDARY);
            descLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            textCol.add(Box.createVerticalStrut(3));
            textCol.add(descLabel);
        }

        JLabel hint = new JLabel(neutralHint(point.getSeverity()));
        hint.setFont(CAPTION_FONT);
        hint.setForeground(UIConstants.TEXT_PLACEHOLDER);
        hint.setAlignmentX(Component.LEFT_ALIGNMENT);
        textCol.add(Box.createVerticalStrut(3));
        textCol.add(hint);

        JLabel tag = new JLabel(severityTag(point.getSeverity()));
        tag.setFont(CAPTION_FONT);
        tag.setForeground(severityColor(point.getSeverity()));
        tag.setVerticalAlignment(SwingConstants.TOP);

        row.add(textCol, BorderLayout.CENTER);
        row.add(tag, BorderLayout.EAST);
        return row;
    }

    /** 未命中因子：置灰单行 */
    private JComponent missedRow(RiskEvaluator.RiskPoint point) {
        String name = point.getType() + " · 未命中（0 分）";
        JLabel label = new JLabel(name);
        label.setFont(CAPTION_FONT);
        label.setForeground(UIConstants.TEXT_PLACEHOLDER);
        label.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, UIConstants.BORDER_LIGHT),
                new EmptyBorder(8, 20, 8, 20)));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private static String severityTag(int severity) {
        switch (severity) {
            case 4: return "高（≥15 分）";
            case 3: return "中高（8–14 分）";
            case 2: return "中（4–7 分）";
            case 1: return "低（1–3 分）";
            default: return "未命中";
        }
    }

    private static Color severityColor(int severity) {
        switch (severity) {
            case 4: return UIConstants.DANGER_COLOR;
            case 3: return UIConstants.STAR_ORANGE;
            case 2: return UIConstants.PRIMARY_COLOR;
            default: return UIConstants.SUCCESS_COLOR;
        }
    }

    /** 中性化处理提示：只讲复核动作，不做定性、不给处置结论 */
    private static String neutralHint(int severity) {
        switch (severity) {
            case 4: return "处理提示：优先复核该因子对应的流水区间";
            case 3: return "处理提示：复核该因子对应的流水区间";
            case 2: return "处理提示：可结合原始流水抽查核对";
            default: return "处理提示：记录备查，结合其他因子综合判断";
        }
    }

    private static final String[] BANNED_WORDS = {"涉嫌", "疑似", "行贿", "受贿", "洗钱", "违法", "犯罪", "移送"};

    /** 白名单：丢弃含定性/处置措辞的分句，只保留规则命中与数字 */
    private static String sanitizeRiskText(String text) {
        if (text == null || text.trim().isEmpty()) return "";
        String[] parts = text.split("[，,；;。]");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            String piece = part.trim();
            if (piece.isEmpty()) continue;
            boolean banned = false;
            for (String word : BANNED_WORDS) {
                if (piece.contains(word)) { banned = true; break; }
            }
            if (banned) continue;
            if (sb.length() > 0) sb.append("，");
            sb.append(piece);
        }
        return sb.toString();
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /**
     * 卡片口径小字所需的剔除金额（流入/流出侧的本人账户间划转、理财申赎）。
     * 取自 InternalTransferAnalyzer 现值，与弹窗首屏、收支缺口页同一口径。
     */
    public void setTransferDeduction(BigDecimal pairIn, BigDecimal wealthIn,
                                     BigDecimal pairOut, BigDecimal wealthOut) {
        this.deductionPairIn = pairIn;
        this.deductionWealthIn = wealthIn;
        this.deductionPairOut = pairOut;
        this.deductionWealthOut = wealthOut;
        updateDeductionNotes();
    }

    private void updateDeductionNotes() {
        applyDeductionNote(totalIncomeNote, storedTotalIncome, deductionPairIn, deductionWealthIn, "理财申赎");
        applyDeductionNote(totalExpenseNote, storedTotalExpense, deductionPairOut, deductionWealthOut, "理财申购");
    }

    /**
     * 标题行右侧只显示「剔除后」金额（11px，与主数字同单位，不新增行高）；
     * 「含本人账户间划转…、理财申赎…」拆分放悬停提示，保证窄窗口不裁字、卡片高度不变。
     */
    private void applyDeductionNote(JLabel label, BigDecimal total, BigDecimal pair, BigDecimal wealth, String wealthLabel) {
        if (label == null) return;
        if (total == null || total.signum() == 0 || pair == null || wealth == null) {
            label.setText(" ");
            label.setToolTipText(null);
            return;
        }
        BigDecimal divisor = cardUnitDivisor(total);
        String unit = cardUnitLabel(total);
        BigDecimal net = total.subtract(pair).subtract(wealth);
        String netText = inUnit(net, divisor) + " " + unit;
        label.setText("剔除后 " + netText);
        label.setToolTipText("<html>含本人账户间划转（含同卡对倒） " + inUnit(pair, divisor) + " " + unit
                + "<br>" + wealthLabel + " " + inUnit(wealth, divisor) + " " + unit
                + "<br>剔除后 " + netText + "</html>");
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
        updateDeductionNotes();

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

        BigDecimal net = storedTotalIncome.subtract(storedTotalExpense);
        if (net.abs().compareTo(WAN) > 0) {
            double diffWan = net.abs().divide(WAN, 2, RoundingMode.HALF_UP).doubleValue();
            if (net.compareTo(BigDecimal.ZERO) < 0) {
                findings.add(String.format("总支出超出总收入 %.2f 万元，存在资金缺口", diffWan));
            } else {
                findings.add(String.format("总收入超出总支出 %.2f 万元，存在大额资金沉淀", diffWan));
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

        // 企业主体：优先展示市场监管登记信息（统一社会信用代码定向查询）
        CompanyRegistration reg = companyRegistrationMap.get(CompanyRegistration.cleanName(targetPerson));
        if (reg != null) {
            renderCompanyInfo(reg);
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
