package com.bankflow.ui.visualization;

import com.bankflow.analysis.AnomalyDetector;
import com.bankflow.analysis.FundFlowAnalyzer.FundPath;
import com.bankflow.analysis.InternalTransferAnalyzer;
import com.bankflow.analysis.RelationshipAnalyzer.Relationship;
import com.bankflow.model.IncomeExpenseResult;
import com.bankflow.model.BankAccountInfo;
import com.bankflow.model.CounterpartyRelation;
import com.bankflow.model.PersonInfo;
import com.bankflow.model.PropertyRecord;
import com.bankflow.model.RelationshipInfo;
import com.bankflow.model.VehicleRecord;
import com.bankflow.analysis.AddressAnalyzer;
import com.bankflow.analysis.IncomeGapAnalyzer;
import com.bankflow.risk.concern.ConcernResult;
import com.bankflow.risk.concern.EvidenceRef;
import com.bankflow.risk.concern.EvidenceType;
import com.bankflow.ui.UIConstants;
import com.bankflow.ui.theme.AppIcons;
import com.bankflow.util.FamilyFlowClassifier;

import javax.swing.*;
import java.util.function.Consumer;
import java.awt.*;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 可视化面板 - 4大页签容器
 * 综合概览 | 人物/企业画像 | 资金流水(4子页签) | 关系与碰撞(最多6子页签)
 */
public class VisualizationPanel extends JPanel {
    private static final Font CHINESE_FONT = UIConstants.CHINESE_FONT;
    private static final Font TITLE_FONT = UIConstants.TITLE_FONT;
    private static final Font LABEL_FONT = UIConstants.LABEL_FONT;

    private JTabbedPane tabbedPane;
    private OverviewTab overviewTab;
    private BankFlowAnalysisTab bankFlowAnalysisTab;
    private RelatedPersonAnalysisTab relatedPersonAnalysisTab;
    private FamilyAssetTab familyAssetTab;
    private CompanyAnalysisTab companyAnalysisTab;
    /** 第2个顶层页签当前是否为企业版（人物画像 ↔ 企业画像 整组替换） */
    private boolean companyTabActive = false;
    private static final int PROFILE_TAB_INDEX = 1;
    /** 顶层页签「关系与碰撞」索引：概览「去向」依据的落点 */
    private static final int RELATED_TAB_INDEX = 3;
    /** 顶层页签「综合概览」索引：跨面板双击穿透跳转后的统一落点 */
    private static final int OVERVIEW_TAB_INDEX = 0;
    /** 顶层页签「资金流水」索引：关注点证据穿透落点 */
    private static final int FLOW_TAB_INDEX = 2;

    // 三态容器：空状态 / 分析中 / 页签内容
    private static final String CARD_EMPTY = "empty";
    private static final String CARD_LOADING = "loading";
    private static final String CARD_TABS = "tabs";
    private final CardLayout cardLayout = new CardLayout();
    private final JPanel cardHost = new JPanel(cardLayout);
    /** 是否已有分析数据（决定分析结束后回到页签还是空状态） */
    private boolean hasData = false;
    private boolean analyzing = false;

    /** 交集分析页签（作为关系与碰撞的子页签） */
    private CollisionAnalysisTab getCollisionTab() {
        return relatedPersonAnalysisTab.getCollisionAnalysisTab();
    }

    // 延迟刷新：存储待更新的数据，仅在页签可见时刷新
    private int mainTabDataVersion = 0;
    private final Map<Component, Integer> mainTabRefreshVersion = new HashMap<>();
    private BigDecimal pendingTotalIncome, pendingTotalExpense, pendingLargeAmountTotal, pendingCashAnomalyTotal, pendingWithdrawAnomalyTotal;
    private Map<String, Integer> pendingAnomalyTypeCountMap;
    private int pendingTransactionCount, pendingLargeAmountCount, pendingAnomalyCount, pendingHighRiskCount;
    private double pendingConcentrationRate;
    private ConcernResult pendingConcernResult;
    private String pendingTargetPerson;
    private Map<String, IncomeExpenseResult.CounterpartyStats> pendingIncomeStatsMap, pendingExpenseStatsMap;
    private List<Map<String, Object>> pendingAccountProfileList;
    private List<Relationship> pendingRelationships;
    /** 交易类型统计大类口径（分析层产出，随人员切换推送） */
    private com.bankflow.analysis.TransactionCategoryAnalyzer.Summary pendingCategorySummary;
    /** 各分析主体留存的分类结果（左侧分析产出），家庭资产页非主体成员工资直接读本人那份 */
    private Map<String, com.bankflow.analysis.TransactionCategoryAnalyzer.Summary> pendingPersonCategorySummaries;
    private List<RelationshipInfo> pendingMultiSourceRelationships;
    private Map<String, List<BankAccountInfo>> pendingBankAccountInfoMap;  // 银行账户信息（定向查询）
    private Map<com.bankflow.model.DataSourceKey, com.bankflow.model.DataSourceStatus> pendingDataSourceStatuses; // 各数据源采集状态
    private List<FundPath> pendingFundPaths;
    private List<AnomalyDetector.AnomalyTransaction> pendingAnomalyTransactions;
    private List<String> pendingHeaders;
    private List<List<String>> pendingRawData;
    private List<com.bankflow.model.TransactionRecord> pendingTransactions;       // 目标人员流水（强类型）
    private List<com.bankflow.model.TransactionRecord> pendingGlobalTransactions; // 全局流水（强类型）
    // 当前主体自身流水：由 AnalysisResultStore.loadPersonAnalysis 统一过滤维护，
    // 经 updateCharts 传入；禁止用全量流水（pendingTransactions/preloadSummaryFlow 数据）代替
    private List<com.bankflow.model.TransactionRecord> pendingSubjectTransactions;
    /** 分析层唯一的收支缺口结果（含对划、理财、保险、五桶拆分），概览/画像只读 */
    private com.bankflow.analysis.IncomeGapAnalyzer.Result pendingIncomeGapResult;

