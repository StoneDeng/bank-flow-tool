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

    // 风险评估
    private JLabel riskLevelLabel;
    private JLabel riskScoreLabel;
    private JProgressBar riskProgressBar;

    // 收支
    private JLabel totalIncomeLabel;
    private JLabel totalIncomeFlowLabel;
    private JLabel totalExpenseLabel;
    private JLabel totalExpenseFlowLabel;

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
        topRow.add(createFlowCard("总收入", true));
        topRow.add(createFlowCard("总支出", false));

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

        // 标题栏
        card.add(createCardHeader("风险评估"), BorderLayout.NORTH);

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
        return card;
    }

    private JPanel createFlowCard(String title, boolean isIncome) {
        // 与「风险评估」及其他卡片同一内边距，标题距上/左保持一致
        JPanel card = createModernCard();
        card.setLayout(new BorderLayout(0, 4));

        // 标题栏
        card.add(createCardHeader(title), BorderLayout.NORTH);

        // 金额显示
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

    private void updateIncomeExpenseCards(BigDecimal totalIncome, BigDecimal totalExpense) {
        totalIncomeLabel.setText(formatCompactAmount(totalIncome));
        totalExpenseLabel.setText(formatCompactAmount(totalExpense));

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