    // 人企任职索引（全量分析完成后一次性推送，切换主体时按名称查表）
    private Map<String, List<com.bankflow.model.CompanyAffiliation>> affiliationByPerson;
    private Map<String, List<com.bankflow.model.CompanyAffiliation>> affiliationByCompany;
    private Map<String, List<com.bankflow.model.CompanyAffiliation>> shareholderByCompany;
    private Map<String, com.bankflow.model.CompanyRegistration> companyRegistrationMap;
    // 左栏「目标人员」名单（时间碰撞页签的人员候选，由 BankFlowUI 推送）
    private List<String> targetPersonNames = new java.util.ArrayList<>();
    private java.util.function.Consumer<String> navigateSubjectCallback;

    static {
        setJFreeChartDefaultFonts();
    }

    private static void setJFreeChartDefaultFonts() {
        org.jfree.chart.StandardChartTheme theme = (org.jfree.chart.StandardChartTheme) org.jfree.chart.ChartFactory.getChartTheme();
        theme.setExtraLargeFont(TITLE_FONT);
        theme.setLargeFont(UIConstants.SUBTITLE_FONT);
        theme.setRegularFont(LABEL_FONT);
        theme.setSmallFont(LABEL_FONT);
        org.jfree.chart.ChartFactory.setChartTheme(theme);
    }

    public VisualizationPanel() {
        com.bankflow.util.TimingLogger.start("vp.init");
        setLayout(new BorderLayout());

        tabbedPane = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
        tabbedPane.setFont(UIConstants.LARGE_FONT);
        // 下划线风格页签（飞书/Ant 风格）
        com.bankflow.ui.theme.UnderlineTabbedPaneUI.apply(tabbedPane);
        setOpaque(false);

        // 1. 概览
        overviewTab = new OverviewTab();
        overviewTab.setEvidenceHandler(this::openConcernEvidence);
        tabbedPane.addTab("综合概览", AppIcons.overview(), overviewTab);

        // 2. 人物画像（企业主体时整组替换为企业画像，位置不变）
        familyAssetTab = new FamilyAssetTab();
        tabbedPane.addTab("人物画像", AppIcons.profile(), familyAssetTab);
        companyAnalysisTab = new CompanyAnalysisTab();
        // 履历时间轴等子页签的明细双击 → 银行流水分析页签的汇总流水定位
        familyAssetTab.setPenetrateCallback(row -> bankFlowAnalysisTab.penetrateSummary(row));
        // 收支缺口「房产/车辆对撞」付款明细双击 → 按原始明细行号在汇总流水定位
        familyAssetTab.setAssetPenetrateCallback(
                (targetPerson, counterparty, rows) ->
                        bankFlowAnalysisTab.showSummaryFlowBySourceRows(targetPerson, counterparty, rows));
        // 家庭资产「工资收入」明细双击 → 按原始明细行号在汇总流水定位（含「无对手方的备注型工资」）
        familyAssetTab.setSalaryPenetrateCallback(
                (targetPerson, rows) ->
                        bankFlowAnalysisTab.showSummaryFlowBySourceRows(targetPerson, null, rows));
        // 家庭资产「理财信息」明细双击（含子类小计、三类总计）→ 同样按原始明细行号定位
        familyAssetTab.setInvestmentPenetrateCallback(
                (targetPerson, rows) ->
                        bankFlowAnalysisTab.showSummaryFlowBySourceRows(targetPerson, null, rows));
        // 家庭资产「存款」明细双击（余额行）→ 按该余额流水的原始明细行号定位
        familyAssetTab.setDepositPenetrateCallback(
                (targetPerson, rows) ->
                        bankFlowAnalysisTab.showSummaryFlowBySourceRows(targetPerson, null, rows));
        // 履历时间轴"可疑对手方"双击 → 按 (目标人员, 对手方) 筛选汇总流水
        familyAssetTab.setFilterByCounterpartyCallback(
                (targetPerson, counterparty, sm, em) ->
                        bankFlowAnalysisTab.showSummaryFlowFiltered(targetPerson, counterparty, sm, em));

        // 3. 资金流水（内含4个子页签）
        bankFlowAnalysisTab = new BankFlowAnalysisTab();
        tabbedPane.addTab("资金流水", AppIcons.flow(), bankFlowAnalysisTab);
        // 企业综合概览四张卡的「查看明细」弹窗 → 行点击按原始明细行号穿透汇总流水
        overviewTab.setFlowPenetrationHandler(
                (subject, counterparty, rows) ->
                        bankFlowAnalysisTab.showSummaryFlowBySourceRows(subject, counterparty, rows));
        // 企业「资金链路」明细双击 → 银行流水分析页签的汇总流水定位（与人员版一致）
        companyAnalysisTab.setLocateCallback(tx -> bankFlowAnalysisTab.locateFundFlowTransaction(tx));

        // 4. 关系与碰撞（人员列表/交集分析/地址碰撞/柜员碰撞/时间碰撞）
        relatedPersonAnalysisTab = new RelatedPersonAnalysisTab();
        tabbedPane.addTab("关系与碰撞", AppIcons.relation(), relatedPersonAnalysisTab);
        // 资金爆发期（企业画像）跨页签共享给关系与碰撞的时间碰撞
        companyAnalysisTab.setBurstShareListener(relatedPersonAnalysisTab::setSharedBursts);
        // 交集分析交易明细双击 → 银行流水分析页签的汇总流水定位
        relatedPersonAnalysisTab.getCollisionAnalysisTab().setPenetrateCallback(row -> bankFlowAnalysisTab.penetrateSummary(row));
        // 交集分析链条箭头点击 → 按双方姓名筛选汇总流水
        relatedPersonAnalysisTab.getCollisionAnalysisTab().setPenetratePairCallback((from, to) -> bankFlowAnalysisTab.showSummaryFlowFiltered(from, to));
        // 柜员碰撞明细双击 → 银行流水分析页签的汇总流水定位
        relatedPersonAnalysisTab.setTellerPenetrateCallback(row -> bankFlowAnalysisTab.penetrateSummary(row));

        // 三态容器：空状态 → 分析中 → 页签内容，避免首次打开面对一排空页签
        cardHost.setOpaque(false);
        cardHost.add(buildEmptyStatePanel(), CARD_EMPTY);
        cardHost.add(buildLoadingPanel(), CARD_LOADING);
        cardHost.add(tabbedPane, CARD_TABS);
        add(cardHost, BorderLayout.CENTER);

        // 页签切换时触发延迟刷新
        tabbedPane.addChangeListener(e -> {
            int idx = tabbedPane.getSelectedIndex();
            if (idx < 0) return;
            Component comp = tabbedPane.getComponentAt(idx);
            if (comp != null) { comp.revalidate(); comp.repaint(); }
            if (comp == overviewTab && overviewTab != null) overviewTab.refreshComponents();
            // 延迟刷新：切换到该页签时检查是否需要更新内容
            Integer lastRefresh = mainTabRefreshVersion.get(comp);
            if (lastRefresh == null || lastRefresh < mainTabDataVersion) {
                refreshVisibleTab();
            }
        });
        com.bankflow.util.TimingLogger.stop("vp.init");
    }

    // ==================== 空状态 / 加载态 ====================

    /** 空状态：居中引导文案，首次使用或清空数据后显示 */
    private JPanel buildEmptyStatePanel() {
        JPanel wrapper = new JPanel(new GridBagLayout());
        wrapper.setOpaque(false);

        JPanel box = new JPanel();
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        box.setOpaque(false);

        JLabel title = new JLabel("尚未加载数据");
        title.setFont(UIConstants.TITLE_FONT);
        title.setForeground(UIConstants.TEXT_PRIMARY);
        title.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel hint = new JLabel("点击左侧「加载数据」选择流水目录，分析完成后在此查看结果");
        hint.setFont(UIConstants.LABEL_FONT);
        hint.setForeground(UIConstants.TEXT_PLACEHOLDER);
        hint.setAlignmentX(Component.CENTER_ALIGNMENT);

        box.add(title);
        box.add(Box.createVerticalStrut(UIConstants.SPACING_SM));
        box.add(hint);
        wrapper.add(box);
        return wrapper;
    }

    /** 加载态：不定进度条 + 提示文案，分析进行中显示 */
    private JPanel buildLoadingPanel() {
        JPanel wrapper = new JPanel(new GridBagLayout());
        wrapper.setOpaque(false);

        JPanel box = new JPanel();
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        box.setOpaque(false);

        JLabel label = new JLabel("正在处理数据，请稍候…");
        label.setFont(UIConstants.LABEL_FONT);
        label.setForeground(UIConstants.TEXT_SECONDARY);
        label.setAlignmentX(Component.CENTER_ALIGNMENT);

        JProgressBar bar = new JProgressBar();
        bar.setIndeterminate(true);
        bar.setBorderPainted(false);
        bar.setPreferredSize(new Dimension(220, 6));
        bar.setAlignmentX(Component.CENTER_ALIGNMENT);

        box.add(label);
        box.add(Box.createVerticalStrut(UIConstants.SPACING_MD));
        box.add(bar);
        wrapper.add(box);
        return wrapper;
    }

    /** 空状态 / 页签内容切换：无数据时显示引导，有数据时显示页签 */
    public void setEmptyState(boolean empty) {
        if (empty) {
            hasData = false;
            analyzing = false;
            cardLayout.show(cardHost, CARD_EMPTY);
        } else if (!analyzing) {
            cardLayout.show(cardHost, CARD_TABS);
        }
        cardHost.revalidate();
        cardHost.repaint();
    }

    /** 处理中状态：true 显示加载态，false 按是否有数据回到页签或空状态 */
    public void setAnalyzing(boolean analyzing) {
        this.analyzing = analyzing;
        if (analyzing) {
            cardLayout.show(cardHost, CARD_LOADING);
        } else if (hasData) {
            cardLayout.show(cardHost, CARD_TABS);
        } else {
            cardLayout.show(cardHost, CARD_EMPTY);
        }
        cardHost.revalidate();
        cardHost.repaint();
    }

    // ==================== 公共API（保持与BankFlowUI的兼容性） ====================

    /**
     * 按主体类型切换第2个顶层页签：人员=人物画像，企业=企业画像。
     * 整组替换，其余页签位置不动，避免肌肉记忆失效。
     */
    public void setSubjectOrganization(boolean organization) {
        overviewTab.setSubjectOrganization(organization);
        if (relatedPersonAnalysisTab != null) relatedPersonAnalysisTab.setSubjectType(organization);
        if (organization == companyTabActive) return;
        companyTabActive = organization;
        Component target = organization ? companyAnalysisTab : familyAssetTab;
        tabbedPane.setComponentAt(PROFILE_TAB_INDEX, target);
        tabbedPane.setTitleAt(PROFILE_TAB_INDEX, organization ? "企业画像" : "人物画像");
        tabbedPane.setIconAt(PROFILE_TAB_INDEX, organization ? AppIcons.company() : AppIcons.profile());
        // 换组后该页签需按最新数据重绘
        mainTabRefreshVersion.remove(target);
        if (tabbedPane.getSelectedIndex() == PROFILE_TAB_INDEX) {
            refreshVisibleTab();
        }
        tabbedPane.revalidate();
        tabbedPane.repaint();
    }

    /**
     * 只替换画像页签组件，不做任何刷新/重绘。
     * 切换主体时用：数据先落到 store，再静默换组件，最后由紧随其后的渲染统一刷新一次，
     * 避免"组件已换、数据还是上一个主体"的陈旧画面闪现。
     */
    public void setSubjectOrganizationQuiet(boolean organization) {
        overviewTab.setSubjectOrganizationQuiet(organization);
        if (relatedPersonAnalysisTab != null) relatedPersonAnalysisTab.setSubjectType(organization);
        if (organization == companyTabActive) return;
        companyTabActive = organization;
        Component target = organization ? companyAnalysisTab : familyAssetTab;
        tabbedPane.setComponentAt(PROFILE_TAB_INDEX, target);
        tabbedPane.setTitleAt(PROFILE_TAB_INDEX, organization ? "企业画像" : "人物画像");
        tabbedPane.setIconAt(PROFILE_TAB_INDEX, organization ? AppIcons.company() : AppIcons.profile());
        mainTabRefreshVersion.remove(target);
    }

    /** 切换到「综合概览」页签（关联面板双击跳转后统一落点） */
    public void selectOverviewTab() {
        if (tabbedPane != null && tabbedPane.getSelectedIndex() != OVERVIEW_TAB_INDEX) {
            tabbedPane.setSelectedIndex(OVERVIEW_TAB_INDEX);
        }
    }

    private void openConcernEvidence(EvidenceRef evidence) {
        ConcernEvidenceRouter.Route route = ConcernEvidenceRouter.parse(evidence, pendingTargetPerson);
        if (route == null) return;
        String person = route.person;
        if (evidence.getType() == EvidenceType.ANOMALY) {
            tabbedPane.setSelectedIndex(FLOW_TAB_INDEX);
            bankFlowAnalysisTab.showAnomalyType(route.anomalyType);
        } else if (evidence.getType() == EvidenceType.INCOME_GAP) {
            tabbedPane.setSelectedIndex(PROFILE_TAB_INDEX);
            familyAssetTab.showIncomeGap(person, route.year);
        } else if (evidence.getType() == EvidenceType.ASSET_PROFILE) {
            tabbedPane.setSelectedIndex(PROFILE_TAB_INDEX);
            familyAssetTab.showFamilyAssets(person);
        } else if (evidence.getType() == EvidenceType.TAX) {
            tabbedPane.setSelectedIndex(PROFILE_TAB_INDEX);
            familyAssetTab.showIncomeGap(person, route.year);
        } else if (evidence.getType() == EvidenceType.SUMMARY_FLOW) {
            tabbedPane.setSelectedIndex(FLOW_TAB_INDEX);
            if ("burstPeriods".equals(route.sourceKey)
                    || route.startMonth != null || route.endMonth != null
                    || route.direction != null || route.counterparty != null) {
                bankFlowAnalysisTab.showSummaryFlowFiltered(person, route.counterparty,
                        route.startMonth, route.endMonth, route.direction);
            } else {
                bankFlowAnalysisTab.showTransactionTypeStatistics();
            }
        }
    }

    public void clearCharts() {
        overviewTab.clearOverview();
        bankFlowAnalysisTab.clearAll();
        relatedPersonAnalysisTab.clearAll();
        familyAssetTab.clearAll();
        companyAnalysisTab.clearAll();
        getCollisionTab().clearAll();
        // 清理数据缓存，避免切换案件后页签经 updateFamilyAssetPanel/updateCollisionAnalysisTab
        // 拿到旧案件的流水数据（各页签 UI 已由上方 clearAll 清空）
        pendingRawData = null;
        pendingTransactions = null;
        pendingGlobalTransactions = null;
        pendingSubjectTransactions = null;
        pendingIncomeGapResult = null;
        pendingConcernResult = null;
        pendingCategorySummary = null;
        pendingPersonCategorySummaries = null;
        pendingHeaders = null;
        setEmptyState(true);
    }

    /** 交易类型统计大类口径：由分析层算好写入 store，界面只负责透传与展示 */
    public void setCategorySummary(com.bankflow.analysis.TransactionCategoryAnalyzer.Summary summary) {
        this.pendingCategorySummary = summary;
        // 立即下发：综合概览的资产摘要会先于「人物画像」页签渲染取值，不能等页签可见才注入
        familyAssetTab.setCategorySummary(summary);
    }

    /** 各分析主体留存的分类结果：家庭资产页按成员姓名取本人那份，不再按姓名扫流水 */
    public void setPersonCategorySummaries(
            Map<String, com.bankflow.analysis.TransactionCategoryAnalyzer.Summary> summaries) {
        this.pendingPersonCategorySummaries = summaries;
        // 同上：概览卡与家庭资产页必须拿到同一批分类结果，不依赖页签渲染顺序
        familyAssetTab.setPersonCategorySummaries(summaries);
    }

    /**
     * 手工分类调整后就地刷新：只更新分类派生数据并刷新当前可见页签，
     * 不重推关联人 / 图表总览 / 碰撞等与分类无关的页签。
     */
    public void refreshCategoryDerived(com.bankflow.analysis.TransactionCategoryAnalyzer.Summary summary,
                                       com.bankflow.analysis.IncomeGapAnalyzer.Result incomeGap,
                                       double concentrationRate,
                                       ConcernResult concernResult) {
        this.pendingCategorySummary = summary;
        this.pendingIncomeGapResult = incomeGap;
        this.pendingConcentrationRate = concentrationRate;
        this.pendingConcernResult = concernResult;
        Map<String, com.bankflow.analysis.TransactionCategoryAnalyzer.Summary> summaries =
                new java.util.LinkedHashMap<>();
        if (pendingPersonCategorySummaries != null) summaries.putAll(pendingPersonCategorySummaries);
        if (pendingTargetPerson != null) summaries.put(pendingTargetPerson, summary);
        this.pendingPersonCategorySummaries = summaries;
        // 概览资产摘要与家庭资产页共用这份分类结果，立即下发，不等页签可见
        familyAssetTab.setCategorySummary(summary);
        familyAssetTab.setPersonCategorySummaries(summaries);
        refreshVisibleTab();
    }

    public void updateCharts(
            BigDecimal totalIncome, BigDecimal totalExpense,
            Map<String, Integer> anomalyTypeCountMap,
            int transactionCount, int largeAmountCount,
            int anomalyCount, int highRiskCount,
            double concentrationRate,
            ConcernResult concernResult,
            String targetPerson,
            Map<String, IncomeExpenseResult.CounterpartyStats> incomeStatsMap,
            Map<String, IncomeExpenseResult.CounterpartyStats> expenseStatsMap,
            List<Map<String, Object>> accountProfileList,
            BigDecimal largeAmountTotal,
            BigDecimal cashAnomalyTotal,
            BigDecimal withdrawAnomalyTotal,
            List<Relationship> relationships,
            List<FundPath> fundPaths,
            List<AnomalyDetector.AnomalyTransaction> anomalyTransactions,
            List<String> headers,
            List<List<String>> rawData,
            List<com.bankflow.model.TransactionRecord> transactions,
            List<RelationshipInfo> multiSourceRelationships,
            List<com.bankflow.model.TransactionRecord> subjectTransactions,
            com.bankflow.analysis.IncomeGapAnalyzer.Result incomeGapResult
    ) {
        // 存储所有数据用于延迟刷新
        pendingTotalIncome = totalIncome; pendingTotalExpense = totalExpense;
        pendingAnomalyTypeCountMap = anomalyTypeCountMap;
        pendingTransactionCount = transactionCount; pendingLargeAmountCount = largeAmountCount;
        pendingAnomalyCount = anomalyCount; pendingHighRiskCount = highRiskCount;
        pendingConcentrationRate = concentrationRate;
        pendingConcernResult = concernResult; pendingTargetPerson = targetPerson;
        // 关系与碰撞：地址文案按主体类型切换，地址碰撞按当前主体过滤
        if (relatedPersonAnalysisTab != null) {
            relatedPersonAnalysisTab.setSubjectType(companyTabActive);
            relatedPersonAnalysisTab.setSubjectName(targetPerson);
        }
        // 收支缺口始终分析左侧目标人员（不随家庭资产页签的成员列表选择变化）
        long faSubjectT0 = System.nanoTime();
        familyAssetTab.setAnalysisSubject(targetPerson);
        com.bankflow.util.TimingLogger.record("click.charts.familyAsset",
                (System.nanoTime() - faSubjectT0) / 1_000_000, "target=" + targetPerson);
        // 将目标人员传递给碰撞分析页签，用于筛选碰撞明细
        getCollisionTab().setTargetPersonFilter(targetPerson);
        pendingIncomeStatsMap = incomeStatsMap; pendingExpenseStatsMap = expenseStatsMap;
        pendingAccountProfileList = accountProfileList;
        pendingLargeAmountTotal = largeAmountTotal; pendingCashAnomalyTotal = cashAnomalyTotal; pendingWithdrawAnomalyTotal = withdrawAnomalyTotal;
        pendingRelationships = relationships; pendingFundPaths = fundPaths;
        pendingAnomalyTransactions = anomalyTransactions; pendingHeaders = headers;
        pendingRawData = rawData;
        pendingTransactions = transactions;
        pendingSubjectTransactions = subjectTransactions;
        pendingIncomeGapResult = incomeGapResult;
        pendingMultiSourceRelationships = multiSourceRelationships;
        // 交叉对照数据源：关联人右键「与目标人员交叉对照」使用全量流水（双腿）
        relatedPersonAnalysisTab.setCrossAnalysisData(transactions);
        mainTabDataVersion++;

        // 碰撞分析是全局数据，加载完线索数据后立即设置深度分析数据
        long collT0 = System.nanoTime();
        updateCollisionAnalysisTab();
        com.bankflow.util.TimingLogger.record("click.charts.collision",
                (System.nanoTime() - collT0) / 1_000_000,
                "globalRows=" + (pendingGlobalTransactions == null ? 0 : pendingGlobalTransactions.size())
                        + " target=" + pendingTargetPerson);

        // 企业主体：数据一到就在后台把「资金爆发」的上下游链路算好，
        // 打开企业画像时直接可看，不用再等一次计算
        if (companyTabActive && pendingTargetPerson != null && pendingGlobalTransactions != null) {
            companyAnalysisTab.setFundFlowSource(pendingGlobalTransactions, pendingTargetPerson);
        }

        // 数据已到：退出加载态，切回页签内容
        hasData = true;
        analyzing = false;
        cardLayout.show(cardHost, CARD_TABS);

        // 只刷新当前可见的页签
        long refreshT0 = System.nanoTime();
        refreshVisibleTab();
        com.bankflow.util.TimingLogger.record("click.charts.refresh",
                (System.nanoTime() - refreshT0) / 1_000_000,
                "tab=" + (tabbedPane.getSelectedIndex() >= 0
                        ? tabbedPane.getTitleAt(tabbedPane.getSelectedIndex()) : "-"));
    }

    /**
     * 页签数据推送隔离：单个页签抛异常只记日志，
     * 避免一处故障中断调用链导致其它页签拿不到数据。
     */
    private static void pushTab(String tabName, Runnable push) {
        try {
            push.run();
        } catch (Throwable t) {
            com.bankflow.util.BankFlowLogger.error(VisualizationPanel.class,
                    "页签数据推送失败（已跳过，不影响其它页签）: " + tabName, t);
        }
    }

    /**
     * 根据当前可见页签刷新对应内容
     */
    private void refreshVisibleTab() {
        int idx = tabbedPane.getSelectedIndex();
        Component comp = (idx >= 0) ? tabbedPane.getComponentAt(idx) : null;

        if (comp == overviewTab) {
            pushTab("综合概览", () -> {
                overviewTab.setCounterpartyStats(pendingIncomeStatsMap, pendingExpenseStatsMap);
                // 按当前目标人员过滤关联关系
                if (pendingMultiSourceRelationships != null && pendingTargetPerson != null) {
                    java.util.List<com.bankflow.model.RelationshipInfo> filtered = new java.util.ArrayList<>();
                    for (com.bankflow.model.RelationshipInfo rel : pendingMultiSourceRelationships) {
                        if (pendingTargetPerson.equals(rel.getFromPerson())) {
                            filtered.add(rel);
                        }
                    }
                    overviewTab.setMultiSourceRelationships(filtered);
                } else {
                    overviewTab.setMultiSourceRelationships(pendingMultiSourceRelationships);
                }
                overviewTab.setTargetPerson(pendingTargetPerson);
                overviewTab.setSubjectOrganization(companyTabActive);
                overviewTab.setSubjectTransactions(pendingSubjectTransactions);
                // 概览只读分析层结果，卡片口径小字与关注点结论同源
                overviewTab.setIncomeGapResult(pendingIncomeGapResult);
                overviewTab.setCategorySummary(pendingCategorySummary);
                overviewTab.updateOverview(pendingTotalIncome, pendingTotalExpense, pendingTransactionCount,
                        pendingLargeAmountCount, pendingAnomalyCount, pendingHighRiskCount,
                        pendingConcentrationRate, pendingConcernResult,
                        pendingAnomalyTypeCountMap);
            });
        } else if (comp == bankFlowAnalysisTab) {
            pushTab("资金流水", () -> {
                bankFlowAnalysisTab.updateAnomalyAnalysis(pendingAnomalyTransactions, pendingTargetPerson,
                        pendingAnomalyTypeCountMap, pendingLargeAmountTotal, pendingCashAnomalyTotal, pendingWithdrawAnomalyTotal, pendingHeaders);
                bankFlowAnalysisTab.updateRelationshipAnalysis(pendingRelationships, pendingTargetPerson, pendingCategorySummary);
                bankFlowAnalysisTab.updateFundFlowTracking(pendingFundPaths);
                bankFlowAnalysisTab.updateAccountProfilePanel(pendingTargetPerson, pendingAccountProfileList);
                // 传递银行账户信息（定向查询数据）
                if (pendingBankAccountInfoMap != null) {
                    bankFlowAnalysisTab.setBankAccountInfoMap(pendingTargetPerson, pendingBankAccountInfoMap);
                }
                // 所有数据存储完毕，统一刷新可见子页签
                bankFlowAnalysisTab.refreshVisibleSubTab();
            });
        } else if (comp == relatedPersonAnalysisTab) {
            // 关系与碰撞：交集分析刷新；企业主体时同步时间碰撞所需数据
            pushTab("关系与碰撞", () -> {
                relatedPersonAnalysisTab.refreshCollisionIfVisible();
                if (companyTabActive && pendingTargetPerson != null) {
                    String cleanName = com.bankflow.model.CompanyRegistration.cleanName(pendingTargetPerson);
                    // 时间碰撞所需数据统一由关系与碰撞承接（原企业画像转发迁出）
                    relatedPersonAnalysisTab.setTimeSubject(pendingTargetPerson);
                    relatedPersonAnalysisTab.setTimeRegistration(companyRegistrationMap != null
                            ? companyRegistrationMap.get(cleanName) : null);
                    relatedPersonAnalysisTab.setTimeTransactions(pendingSubjectTransactions);
                    relatedPersonAnalysisTab.setTimeAffiliations(affiliationByCompany != null
                            ? affiliationByCompany.get(cleanName) : null);
                    relatedPersonAnalysisTab.setTimePersonCandidates(targetPersonNames);
                    // 资金爆发在企业画像页签；这里同步触发爆发期计算，跨页签共享给时间碰撞
                    companyAnalysisTab.setSubject(pendingTargetPerson);
                    companyAnalysisTab.setTransactions(pendingSubjectTransactions);
                }
            });
        } else if (comp == familyAssetTab) {
            pushTab("人物画像", this::updateFamilyAssetTab);
        } else if (comp == companyAnalysisTab) {
            pushTab("企业画像", () -> {
                companyAnalysisTab.setSubject(pendingTargetPerson);
                String cleanName = com.bankflow.model.CompanyRegistration.cleanName(pendingTargetPerson);
                if (pendingSubjectTransactions != null) {
                    companyAnalysisTab.setTransactions(pendingSubjectTransactions);
                }
                // 资金链路：必须传全量流水（跨主体追踪依赖其它主体账户），按企业主体异步计算
                companyAnalysisTab.setFundFlowSource(pendingGlobalTransactions, pendingTargetPerson);
                // 人企任职关系（企业视角）
                if (affiliationByCompany != null && pendingTargetPerson != null) {
                    companyAnalysisTab.setAffiliations(affiliationByCompany.get(cleanName));
                    // 法人股东：持有该企业股权的企业
                    companyAnalysisTab.setShareholders(
                            shareholderByCompany != null ? shareholderByCompany.get(cleanName) : null);
                }
            });
        }
        if (comp != null) {
            mainTabRefreshVersion.put(comp, mainTabDataVersion);
        }
    }

    /**
     * 推送人企任职索引（全量分析完成后调用一次）。
     * 人员侧查 personName，企业侧查 CompanyRegistration.cleanName(企业名)。
     */
    public void setAffiliationIndex(
            Map<String, List<com.bankflow.model.CompanyAffiliation>> byPerson,
            Map<String, List<com.bankflow.model.CompanyAffiliation>> byCompany) {
        this.affiliationByPerson = byPerson;
        this.affiliationByCompany = byCompany;
    }

    /** 法人股东索引：被投资企业清洗名 → 投资企业列表 */
    public void setShareholderIndex(Map<String, List<com.bankflow.model.CompanyAffiliation>> byCompany) {
        this.shareholderByCompany = byCompany;
    }

    /** 左栏「目标人员」名单：关系与碰撞-时间碰撞的人员候选 */
    public void setTargetPersonNames(List<String> names) {
        this.targetPersonNames = names != null ? names : new java.util.ArrayList<>();
        if (relatedPersonAnalysisTab != null) relatedPersonAnalysisTab.setTimePersonCandidates(targetPersonNames);
    }

    /** 关联面板双击跳转分析主体的回调（由 BankFlowUI 注入） */
    public void setNavigateSubjectCallback(java.util.function.Consumer<String> callback) {
        this.navigateSubjectCallback = callback;
        if (familyAssetTab != null) familyAssetTab.setNavigateCallback(callback);
        if (companyAnalysisTab != null) companyAnalysisTab.setNavigateCallback(callback);
        if (relatedPersonAnalysisTab != null) relatedPersonAnalysisTab.setAddressNavigateCallback(callback);
        if (relatedPersonAnalysisTab != null) relatedPersonAnalysisTab.setPlateNavigateCallback(callback);
    }

    private void updateCollisionAnalysisTab() {
        if (pendingGlobalTransactions != null) {
            getCollisionTab().setDeepAnalysisData(pendingGlobalTransactions);
            // 现金柜员碰撞：按当前主体渲染，索引用全量流水一次建好、跨主体复用
            relatedPersonAnalysisTab.updateTellerCollisionData(pendingGlobalTransactions, pendingTargetPerson);
        }
    }

    private void updateFamilyAssetTab() {
        // 分类结果由 setCategorySummary/setPersonCategorySummaries 在推送数据时立即下发，
        // 综合概览的资产摘要与家庭资产页因此共用同一份 Summary，不随页签先后变化
        familyAssetTab.setAuthoritativeGap(pendingTargetPerson, pendingIncomeGapResult);
        familyAssetTab.setAnalysisSubject(pendingTargetPerson);
        if (pendingTransactions != null) {
            familyAssetTab.setTransactions(pendingTransactions);
        }
        // 人企任职关系（人员视角）
        if (affiliationByPerson != null) {
            familyAssetTab.setAffiliations(affiliationByPerson.get(pendingTargetPerson));
        }
        // 履历时间轴按身份证号绑定同名账户
        familyAssetTab.setBankAccountInfoMap(pendingBankAccountInfoMap);
        // 推送履历时间轴叠加所需的异常上下文（目标人员 + 其异常交易）
        long resumeT0 = System.nanoTime();
        familyAssetTab.setResumeAnomalyContext(pendingTargetPerson, pendingAnomalyTransactions);
        com.bankflow.util.TimingLogger.record("click.familyAsset.resumeTimeline",
                (System.nanoTime() - resumeT0) / 1_000_000,
                "target=" + pendingTargetPerson + " anomalies="
                        + (pendingAnomalyTransactions == null ? 0 : pendingAnomalyTransactions.size()));
    }

    /** 人事档案上传按钮开关：加载/分析进行中置灰，完成后启用 */
    public void setResumeUploadEnabled(boolean enabled) {
        if (familyAssetTab != null) familyAssetTab.setResumeUploadEnabled(enabled);
    }

    /** 设置各数据源采集状态（未采集/已采集为空/解析失败），供人物画像空表格提示 */
    public void setDataSourceStatuses(Map<com.bankflow.model.DataSourceKey, com.bankflow.model.DataSourceStatus> statuses) {
        this.pendingDataSourceStatuses = statuses;
        if (familyAssetTab != null) familyAssetTab.setDataSourceStatuses(statuses);
    }

    /**
     * 预加载汇总流水数据（全量分析完成后调用，无需等待用户点击具体人员）
     */
    public void preloadSummaryFlow(List<List<String>> rawData, List<String> headers,
                                    List<com.bankflow.model.TransactionRecord> transactions) {
        this.pendingRawData = rawData;
        this.pendingHeaders = headers;
        this.pendingTransactions = transactions;
        mainTabDataVersion++;
        // 数据已缓存，弹窗打开时按需加载
        bankFlowAnalysisTab.updateSummaryFlow(rawData, headers);
    }

    /**
     * 显示汇总流水弹窗
     */
    public void showSummaryFlowDialog() {
        bankFlowAnalysisTab.showSummaryFlowDialog();
    }

    /**
     * 按 deduplicatedData 数据行号定位汇总流水（0 基、不含表头）。
     */
    public void penetrateSummaryByIndex(int sourceRowIndex) {
        bankFlowAnalysisTab.penetrateSummaryByIndex(sourceRowIndex);
    }

    /**
     * 设置汇总流水的异常行风险等级Map，用于汇总流水表格高亮
     */
    public void setAnomalyRowRiskMap(Map<Integer, String> anomalyRowRiskMap) {
        bankFlowAnalysisTab.setAnomalyRowRiskMap(anomalyRowRiskMap);
    }

    /**
     * 设置银行账户信息（从银行定向查询数据源解析）
     */
    public void setBankAccountInfoMap(Map<String, List<BankAccountInfo>> bankAccountInfoMap) {
        this.pendingBankAccountInfoMap = bankAccountInfoMap;
        if (familyAssetTab != null) familyAssetTab.setBankAccountInfoMap(bankAccountInfoMap);
    }

    public void updatePersonList(List<String> names) {
        relatedPersonAnalysisTab.updatePersonList(names);
    }

    public void updatePersonListFull(List<PersonInfo> persons) {
        relatedPersonAnalysisTab.updatePersonListFull(persons);
    }

    public void setCounterpartyRelations(Map<String, List<CounterpartyRelation>> relations) {
        relatedPersonAnalysisTab.setCounterpartyRelations(relations);
        // 碰撞页签的关联人数据仅用于深度分析，碰撞结果由外部直接传入
        getCollisionTab().setCounterpartyRelations(relations);
        overviewTab.setCounterpartyRelations(relations);
    }

    public void updateCollisionResult(com.bankflow.analysis.CollisionAnalyzer.CollisionResult result) {
        getCollisionTab().updateCollisionPanel(result);
        overviewTab.setCollisionResult(result);
    }

    /**
     * 分析完成后立即设置深度分析数据，避免点击深度分析时提示"请先加载银行流水"
     */
    public void updateCollisionResult(com.bankflow.analysis.CollisionAnalyzer.CollisionResult result,
                                       List<List<String>> rawData, List<String> headers,
                                       List<com.bankflow.model.TransactionRecord> transactions) {
        getCollisionTab().updateCollisionPanel(result);
        overviewTab.setCollisionResult(result);
        // 缓存全局流水数据，供碰撞分析深度分析使用（与目标人员流水分开）
        this.pendingGlobalTransactions = transactions;
        this.pendingHeaders = headers;
        updateCollisionAnalysisTab();
    }

    /**
     * @param legalRepName 企业主体的法定代表人姓名（null 表示当前主体是人员，按个人口径展示）
     * @param legalRepInCase 法人是否在案件数据中
     */
    public void updateFamilyAssetSummary(int propertyCount, BigDecimal totalArea, int vehicleCount,
                                         String legalRepName, boolean legalRepInCase) {
        // 企业主体时工资/理财按法定代表人口径查询；人员主体按自身
        String owner = legalRepName != null ? legalRepName : pendingTargetPerson;
        BigDecimal salaryAmount = familyAssetTab.getPersonSalaryTotal(owner);
        BigDecimal investmentAmount = familyAssetTab.getPersonInvestmentTotal(owner);
        boolean hasInvestRecord = familyAssetTab.hasPersonInvestmentRecord(owner);
        overviewTab.updateFamilyAssetSummary(propertyCount, totalArea, vehicleCount, salaryAmount, investmentAmount, hasInvestRecord,
                legalRepName, legalRepInCase);
    }

    public void setAllPersonsMap(Map<String, PersonInfo> personsMap) {
        relatedPersonAnalysisTab.setAllPersonsMap(personsMap);
        overviewTab.setAllPersonsMap(personsMap);
    }

    /** 企业登记信息（市场监管统一社会信用代码），综合概览的企业主体信息卡使用 */
    public void setCompanyRegistrations(Map<String, com.bankflow.model.CompanyRegistration> map) {
        this.companyRegistrationMap = map;
        overviewTab.setCompanyRegistrations(map);
    }

    public void setAllPersonsByIdCard(Map<String, PersonInfo> personsByIdCard) {
        relatedPersonAnalysisTab.setAllPersonsByIdCard(personsByIdCard);
    }

    public void setFamilyMemberMap(Map<String, String> familyMap) {
        bankFlowAnalysisTab.setFamilyMemberMap(familyMap);
    }

    /** 手工分类调整保存后就地刷新当前主体分类的回调（透传给资金流水页签） */
    public void setManualCategoryChangedCallback(
            java.util.function.BiConsumer<List<com.bankflow.model.TransactionRecord>, String> callback) {
        bankFlowAnalysisTab.setManualCategoryChangedCallback(callback);
    }

    /** 供外部获取汇总流水弹窗 owner 等引用 */
    public BankFlowAnalysisTab getBankFlowAnalysisTab() {
        return bankFlowAnalysisTab;
    }

    /**
     * 设置汇总流水"生成Excel"按钮回调（透传给BankFlowAnalysisTab）
     */
    public void setSummaryGenerateCallback(Runnable callback) {
        bankFlowAnalysisTab.setGenerateCallback(callback);
    }

    /**
     * 导出用：当前汇总流水表格视图可见行对应的模型行号（按视图顺序）；null=整表恒等顺序。
     */
    public int[] snapshotSummaryVisibleRowsForExport() {
        return bankFlowAnalysisTab.snapshotSummaryVisibleRowsForExport();
    }

    /**
     * 设置汇总流水"打开目录"按钮回调
     */
    public void setSummaryOpenDirCallback(Runnable callback) {
        bankFlowAnalysisTab.setOpenDirCallback(callback);
    }

    /**
     * 绑定关联人详情"查看汇总流水"回调
     */
    public void bindRelatedPersonSummaryFlow() {
        relatedPersonAnalysisTab.setSummaryFlowCallback(() -> {
            String targetPerson = relatedPersonAnalysisTab.getCurrentPersonName();
            String counterparty = relatedPersonAnalysisTab.getCurrentCounterpartyName();
            if (targetPerson != null && !targetPerson.isEmpty() && counterparty != null && !counterparty.isEmpty()) {
                bankFlowAnalysisTab.showSummaryFlowFiltered(targetPerson, counterparty);
            }
        });
    }

    /**
     * 设置汇总流水"生成Excel"按钮启用状态
     */
    public void setSummaryGenerateButtonEnabled(boolean enabled) {
        bankFlowAnalysisTab.setGenerateButtonEnabled(enabled);
    }

    public void showPersonCounterparties(String personName) {
        relatedPersonAnalysisTab.showPersonCounterparties(personName);
    }

    public void updateFamilyAssetPanel(List<String> subjectList, List<PropertyRecord> filteredProps,
            List<VehicleRecord> filteredVehs, List<RelationshipInfo> familyRels,
            List<com.bankflow.model.TaxIncomeRecord> taxIncomes) {
        // 确保transactions已设置（薪资检测依赖它）
        if (pendingTransactions != null) {
            familyAssetTab.setTransactions(pendingTransactions);
        }
        familyAssetTab.setDataSourceStatuses(pendingDataSourceStatuses);
        long faT0 = System.nanoTime();
        familyAssetTab.updateFamilyAssetPanel(subjectList, filteredProps, filteredVehs, familyRels, taxIncomes);
        com.bankflow.util.TimingLogger.record("click.familyAsset.setSubject",
                (System.nanoTime() - faT0) / 1_000_000,
                "subjects=" + (subjectList == null ? 0 : subjectList.size())
                        + " props=" + (filteredProps == null ? 0 : filteredProps.size())
                        + " vehs=" + (filteredVehs == null ? 0 : filteredVehs.size()));
    }

    /**
     * 设置地址碰撞分析数据：只推给「关系与碰撞 → 地址碰撞/地址聚集」唯一实例。
     */
    public void setAddressCollisionData(List<AddressAnalyzer.AddressCollisionResult> collisions,
                                         List<PropertyRecord> properties,
                                         List<AddressAnalyzer.AddressEntry> addresses) {
        if (relatedPersonAnalysisTab != null) {
            relatedPersonAnalysisTab.setAddressCollisionData(collisions, properties, addresses);
        }
    }

    /**
     * 设置车牌碰撞数据：只推给「关系与碰撞 → 车牌碰撞」唯一实例。
     */
    public void setPlateCollisionData(
            List<com.bankflow.analysis.PlateCollisionAnalyzer.PlateCollisionResult> collisions,
            List<com.bankflow.analysis.PlateCollisionAnalyzer.PlateEntry> entries) {
        if (relatedPersonAnalysisTab != null) {
            relatedPersonAnalysisTab.setPlateCollisionData(collisions, entries);
        }
    }
}
