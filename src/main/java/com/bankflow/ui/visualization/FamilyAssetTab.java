package com.bankflow.ui.visualization;

import com.bankflow.model.DataSourceKey;
import com.bankflow.model.DataSourceStatus;
import com.bankflow.model.RelationshipInfo;
import com.bankflow.model.BankAccountInfo;
import com.bankflow.model.PropertyRecord;
import com.bankflow.model.TaxIncomeRecord;
import com.bankflow.model.VehicleRecord;
import com.bankflow.model.TransactionRecord;
import com.bankflow.analysis.AccountIdentityResolver;
import com.bankflow.analysis.IncomeGapAnalyzer;
import com.bankflow.ui.UIConstants;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.JTableHeader;
import java.awt.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;

import static com.bankflow.ui.visualization.TabUIHelper.*;

/**
 * 人物画像页签（原：家庭资产分析）
 * 子页签：家庭资产、履历时间轴、关联企业、收支缺口
 */
public class FamilyAssetTab extends JPanel {

    private JList<String> familyPersonList;
    private DefaultListModel<String> familyPersonListModel;
    private JPanel familyStatCardsPanel;
    private JPanel familyContentPanel;

    // 家庭资产数据
    private List<PropertyRecord> familyProperties;
    private List<VehicleRecord> familyVehicles;
    /** 银行账户信息（按姓名分组）：卡号 → 证件号，存款口径据此区分同名不同人 */
    private Map<String, List<BankAccountInfo>> bankAccountInfoMap = new LinkedHashMap<>();
    /** 各数据源采集状态；用于把“未采集/解析失败”与“确实没有”区分开 */
    private Map<DataSourceKey, DataSourceStatus> dataSourceStatuses = new HashMap<>();
    private Map<String, RelationshipInfo> familyRelationMap;
    private List<String> familySelectedSubjects;

    /** 分类结果：本人姓名匹配时，工资 KPI/明细表改读 SUB_SALARY，并补「无对手方的备注型工资」行 */
    private com.bankflow.analysis.TransactionCategoryAnalyzer.Summary categorySummary;
    /** 各分析主体已留存的分类结果（键为姓名归一化后），非主体成员工资直接读其本人那份 */
    private Map<String, com.bankflow.analysis.TransactionCategoryAnalyzer.Summary> personCategorySummaries
            = new LinkedHashMap<>();
    /** 工资明细行双击穿透：按（目标人员, 原始明细行号集合）在汇总流水定位 */
    private java.util.function.BiConsumer<String, List<Integer>> salaryPenetrateCallback;
    /** 理财明细行（含子类小计、三类总计）双击穿透：按（目标人员, 原始明细行号集合）在汇总流水定位 */
    private java.util.function.BiConsumer<String, List<Integer>> investmentPenetrateCallback;
    /** 存款明细行双击穿透：按余额行的原始明细行号在汇总流水定位 */
    private java.util.function.BiConsumer<String, List<Integer>> depositPenetrateCallback;
    /** 详情区小节标题（按渲染顺序），KPI 卡点击时按标题前缀定位 */
    private final List<String> sectionTitles = new ArrayList<>();
    /** 与 sectionTitles 一一对应的组件下标（小节之间夹着 separator/strut，不能按序号直接推算） */
    private final List<Integer> sectionLocations = new ArrayList<>();
    /** 无对手方但按备注/摘要等识别出的工资行显示名 */
    private static final String NO_COUNTERPARTY_SALARY_LABEL = "无对手方的备注型工资";
    /** 无对手方但按备注等识别出的理财行显示名 */
    private static final String NO_COUNTERPARTY_FINANCE_LABEL = "无对手方的备注型理财";
    /** 存款小节“最后一笔交易日期”展示格式 */
    private static final DateTimeFormatter DEPOSIT_DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    /** 全案流水：透传给履历时间轴，并用于收支缺口日志 */
    private List<TransactionRecord> transactions;

    // 子页签
    private JTabbedPane subTabbedPane;
    private ResumeTimelineTab resumeTimelineTab;
    private AffiliationPanel affiliationPanel;
    private IncomeGapPanel incomeGapPanel;
    /** 左侧面板当前目标人员：收支缺口页签的分析主体，不随家庭资产页签的成员列表选择变化 */
    private String analysisSubject;
    /** 个税申报月度收入（收支缺口审计的官方收入基线） */
    private List<TaxIncomeRecord> taxIncomeRecords = new ArrayList<>();

    public FamilyAssetTab() {
        setLayout(new BorderLayout());
        setBackground(SECTION_BG);
        initUI();
    }

    private void initUI() {
        // 子页签面板（下划线风格）
        subTabbedPane = new JTabbedPane(JTabbedPane.TOP);
        subTabbedPane.setFont(UIConstants.LABEL_FONT);
        com.bankflow.ui.theme.UnderlineTabbedPaneUI.applySub(subTabbedPane);

        // Tab 1: 家庭资产（现有内容）
        JPanel familyAssetPanel = createPagePanel(new BorderLayout(0, 8));

        JSplitPane splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
        splitPane.setDividerLocation(200);
        splitPane.setDividerSize(4);
        splitPane.setBorder(null);
        splitPane.setBackground(SECTION_BG);

        // 左侧：人员列表（支持多选）—— 浅灰圆角卡片
        JPanel leftPanel = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        leftPanel.setBackground(UIConstants.SECTION_BG);
        leftPanel.setBorder(BorderFactory.createCompoundBorder(
            new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_MD),
            BorderFactory.createEmptyBorder(UIConstants.SPACING_SM + 2, UIConstants.SPACING_SM,
                    UIConstants.SPACING_SM + 2, UIConstants.SPACING_SM)));

        JLabel leftTitle = new JLabel("家庭成员（可多选）");
        leftTitle.setFont(UIConstants.SUBTITLE_FONT);
        leftTitle.setForeground(UIConstants.TEXT_PRIMARY);
        leftTitle.setBorder(new EmptyBorder(2, 4, 2, 0));
        leftPanel.add(leftTitle, BorderLayout.NORTH);

        familyPersonListModel = new DefaultListModel<>();
        familyPersonList = new JList<>(familyPersonListModel);
        familyPersonList.setFont(UIConstants.SMALL_FONT);
        familyPersonList.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        familyPersonList.setFixedCellHeight(UIConstants.LIST_CELL_HEIGHT);
        familyPersonList.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 8));
                if (isSelected) {
                    setBackground(UIConstants.PRIMARY_LIGHT);
                    setForeground(UIConstants.PRIMARY_COLOR);
                    setFont(UIConstants.SMALL_FONT.deriveFont(Font.BOLD));
                    setBorder(BorderFactory.createCompoundBorder(
                            BorderFactory.createMatteBorder(0, 3, 0, 0, UIConstants.PRIMARY_COLOR),
                            BorderFactory.createEmptyBorder(4, 7, 4, 8)));
                } else {
                    setBackground(UIConstants.SECTION_BG);
                    setForeground(UIConstants.TEXT_PRIMARY);
                }
                return this;
            }
        });
        familyPersonList.addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) refreshFamilyAssetDetail(); });
        JScrollPane memberScroll = new JScrollPane(familyPersonList);
        memberScroll.setBorder(null);
        memberScroll.getViewport().setBackground(UIConstants.SECTION_BG);
        leftPanel.add(memberScroll, BorderLayout.CENTER);

        // 右侧
        JPanel rightPanel = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        rightPanel.setBackground(SECTION_BG);

        familyStatCardsPanel = createStatCardsPanel(5);
        rightPanel.add(familyStatCardsPanel, BorderLayout.NORTH);

        familyContentPanel = new VerticalStackPanel();
        familyContentPanel.setBackground(SECTION_BG);
        JScrollPane contentScroll = createStyledScrollPane(familyContentPanel);
        rightPanel.add(contentScroll, BorderLayout.CENTER);

        splitPane.setLeftComponent(leftPanel);
        splitPane.setRightComponent(rightPanel);
        familyAssetPanel.add(splitPane, BorderLayout.CENTER);

        subTabbedPane.addTab("家庭资产", familyAssetPanel);

        // Tab 2: 履历时间轴
        resumeTimelineTab = new ResumeTimelineTab();
        subTabbedPane.addTab("履历时间轴", resumeTimelineTab);

        // Tab 3: 关联企业（人企任职关系）
        affiliationPanel = new AffiliationPanel(AffiliationPanel.Mode.PERSON);
        subTabbedPane.addTab("关联企业", affiliationPanel);

        // Tab 4: 收支缺口审计（合法收入 vs 资产消费缺口）
        incomeGapPanel = new IncomeGapPanel();
        subTabbedPane.addTab("收支缺口", incomeGapPanel);

        add(subTabbedPane, BorderLayout.CENTER);

        showFamilyAssetEmptyHint();
    }

    // ==================== 公共方法 ====================

    public void setTransactions(List<TransactionRecord> transactions) {
        this.transactions = transactions;
        if (resumeTimelineTab != null) resumeTimelineTab.setTransactions(transactions);
    }

    /** 人企任职关系（人员视角：该人员担任法定代表人/股东/高管的企业） */
    public void setAffiliations(java.util.List<com.bankflow.model.CompanyAffiliation> list) {
        if (affiliationPanel != null) affiliationPanel.setAffiliations(list);
    }

    public void setNavigateCallback(java.util.function.Consumer<String> callback) {
        if (affiliationPanel != null) affiliationPanel.setNavigateCallback(callback);
    }

    /** 透传银行账户信息（定向查询），供履历时间轴按身份证号绑定同名账户；存款小节也按卡号取证件号 */
    public void setBankAccountInfoMap(Map<String, List<BankAccountInfo>> bankAccountInfoMap) {
        this.bankAccountInfoMap = bankAccountInfoMap != null ? bankAccountInfoMap : new LinkedHashMap<>();
        if (resumeTimelineTab != null) resumeTimelineTab.setBankAccountInfoMap(bankAccountInfoMap);
        // 账户信息晚于流水到达时，重绘存款小节
        if (familyPersonList != null && familyPersonList.getSelectedIndices().length > 0) {
            refreshFamilyAssetDetail();
        }
    }

    /**
     * 推送履历时间轴叠加所需的异常上下文（当前目标人员 + 其异常交易）。
     */
    public void setResumeAnomalyContext(String targetPerson,
            List<com.bankflow.analysis.AnomalyDetector.AnomalyTransaction> anomalies) {
        if (resumeTimelineTab != null) resumeTimelineTab.setAnomalyContext(targetPerson, anomalies);
    }

    /** 透传：人事档案上传按钮开关（加载/分析进行中置灰，完成后启用） */
    public void setResumeUploadEnabled(boolean enabled) {
        if (resumeTimelineTab != null) resumeTimelineTab.setUploadEnabled(enabled);
    }

    /** 设置各数据源采集状态，供空表格显示准确的“未采集/解析失败”提示 */
    public void setDataSourceStatuses(Map<DataSourceKey, DataSourceStatus> statuses) {
        this.dataSourceStatuses = statuses != null ? statuses : new HashMap<>();
    }

    /** 透传穿透回调：双击履历叠加明细/备注型工资明细时在汇总流水中定位原始行 */
    public void setPenetrateCallback(java.util.function.Consumer<List<String>> callback) {
        if (resumeTimelineTab != null) resumeTimelineTab.setPenetrateCallback(callback);
        if (incomeGapPanel != null) incomeGapPanel.setPenetrateCallback(callback);
    }

    /** 透传资产付款明细穿透回调：双击对撞明细行按原始明细行号定位汇总流水 */
    public void setAssetPenetrateCallback(IncomeGapPanel.AssetPenetrateCallback callback) {
        if (incomeGapPanel != null) incomeGapPanel.setAssetPenetrateCallback(callback);
    }

    /** 透传按对手方+时间范围筛选回调：双击可疑对手方时在汇总流水按 (目标人员, 对手方, 起始月, 结束月) 筛选 */
    public void setFilterByCounterpartyCallback(ResumeTimelineTab.QuadFilter callback) {
        if (resumeTimelineTab != null) resumeTimelineTab.setFilterByCounterpartyCallback(callback);
    }

    public void showIncomeGap(String person) {
        setAnalysisSubject(person);
        selectSubTab("收支缺口");
        if (incomeGapPanel != null) incomeGapPanel.focusYear(null);
    }

    /** 证据跳转：打开收支缺口并定位到指定年度 */
    public void showIncomeGap(String person, Integer year) {
        setAnalysisSubject(person);
        selectSubTab("收支缺口");
        if (incomeGapPanel != null) incomeGapPanel.focusYear(year);
    }

    public void showFamilyAssets(String person) {
        selectSubTab("家庭资产");
        selectFamilyMember(person);
    }

    private void selectSubTab(String title) {
        for (int i = 0; i < subTabbedPane.getTabCount(); i++) {
            if (title.equals(subTabbedPane.getTitleAt(i))) {
                subTabbedPane.setSelectedIndex(i);
                return;
            }
        }
    }

    private void selectFamilyMember(String person) {
        if (person == null || familyPersonList == null) return;
        String key = com.bankflow.util.DataFilterUtil.normalizePersonName(person);
        for (int i = 0; i < familyPersonListModel.size(); i++) {
            String display = familyPersonListModel.getElementAt(i);
            String name = display.replaceFirst("（.*）$", "");
            if (key.equals(com.bankflow.util.DataFilterUtil.normalizePersonName(name))) {
                familyPersonList.setSelectedIndex(i);
                return;
            }
        }
    }

    public void updateFamilyAssetPanel(List<String> selectedNames, List<PropertyRecord> properties,
            List<VehicleRecord> vehicles, List<RelationshipInfo> familyRelations,
            List<TaxIncomeRecord> taxIncomes) {
        this.familyProperties = properties != null ? properties : new ArrayList<>();
        this.familyVehicles = vehicles != null ? vehicles : new ArrayList<>();
        this.taxIncomeRecords = taxIncomes != null ? taxIncomes : new ArrayList<>();
        this.familyRelationMap = new LinkedHashMap<>();
        this.familySelectedSubjects = selectedNames != null ? new ArrayList<>(selectedNames) : new ArrayList<>();

        if (familyRelations != null) {
            for (RelationshipInfo rel : familyRelations) {
                if ("家庭关系".equals(rel.getRelationshipType())) familyRelationMap.put(rel.getToPerson(), rel);
            }
        }

        // 非主体成员的工资直接读其本人留存的分类结果（与主体同一出口），不再按姓名扫流水
        familyPersonListModel.clear();
        Set<String> addedNames = new LinkedHashSet<>();
        Set<String> subjectSet = new HashSet<>(familySelectedSubjects);
        for (String name : familySelectedSubjects) addedNames.add(name);
        for (RelationshipInfo rel : familyRelationMap.values()) {
            if (subjectSet.contains(rel.getFromPerson())) addedNames.add(rel.getToPerson());
        }

        List<String> subjects = new ArrayList<>(), members = new ArrayList<>();
        for (String name : addedNames) { if (familyRelationMap.containsKey(name)) members.add(name); else subjects.add(name); }
        Collections.sort(subjects); Collections.sort(members);
        for (String s : subjects) familyPersonListModel.addElement(s + "（本人）");
        for (String m : members) {
            RelationshipInfo rel = familyRelationMap.get(m);
            String relation = rel != null && rel.getDetails() != null ? String.valueOf(rel.getDetails().getOrDefault("关系", "")) : "";
            familyPersonListModel.addElement(m + (relation.isEmpty() ? "" : "（" + relation + "）"));
        }

        // 收支缺口审计：复用同一份「姓名 → 流水」索引与已判定的薪资对手方，不重复全量扫描。
        // 包 try-catch 做异常隔离：本面板任何失败都不能沿 EDT 传播，否则会中断
        // BankFlowUI 后续的地址碰撞/关联企业数据设置。
        if (incomeGapPanel != null) {
            try {
                long gapT0 = System.nanoTime();
                incomeGapPanel.setData(this.familyProperties, this.familyVehicles);
                // 数据就绪后按左侧目标人员重渲染（该页签不随下方成员列表选择变化）
                incomeGapPanel.showPerson(analysisSubject);
                com.bankflow.util.TimingLogger.record("click.familyAsset.incomeGap",
                        (System.nanoTime() - gapT0) / 1_000_000,
                        "indexRows=" + (transactions == null ? 0 : transactions.size())
                                + " subject=" + analysisSubject);
            } catch (Throwable t) {
                com.bankflow.util.BankFlowLogger.error(FamilyAssetTab.class,
                        "收支缺口审计数据设置失败", t);
            }
        }

        if (!familyPersonListModel.isEmpty()) {
            int firstMemberIdx = subjects.size();
            familyPersonList.setSelectionInterval(0, Math.max(0, firstMemberIdx - 1));
        }
    }

    /** 分析层唯一结果（store）：目标主体直接复用，页签不再自行分析 */
    public void setAuthoritativeGap(String person, IncomeGapAnalyzer.Result result) {
        // 主体与结果不一致时丢弃，避免把其他人的结果当成当前主体
        if (result != null && result.person != null && person != null
                && !com.bankflow.util.DataFilterUtil.normalizePersonName(person)
                        .equals(com.bankflow.util.DataFilterUtil.normalizePersonName(result.person))) {
            result = null;
        }
        if (incomeGapPanel != null) incomeGapPanel.setAuthoritativeResult(person, result);
    }

    /** 交易类型分类结果（分析层落 store）：收支缺口台账与工资 KPI/明细的数据源，界面只读 */
    public void setCategorySummary(com.bankflow.analysis.TransactionCategoryAnalyzer.Summary summary) {
        this.categorySummary = summary;
        if (resumeTimelineTab != null) resumeTimelineTab.setCategorySummary(summary);
        if (incomeGapPanel != null) incomeGapPanel.setCategorySummary(summary);
        // 分类结果晚于资产数据到达时，重绘工资卡与明细
        if (familyPersonList != null && familyPersonList.getSelectedIndices().length > 0) {
            refreshFamilyAssetDetail();
        }
    }

    /**
     * 各分析主体留存的分类结果（store.personAnalysisMap 的 categorySummary）。
     * 非主体成员工资直接取本人这份，与主体共用 SUB_SALARY 出口；没有留存结果的人不显示工资。
     */
    public void setPersonCategorySummaries(
            Map<String, com.bankflow.analysis.TransactionCategoryAnalyzer.Summary> summaries) {
        Map<String, com.bankflow.analysis.TransactionCategoryAnalyzer.Summary> normalized = new LinkedHashMap<>();
        if (summaries != null) {
            for (Map.Entry<String, com.bankflow.analysis.TransactionCategoryAnalyzer.Summary> e : summaries.entrySet()) {
                String key = com.bankflow.util.DataFilterUtil.normalizePersonName(e.getKey());
                if (!key.isEmpty() && e.getValue() != null) normalized.put(key, e.getValue());
            }
        }
        this.personCategorySummaries = normalized;
        if (familyPersonList != null && familyPersonList.getSelectedIndices().length > 0) {
            refreshFamilyAssetDetail();
        }
    }

    /** 指定人员的分类结果：当前主体优先，其次用左侧分析留存的结果（按姓名归一匹配） */
    private com.bankflow.analysis.TransactionCategoryAnalyzer.Summary categorySummaryFor(String personName) {
        if (personName == null) return null;
        String key = com.bankflow.util.DataFilterUtil.normalizePersonName(personName);
        if (key.isEmpty()) return null;
        if (categorySummary != null && categorySummary.person != null
                && key.equals(com.bankflow.util.DataFilterUtil.normalizePersonName(categorySummary.person))) {
            return categorySummary;
        }
        return personCategorySummaries.get(key);
    }

    /** 工资明细行双击穿透：按原始明细行号集合在汇总流水定位 */
    public void setSalaryPenetrateCallback(java.util.function.BiConsumer<String, List<Integer>> callback) {
        this.salaryPenetrateCallback = callback;
    }

    /** 理财明细行（含子类小计与三类总计）双击穿透：按原始明细行号集合在汇总流水定位 */
    public void setInvestmentPenetrateCallback(java.util.function.BiConsumer<String, List<Integer>> callback) {
        this.investmentPenetrateCallback = callback;
    }

    /** 存款明细行双击穿透：按余额流水的原始明细行号集合在汇总流水定位 */
    public void setDepositPenetrateCallback(java.util.function.BiConsumer<String, List<Integer>> callback) {
        this.depositPenetrateCallback = callback;
    }

    /** 左侧目标人员切换时同步收支缺口的分析主体（该页签始终分析左侧目标人员） */
    public void setAnalysisSubject(String person) {
        analysisSubject = person;
        if (incomeGapPanel != null) {
            try {
                incomeGapPanel.showPerson(person);
            } catch (Throwable t) {
                com.bankflow.util.BankFlowLogger.error(FamilyAssetTab.class,
                        "收支缺口切换分析主体失败", t);
            }
        }
    }

    public void clearAll() {
        analysisSubject = null;
        familyPersonListModel.clear();
        familyContentPanel.removeAll();
        if (familyStatCardsPanel != null) familyStatCardsPanel.removeAll();
        if (resumeTimelineTab != null) resumeTimelineTab.clearAll();
        if (affiliationPanel != null) affiliationPanel.clearAll();
        if (incomeGapPanel != null) incomeGapPanel.clearAll();
        transactions = null; // 清掉旧的流水，避免切案件后仍用上一案件数据做碰撞
        personCategorySummaries = new LinkedHashMap<>();
        showFamilyAssetEmptyHint();
    }

    // ==================== 内部方法 ====================

    private void showFamilyAssetEmptyHint() {
        familyContentPanel.removeAll();
        JLabel hint = new JLabel("<html><div style='padding:40px;text-align:center;color:"
            + com.bankflow.ui.theme.Colors.toHex(UIConstants.TEXT_PLACEHOLDER) + ";'>"
            + "<h2>家庭资产</h2><p>左侧选择人员（支持多选），查看其资产详情</p>"
            + "<p style='font-size:12px;'>数据来源：自然资源部（房产）、公安部（车辆）、银行流水、国税（家庭关系）、征信（配偶/职业）</p></div></html>");
        hint.setAlignmentX(Component.CENTER_ALIGNMENT);
        familyContentPanel.add(hint);
        familyContentPanel.revalidate(); familyContentPanel.repaint();
    }

    private void refreshFamilyAssetDetail() {
        int[] indices = familyPersonList.getSelectedIndices();
        if (indices == null || indices.length == 0) {
            return;
        }
        List<String> selectedNames = new ArrayList<>();
        for (int idx : indices) {
            String display = familyPersonListModel.get(idx);
            String personName = display.contains("（") ? display.substring(0, display.indexOf("（")) : display;
            selectedNames.add(personName);
        }
        updateFamilyStatCards(selectedNames);
        familyContentPanel.removeAll();
        sectionTitles.clear();
        sectionLocations.clear();
        for (String personName : selectedNames) {
            addFamilySection("工资收入", createSalaryTable(personName));
            // 存款与工资/房产/车辆同级，独立小节；理财分组下只剩三类理财子标题
            addFamilySection("存款", createDepositTable(personName));
            addInvestmentSections(personName);
            addFamilySection("房产信息", createPropertyTable(personName));
            addFamilySection("车辆信息", createVehicleTable(personName));
            JPanel separator = new JPanel(); separator.setBackground(UIConstants.BORDER_LIGHT);
            separator.setPreferredSize(new Dimension(0, 1)); separator.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1));
            familyContentPanel.add(separator);
            familyContentPanel.add(Box.createVerticalStrut(UIConstants.SPACING_MD));
        }
        familyContentPanel.revalidate(); familyContentPanel.repaint();
    }

    /** 追加一个小节并记下标题与所在组件下标，供 KPI 卡点击定位（理财按子类拆成多节后索引不固定） */
    private void addFamilySection(String title, JTable table) {
        addFamilySection(title, table, com.bankflow.ui.theme.UIComponents.sectionHeader(title));
    }

    /** 追加一个小节，标题组件由调用方提供（理财子类用降级标题，其余沿用 sectionHeader） */
    private void addFamilySection(String title, JTable table, JComponent titleComponent) {
        familyContentPanel.add(createFamilySectionPanel(title, table, titleComponent));
        sectionTitles.add(title);
        sectionLocations.add(familyContentPanel.getComponentCount() - 1);
    }

    private JPanel createFamilySectionPanel(String title, JTable table, JComponent titleLabel) {
        JPanel panel = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        panel.setBackground(SECTION_BG);
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        panel.setBorder(new EmptyBorder(UIConstants.SPACING_SM, 2, UIConstants.SPACING_SM, 2));
        if (table != null) {
            table.setFillsViewportHeight(false); table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
            styleDataTable(table);
            // 把表头插到 section 标题和表格之间（之前嵌套 JScrollPane 时表头由它托管，现在要手动放）
            javax.swing.table.JTableHeader header = table.getTableHeader();
            JPanel northWrap = new JPanel();
            northWrap.setLayout(new BoxLayout(northWrap, BoxLayout.Y_AXIS));
            northWrap.setOpaque(false);
            titleLabel.setOpaque(false);
            titleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            header.setAlignmentX(Component.LEFT_ALIGNMENT);
            northWrap.add(titleLabel);
            northWrap.add(Box.createVerticalStrut(UIConstants.SPACING_SM));
            northWrap.add(header);
            panel.add(northWrap, BorderLayout.NORTH);
            int prefH = header.getPreferredSize().height + table.getRowCount() * table.getRowHeight() + 2;
            panel.add(table, BorderLayout.CENTER);
            table.setPreferredScrollableViewportSize(new Dimension(1, prefH));
        } else {
            titleLabel.setOpaque(false);
            panel.add(titleLabel, BorderLayout.NORTH);
            JLabel emptyLabel = new JLabel(emptyStateText(title)); emptyLabel.setFont(SMALL_FONT); emptyLabel.setForeground(UIConstants.TEXT_SECONDARY);
            emptyLabel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10)); panel.add(emptyLabel, BorderLayout.CENTER);
        }
        return panel;
    }

    /**
     * 空表格提示：区分“已采集但该人员无记录”与“未采集/解析失败”。
     * 房产、车辆按其数据源状态；工资、理财依赖银行流水。
     */
    private String emptyStateText(String sectionTitle) {
        DataSourceKey key;
        String collectedEmptyText;
        if ("房产信息".equals(sectionTitle)) {
            key = DataSourceKey.PROPERTY;
            collectedEmptyText = "已采集房产登记，该人员名下无记录";
        } else if ("车辆信息".equals(sectionTitle)) {
            key = DataSourceKey.VEHICLE;
            collectedEmptyText = "已采集车辆登记，该人员名下无记录";
        } else {
            key = DataSourceKey.BANK_FLOW;
            collectedEmptyText = "已采集银行流水，未识别到" + sectionTitle;
        }
        DataSourceStatus status = dataSourceStatuses.get(key);
        if (status == null) return "未采集，无法判断";
        switch (status.getState()) {
            case PARSE_FAILED:
                return "解析失败，无法判断";
            case NOT_COLLECTED:
                return "未采集，无法判断";
            case COLLECTED_EMPTY:
                return "已采集，但数据为空";
            case COLLECTED:
            default:
                return collectedEmptyText;
        }
    }

    private JTable createSalaryTable(String personName) {
        // 工资明细统一读分类出口 SUB_SALARY（转入），主体与家庭成员的取数路径完全相同
        List<SalaryGroup> groups = classifiedSalaryGroups(personName);
        if (groups == null || groups.isEmpty()) return null;
        String[] columnNames = {"发薪单位", "转入(万元)", "交易笔数"};
        Object[][] data = new Object[groups.size()][3];
        for (int i = 0; i < groups.size(); i++) {
            SalaryGroup g = groups.get(i);
            data[i][0] = g.label;
            data[i][1] = String.format("%.2f", g.amount.doubleValue() / 10000.0);
            data[i][2] = g.count + " 笔";
        }
        JTable table = createStyledTable(data, columnNames);
        table.getColumnModel().getColumn(0).setPreferredWidth(200); table.getColumnModel().getColumn(1).setPreferredWidth(120); table.getColumnModel().getColumn(2).setPreferredWidth(80);
        if (salaryPenetrateCallback != null) {
            final List<SalaryGroup> clickGroups = groups;
            table.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseClicked(java.awt.event.MouseEvent e) {
                    if (e.getClickCount() < 2) return;
                    int row = table.rowAtPoint(e.getPoint());
                    if (row < 0 || row >= clickGroups.size()) return;
                    List<Integer> rows = clickGroups.get(row).sourceRows;
                    if (!rows.isEmpty()) salaryPenetrateCallback.accept(personName, rows);
                }
            });
        }
        applyTablePreferredSize(table); return table;
    }

    /** 分类口径的工资行：有对手方的按对手方聚合，无对手方的备注型工资单独一行并置末。 */
    private List<SalaryGroup> classifiedSalaryGroups(String personName) {
        com.bankflow.analysis.TransactionCategoryAnalyzer.Summary summary = categorySummaryFor(personName);
        if (summary == null) return null;
        Map<String, SalaryGroup> byKey = new LinkedHashMap<>();
        for (com.bankflow.analysis.TransactionCategoryAnalyzer.PeriodRecord pr : summary.periodRecords) {
            if (!com.bankflow.analysis.TransactionCategoryAnalyzer.SUB_SALARY.equals(pr.sub) || !pr.income) continue;
            if (pr.record == null) continue;
            String key = pr.counterparty == null ? "" : pr.counterparty.trim();
            SalaryGroup g = byKey.get(key);
            if (g == null) {
                g = new SalaryGroup(key.isEmpty() ? NO_COUNTERPARTY_SALARY_LABEL : key);
                byKey.put(key, g);
            }
            g.amount = g.amount.add(pr.amount != null ? pr.amount : BigDecimal.ZERO);
            g.count++;
            if (pr.record.sourceRowIndex >= 0) g.sourceRows.add(pr.record.sourceRowIndex);
        }
        if (byKey.isEmpty()) return null;
        List<SalaryGroup> result = new ArrayList<>();
        SalaryGroup empty = byKey.remove("");
        result.addAll(byKey.values());
        result.sort((a, b) -> b.amount.compareTo(a.amount));
        if (empty != null) result.add(empty);
        return result;
    }

    /** 分类口径工资行：标签、金额（元，转入）、笔数、可穿透的原始明细行号 */
    private static final class SalaryGroup {
        final String label;
        final List<Integer> sourceRows = new ArrayList<>();
        BigDecimal amount = BigDecimal.ZERO;
        int count;
        SalaryGroup(String label) { this.label = label; }
    }

    /** 分类口径的理财行：子类 + 对手方聚合；空对手方的备注型理财单独一行并置末。 */
    private List<FinanceGroup> classifiedFinanceGroups(String personName) {
        com.bankflow.analysis.TransactionCategoryAnalyzer.Summary summary = categorySummaryFor(personName);
        if (summary == null) return null;
        Map<String, FinanceGroup> byKey = new LinkedHashMap<>();
        for (com.bankflow.analysis.TransactionCategoryAnalyzer.PeriodRecord pr : summary.periodRecords) {
            if (pr.amount == null || !isWealthSub(pr.sub)) continue;
            String cp = pr.counterparty == null ? "" : pr.counterparty.trim();
            // 同一子类下按对手方聚合；不同子类的同名机构分开成行
            String key = pr.sub + "\u0001" + cp;
            FinanceGroup g = byKey.get(key);
            if (g == null) {
                g = new FinanceGroup(pr.sub, cp);
                byKey.put(key, g);
            }
            if (pr.income) g.inflow = g.inflow.add(pr.amount);
            else g.outflow = g.outflow.add(pr.amount);
            g.count++;
            if (pr.record != null && pr.record.sourceRowIndex >= 0) g.sourceRows.add(pr.record.sourceRowIndex);
        }
        if (byKey.isEmpty()) return null;
        List<FinanceGroup> result = new ArrayList<>(byKey.values());
        // 子类顺序与 SUB_ORDER 一致：证券基金 → 家庭保险 → 信托理财；组内按净支出降序，空对手方置末
        result.sort((a, b) -> {
            int bySub = Integer.compare(wealthSubIndex(a.sub), wealthSubIndex(b.sub));
            if (bySub != 0) return bySub;
            boolean aEmpty = a.counterparty.isEmpty(), bEmpty = b.counterparty.isEmpty();
            if (aEmpty != bEmpty) return aEmpty ? 1 : -1;
            return b.netOutflow().compareTo(a.netOutflow());
        });
        return result;
    }

    /** 理财类三个子类（与交易类型统计同一套登记名） */
    private static boolean isWealthSub(String sub) {
        return com.bankflow.analysis.TransactionCategoryAnalyzer.SUB_SECURITIES.equals(sub)
                || com.bankflow.analysis.TransactionCategoryAnalyzer.SUB_INSURANCE.equals(sub)
                || com.bankflow.analysis.TransactionCategoryAnalyzer.SUB_FINANCE.equals(sub);
    }

    /** 子类展示顺序：证券基金 0、家庭保险 1、信托理财 2 */
    private static int wealthSubIndex(String sub) {
        if (com.bankflow.analysis.TransactionCategoryAnalyzer.SUB_SECURITIES.equals(sub)) return 0;
        if (com.bankflow.analysis.TransactionCategoryAnalyzer.SUB_INSURANCE.equals(sub)) return 1;
        return 2;
    }

    /** 分类口径理财行：子类、对手方、支出（转出）、流入（转入）、笔数与穿透行号 */
    private static final class FinanceGroup {
        final String sub;
        final String counterparty;
        final String label;
        BigDecimal outflow = BigDecimal.ZERO;
        BigDecimal inflow = BigDecimal.ZERO;
        int count;
        final List<Integer> sourceRows = new ArrayList<>();
        FinanceGroup(String sub, String counterparty) {
            this.sub = sub;
            this.counterparty = counterparty;
            this.label = counterparty.isEmpty() ? NO_COUNTERPARTY_FINANCE_LABEL : counterparty;
        }
        BigDecimal netOutflow() { return outflow.subtract(inflow); }
    }

    private JTable createPropertyTable(String personName) {
        // 同一单元被房地产权/预告登记重复记录时只展示一条（优先房地产权）
        Map<String, PropertyRecord> byUnit = new LinkedHashMap<>();
        for (PropertyRecord p : familyProperties) {
            if (!personName.equals(p.getOwnerName())) continue;
            PropertyRecord existing = byUnit.get(p.unitKey());
            if (existing == null
                    || ("预告登记".equals(existing.getSheetType()) && "房地产权".equals(p.getSheetType()))) {
                byUnit.put(p.unitKey(), p);
            }
        }
        List<PropertyRecord> personProps = new ArrayList<>(byUnit.values());
        if (personProps.isEmpty()) return null;
        String[] columnNames = {"坐落", "面积(m²)", "用途", "交易金额(万元)", "权属状态", "登记时间", "共有情况"};
        Object[][] data = new Object[personProps.size()][7];
        for (int i = 0; i < personProps.size(); i++) { PropertyRecord p = personProps.get(i); data[i][0] = p.getLocation(); data[i][1] = p.getArea() != null ? p.getArea().toPlainString() : ""; data[i][2] = p.getPurpose(); data[i][3] = p.getTransactionAmount() != null ? IncomeGapAnalyzer.wan(p.getTransactionAmount()) : ""; data[i][4] = p.getStatus(); data[i][5] = p.getRegisterDate(); data[i][6] = p.getCoOwnership(); }
        JTable table = createStyledTable(data, columnNames);
        table.getColumnModel().getColumn(0).setPreferredWidth(200); table.getColumnModel().getColumn(1).setPreferredWidth(80); table.getColumnModel().getColumn(2).setPreferredWidth(80); table.getColumnModel().getColumn(3).setPreferredWidth(100); table.getColumnModel().getColumn(4).setPreferredWidth(70); table.getColumnModel().getColumn(5).setPreferredWidth(130); table.getColumnModel().getColumn(6).setPreferredWidth(70);
        applyTablePreferredSize(table); return table;
    }

    private JTable createVehicleTable(String personName) {
        List<VehicleRecord> personVehs = new ArrayList<>();
        for (VehicleRecord v : familyVehicles) if (personName.equals(v.getOwnerName())) personVehs.add(v);
        if (personVehs.isEmpty()) return null;
        String[] columnNames = {"号牌号码", "品牌", "颜色", "状态", "能源种类", "初次登记日期", "是否抵押"};
        Object[][] data = new Object[personVehs.size()][7];
        for (int i = 0; i < personVehs.size(); i++) { VehicleRecord v = personVehs.get(i); data[i][0] = v.getPlateNumber(); data[i][1] = v.getBrand(); data[i][2] = v.getColor(); data[i][3] = v.getStatus(); data[i][4] = v.getEnergyType(); data[i][5] = v.getRegisterDate(); data[i][6] = "0".equals(v.getMortgaged()) ? "否" : "是"; }
        JTable table = createStyledTable(data, columnNames);
        table.getColumnModel().getColumn(0).setPreferredWidth(100); table.getColumnModel().getColumn(1).setPreferredWidth(100); table.getColumnModel().getColumn(2).setPreferredWidth(60); table.getColumnModel().getColumn(3).setPreferredWidth(60); table.getColumnModel().getColumn(4).setPreferredWidth(70); table.getColumnModel().getColumn(5).setPreferredWidth(130); table.getColumnModel().getColumn(6).setPreferredWidth(60);
        applyTablePreferredSize(table); return table;
    }

    /**
     * 理财明细：先出一个「理财信息」分组标题（蓝色标识条 + TITLE_FONT），
     * 证券基金 / 家庭保险 / 信托理财 是该分组下的三个小标题（无标识条 + SUBTITLE_FONT），
     * 不再与工资/存款/房产/车辆平级。无数据的分组整体不出现。
     */
    private void addInvestmentSections(String personName) {
        List<FinanceGroup> groups = classifiedFinanceGroups(personName);
        if (groups == null || groups.isEmpty()) return;
        String[] wealthSubs = {
                com.bankflow.analysis.TransactionCategoryAnalyzer.SUB_SECURITIES,
                com.bankflow.analysis.TransactionCategoryAnalyzer.SUB_INSURANCE,
                com.bankflow.analysis.TransactionCategoryAnalyzer.SUB_FINANCE};
        // 先按子类归并，只有存在数据的子类才出小标题，避免分组标题下挂空节
        Map<String, List<FinanceGroup>> bySub = new LinkedHashMap<>();
        for (String sub : wealthSubs) {
            List<FinanceGroup> list = new ArrayList<>();
            for (FinanceGroup g : groups) if (sub.equals(g.sub)) list.add(g);
            if (!list.isEmpty()) bySub.put(sub, list);
        }
        if (bySub.isEmpty()) return;
        addInvestmentGroupHeader();
        for (Map.Entry<String, List<FinanceGroup>> e : bySub.entrySet()) {
            addFamilySection(e.getKey(), createWealthSubTable(personName, e.getKey(), e.getValue()),
                    createInvestmentSubTitle(e.getKey()));
        }
    }

    /**
     * 「理财信息」分组标题：结构沿用 {@link com.bankflow.ui.theme.UIComponents#sectionHeader} 的
     * 蓝色标识条 + 左对齐标题，只把字号令牌换成 TITLE_FONT，与下方 SUBTITLE_FONT 子标题形成层级差；
     * 不新增配色与尺寸常量（标识条用 SECTION_BAR_W/H，颜色用 PRIMARY_COLOR）。
     */
    private void addInvestmentGroupHeader() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(SECTION_BG);
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        panel.setBorder(new EmptyBorder(UIConstants.SPACING_MD, 2, UIConstants.SPACING_XS, 2));

        JLabel bar = new JLabel();
        bar.setOpaque(true);
        bar.setBackground(UIConstants.PRIMARY_COLOR);
        bar.setPreferredSize(new Dimension(UIConstants.SECTION_BAR_W, UIConstants.SECTION_BAR_H));

        JLabel label = new JLabel("理财信息");
        label.setFont(UIConstants.TITLE_FONT);
        label.setForeground(UIConstants.TEXT_PRIMARY);
        label.setBorder(new EmptyBorder(0, UIConstants.SPACING_SM, 0, 0));

        JPanel titleRow = new JPanel(new BorderLayout());
        titleRow.setOpaque(false);
        titleRow.add(bar, BorderLayout.WEST);
        titleRow.add(label, BorderLayout.CENTER);
        panel.add(titleRow, BorderLayout.CENTER);

        familyContentPanel.add(panel);
        sectionTitles.add("理财信息");
        sectionLocations.add(familyContentPanel.getComponentCount() - 1);
    }

    /**
     * 理财子类小标题（证券基金 / 家庭保险 / 信托理财）：与
     * {@link com.bankflow.ui.theme.UIComponents#sectionHeader} 同构的标题容器
     * （同一个 JPanel + 同一底部留白 SPACING_SM），只是去掉蓝色标识条、文字缩进一级，
     * 因此「小标题 → 表头」的间距与工资/房产/车辆一致。
     * 必须用 JPanel 而不是裸 JLabel：裸 JLabel 的最大高度等于自身首选高度，
     * 放进小节标题行的 Y 轴 BoxLayout 会把同排 JTableHeader 压到 19px（首选 36px），
     * 空出的高度变成标题与表格之间的空白带。
     */
    private JComponent createInvestmentSubTitle(String title) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setOpaque(false);
        panel.setBorder(new EmptyBorder(0, 0, UIConstants.SPACING_SM, 0));

        JLabel label = new JLabel(title);
        label.setFont(UIConstants.SUBTITLE_FONT);
        label.setForeground(UIConstants.TEXT_PRIMARY);
        label.setBorder(new EmptyBorder(0, UIConstants.SPACING_SM, 0, 0));
        panel.add(label, BorderLayout.CENTER);
        return panel;
    }

    /**
     * 存款小节的表：开户行 / 账号 / 最后一笔交易日期 / 余额(元)，末尾一行小计。
     * 取数见 {@link #depositAccounts(String)}；无账户时返回 null，小节不出现。
     */
    private JTable createDepositTable(String personName) {
        List<DepositAccount> accounts = depositAccounts(personName);
        if (accounts == null || accounts.isEmpty()) return null;
        Object[][] data = new Object[accounts.size() + 1][4];
        BigDecimal total = BigDecimal.ZERO;
        for (int i = 0; i < accounts.size(); i++) {
            DepositAccount d = accounts.get(i);
            data[i][0] = d.bankName;
            data[i][1] = d.displayNo();
            data[i][2] = d.lastTime != null ? d.lastTime.format(DEPOSIT_DATE_FMT) : "";
            // 整组余额都为空/「-」的账户仍保留一行，显示「—」且不计入小计
            data[i][3] = d.balance != null ? com.bankflow.util.Formats.money(d.balance) : "—";
            if (d.balance != null) total = total.add(d.balance);
        }
        data[accounts.size()] = new Object[]{"小计", "", "", com.bankflow.util.Formats.money(total)};

        String[] columnNames = {"开户行", "卡号", "最后一笔交易日期", "余额(元)"};
        JTable table = createStyledTable(data, columnNames);
        table.getColumnModel().getColumn(0).setPreferredWidth(220);
        table.getColumnModel().getColumn(1).setPreferredWidth(180);
        table.getColumnModel().getColumn(2).setPreferredWidth(130);
        table.getColumnModel().getColumn(3).setPreferredWidth(120);
        // 双击账户行 → 打开汇总流水并定位该账户的代表流水（有余额取余额行，「—」取最新一行）；小计行不跳
        if (depositPenetrateCallback != null) {
            final List<DepositAccount> clickAccounts = accounts;
            table.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseClicked(java.awt.event.MouseEvent e) {
                    if (e.getClickCount() < 2) return;
                    int row = table.rowAtPoint(e.getPoint());
                    if (row < 0 || row >= clickAccounts.size()) return; // 小计行不穿透
                    DepositAccount d = clickAccounts.get(row);
                    if (d.balanceSourceRow < 0) return; // 没有任何可用原始行时不穿透
                    depositPenetrateCallback.accept(personName,
                            java.util.Collections.singletonList(d.balanceSourceRow));
                }
            });
        }
        applyTablePreferredSize(table);
        return table;
    }

    /**
     * 存款账户行：一个账户（按本方账号优先、无本方账号时用本方卡号分组）取「交易时间最新且交易余额非空」的那一行。
     */
    private static final class DepositAccount {
        final String account;
        /** 取数（最后一笔非空余额）那一行自己的本方卡号 */
        String balanceCardNo = "";
        /** 组内任一行的本方卡号，仅当取数行卡号为空时兜底 */
        String anyCardNo = "";
        String bankName = "";
        LocalDateTime lastTime;
        /** 该账户最后一笔非空余额；整组都为空/「-」时为 null（仍出一行，显示「—」） */
        BigDecimal balance;
        /** 取数余额那条流水在汇总流水中的原始明细行号，供双击穿透定位，-1 表示无；
         *  整组无非空余额时改用组内交易时间最新那一行 */
        int balanceSourceRow = -1;
        /** 整组没有非空余额时的代表行（交易时间最新）：时间、卡号、开户行与穿透行号 */
        LocalDateTime latestTime;
        String latestCardNo = "";
        String latestBank = "";
        int latestSourceRow = -1;
        DepositAccount(String account) {
            this.account = account;
        }
        /** 展示列：有余额时用取数余额那行的卡号（为空用组内其他卡号）；「—」账户用代表行的卡号 */
        String displayNo() {
            String card = balance != null
                    ? firstNonEmpty(balanceCardNo, anyCardNo)
                    : firstNonEmpty(latestCardNo, anyCardNo);
            return card.isEmpty() ? account : card;
        }
    }

    /**
     * 存款口径：按账户（本方账号优先，没有本方账号时回退本方卡号；查询卡号不参与成键）分组，
     * 每个账户取交易时间最新且交易余额非空的那一行，余额按该行取值，再把该主体名下各账户相加。
     * <ul>
     *   <li>只在有流水的账户里取数：账户信息里存在但没有流水的账户不计入。</li>
     *   <li>同组多张卡只产出一行，不再按卡拆开。</li>
     *   <li>整组余额都是空/「-」的账户仍保留一行，余额显示「—」且不计入小计；日期、开户行与双击穿透取组内交易时间最新的一行。</li>
     *   <li>同名不同人按证件号区分：分组键带证件号，不同证件号的账户各自成行；本页签只能按姓名选人，
     *       同名多证件号时按项目既有约定退化为姓名匹配（见 {@link AccountIdentityResolver}），不吞账户。</li>
     * </ul>
     * 无可用账户时返回 null。
     */
    private List<DepositAccount> depositAccounts(String personName) {
        if (personName == null || transactions == null || transactions.isEmpty()) return null;
        String targetKey = com.bankflow.util.DataFilterUtil.normalizePersonName(personName);
        if (targetKey.isEmpty()) return null;
        Map<String, BankAccountInfo> infoByNo = accountInfoByCard(personName);

        Map<String, DepositAccount> byAccount = new LinkedHashMap<>();
        for (TransactionRecord r : transactions) {
            if (r == null) continue;
            String rowName = r.nameClean != null && !r.nameClean.isEmpty() ? r.nameClean : r.name;
            if (!targetKey.equals(com.bankflow.util.DataFilterUtil.normalizePersonName(rowName))) continue;
            String ownAccount = firstNonEmpty(r.ownAccountClean, r.ownAccount);
            String card = firstNonEmpty(r.cardClean, r.card);
            // 分组键：本方账号优先，没有本方账号时回退本方卡号；查询卡号一律不参与成键
            String key = ownAccount.isEmpty() ? card : ownAccount;
            if (key.isEmpty()) continue;
            DepositAccount row = byAccount.get(key);
            if (row == null) {
                row = new DepositAccount(key);
                byAccount.put(key, row);
            }
            // 展示列卡号优先：以取数余额那行的卡号为准，该行为空时才用组内其他卡号
            if (row.anyCardNo.isEmpty() && !card.isEmpty()) row.anyCardNo = card;
            BankAccountInfo byCard = card.isEmpty() ? null : infoByNo.get(card);
            BankAccountInfo byAccountNo = ownAccount.isEmpty() ? null : infoByNo.get(ownAccount);
            // 开户行：反馈单位 → 账户信息按卡号 → 账户信息按账号 → 留空
            String rowBank = firstNonEmpty(r.bank,
                    byCard != null ? byCard.getBankName() : null,
                    byAccountNo != null ? byAccountNo.getBankName() : null);
            // 代表行：组内交易时间最新的一行（与余额是否为空无关），供「—」账户展示日期/开户行/穿透
            if (row.latestSourceRow < 0 || isLaterThan(r.time, row.latestTime)) {
                row.latestTime = r.time;
                row.latestSourceRow = r.sourceRowIndex;
                row.latestBank = rowBank;
                row.latestCardNo = card;
            }
            if (r.balance != null && (row.balance == null || isLaterThan(r.time, row.lastTime))) {
                row.balance = r.balance;
                row.lastTime = r.time;
                row.balanceSourceRow = r.sourceRowIndex;
                row.bankName = rowBank;
                row.balanceCardNo = card;
            } else if (row.bankName.isEmpty()) {
                // 整组没有非空余额（如信用卡）时，开户行仍从行上取，避免留白
                row.bankName = rowBank;
            }
        }
        // 整组余额全是「-」/空：仍用最新一行的日期、开户行与穿透行号，余额保持 null（显示「—」且不计入小计）
        for (DepositAccount row : byAccount.values()) {
            if (row.balance != null) continue;
            if (row.latestSourceRow < 0) continue;
            row.lastTime = row.latestTime;
            row.balanceSourceRow = row.latestSourceRow;
            row.bankName = firstNonEmpty(row.latestBank, row.bankName);
        }
        List<DepositAccount> rows = new ArrayList<>(byAccount.values());
        return rows.isEmpty() ? null : rows;
    }

    /** 该姓名在银行账户信息里的「卡号 → 账户信息」；Map 以姓名为键，匹配时忽略空白与括号注释 */
    private Map<String, BankAccountInfo> accountInfoByCard(String personName) {
        Map<String, BankAccountInfo> byCard = new LinkedHashMap<>();
        if (bankAccountInfoMap == null || bankAccountInfoMap.isEmpty()) return byCard;
        List<BankAccountInfo> accounts = bankAccountInfoMap.get(personName);
        if (accounts == null) {
            String key = com.bankflow.util.DataFilterUtil.normalizePersonName(personName);
            for (Map.Entry<String, List<BankAccountInfo>> e : bankAccountInfoMap.entrySet()) {
                if (key.equals(com.bankflow.util.DataFilterUtil.normalizePersonName(e.getKey()))) {
                    accounts = e.getValue();
                    break;
                }
            }
        }
        if (accounts == null) return byCard;
        for (BankAccountInfo info : accounts) {
            if (info == null) continue;
            String card = AccountIdentityResolver.normalizeAccount(info.getCardNo());
            if (!card.isEmpty()) byCard.put(card, info);
        }
        return byCard;
    }

    /** a 是否晚于 b（null 视为最早） */
    private static boolean isLaterThan(LocalDateTime a, LocalDateTime b) {
        if (a == null) return false;
        return b == null || a.isAfter(b);
    }

    /** 取第一个非空白值（保持入参优先级） */
    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }

    /** 单个理财子类的明细表：机构 / 支出（转出）/ 流入（转入）/ 净支出 / 交易笔数 + 末尾小计 */
    private JTable createWealthSubTable(String personName, String sub, List<FinanceGroup> groups) {
        // 逐行展开：数据行 → 小计；每行对应的穿透行号同步记录
        List<String[]> rows = new ArrayList<>();
        List<List<Integer>> rowSourceRows = new ArrayList<>();
        BigDecimal subOut = BigDecimal.ZERO, subIn = BigDecimal.ZERO;
        int subCount = 0;
        List<Integer> subRows = new ArrayList<>();
        for (FinanceGroup g : groups) {
            rows.add(new String[]{g.label,
                    wanText(g.outflow), wanText(g.inflow), wanText(g.netOutflow()), g.count + " 笔"});
            rowSourceRows.add(g.sourceRows);
            subOut = subOut.add(g.outflow);
            subIn = subIn.add(g.inflow);
            subCount += g.count;
            subRows.addAll(g.sourceRows);
        }
        rows.add(new String[]{"小计",
                wanText(subOut), wanText(subIn), wanText(subOut.subtract(subIn)), subCount + " 笔"});
        rowSourceRows.add(subRows);

        String[] columnNames = {"机构", "支出(万元)", "流入(万元)", "净支出(万元)", "交易笔数"};
        Object[][] data = new Object[rows.size()][columnNames.length];
        for (int i = 0; i < rows.size(); i++) data[i] = rows.get(i);
        JTable table = createStyledTable(data, columnNames);
        // 净支出列：负值（净流入）标红
        table.getColumnModel().getColumn(3).setCellRenderer(new javax.swing.table.DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                Component c = super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
                String text = value != null ? value.toString() : "";
                if (text.startsWith("-")) { setForeground(UIConstants.DANGER_COLOR); } else { setForeground(UIConstants.TEXT_PRIMARY); }
                return c;
            }
        });
        table.getColumnModel().getColumn(0).setPreferredWidth(280);
        table.getColumnModel().getColumn(1).setPreferredWidth(100);
        table.getColumnModel().getColumn(2).setPreferredWidth(100);
        table.getColumnModel().getColumn(3).setPreferredWidth(110);
        table.getColumnModel().getColumn(4).setPreferredWidth(80);
        // 双击任意行（含小计）→ 按该行对应的原始明细行号穿透
        if (investmentPenetrateCallback != null) {
            final List<List<Integer>> clickRows = rowSourceRows;
            table.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseClicked(java.awt.event.MouseEvent e) {
                    if (e.getClickCount() < 2) return;
                    int row = table.rowAtPoint(e.getPoint());
                    if (row < 0 || row >= clickRows.size()) return;
                    List<Integer> sourceRows = clickRows.get(row);
                    if (!sourceRows.isEmpty()) investmentPenetrateCallback.accept(personName, sourceRows);
                }
            });
        }
        applyTablePreferredSize(table); return table;
    }

    /** 万元两位小数文本（保留负号） */
    private static String wanText(BigDecimal amount) {
        return String.format("%.2f", amount.doubleValue() / 10000.0);
    }

    private void updateFamilyStatCards(List<String> names) {
        familyStatCardsPanel.removeAll();
        int totalProps = 0; BigDecimal totalArea = BigDecimal.ZERO; int totalVehs = 0; double totalSalary = 0; boolean hasSalary = false;
        BigDecimal investNet = BigDecimal.ZERO; boolean hasInvestRecord = false;
        BigDecimal depositTotal = BigDecimal.ZERO; boolean hasDeposit = false;
        for (String name : names) {
            // 房产按「权利人 + 单元」去重后计数，避免预告登记与房地产权重复计套数
            java.util.Set<String> units = new java.util.HashSet<>();
            for (PropertyRecord p : familyProperties) {
                if (name.equals(p.getOwnerName()) && units.add(p.unitKey())) {
                    totalProps++;
                    if (p.getArea() != null) totalArea = totalArea.add(p.getArea());
                }
            }
            for (VehicleRecord v : familyVehicles) if (name.equals(v.getOwnerName())) totalVehs++;
            List<SalaryGroup> salaryGroups = classifiedSalaryGroups(name);
            if (salaryGroups != null && !salaryGroups.isEmpty()) {
                BigDecimal personSalary = BigDecimal.ZERO;
                for (SalaryGroup g : salaryGroups) personSalary = personSalary.add(g.amount);
                totalSalary += personSalary.doubleValue();
                hasSalary = true;
            }
            List<FinanceGroup> financeGroups = classifiedFinanceGroups(name);
            if (financeGroups != null && !financeGroups.isEmpty()) {
                hasInvestRecord = true;
                BigDecimal personOut = BigDecimal.ZERO, personIn = BigDecimal.ZERO;
                for (FinanceGroup g : financeGroups) {
                    personOut = personOut.add(g.outflow);
                    personIn = personIn.add(g.inflow);
                }
                // 理财类净额（与收支缺口同口径）：证券基金 + 家庭保险 + 信托理财，可为负，不含存款
                investNet = investNet.add(personOut.subtract(personIn));
            }
            // 存款直接复用存款小节的那份账户数据（同一出口，不另算一遍）；余额为「—」的账户不计入
            List<DepositAccount> depositAccounts = depositAccounts(name);
            if (depositAccounts != null && !depositAccounts.isEmpty()) {
                hasDeposit = true;
                for (DepositAccount d : depositAccounts) {
                    if (d.balance != null) depositTotal = depositTotal.add(d.balance);
                }
            }
        }
        // KPI 卡顺序：工资收入 → 存款 → 理财 → 房产 → 车辆（与下方详情区顺序一致，点击卡定位到对应 section）
        addClickableStatCard("工资收入", hasSalary ? formatAmount(BigDecimal.valueOf(totalSalary)) : "未检出", UIConstants.SALARY_FG, "工资收入");
        String depositText = hasDeposit
                ? String.format("%.2f 万元", depositTotal.doubleValue() / 10000.0) : "未检出";
        addClickableStatCard("存款", depositText, hasDeposit ? UIConstants.MONEY_IN_FG : Color.GRAY, "存款");
        String investText;
        Color investColor;
        if (hasInvestRecord) {
            investText = String.format("%.2f 万元", investNet.doubleValue() / 10000.0);
            investColor = investNet.signum() < 0 ? Color.GRAY : UIConstants.SALARY_FG;
        } else {
            investText = "未检出";
            investColor = Color.GRAY;
        }
        addClickableStatCard("理财", investText, investColor, "理财信息");
        String propText = totalProps + " 套";
        if (totalArea.compareTo(BigDecimal.ZERO) > 0) propText += " / " + String.format("%.1f m\u00B2", totalArea.doubleValue());
        addClickableStatCard("房产", propText, UIConstants.INFO_COLOR, "房产信息");
        addClickableStatCard("车辆", totalVehs + " 辆", UIConstants.STAR_ORANGE, "车辆信息");
        familyStatCardsPanel.revalidate(); familyStatCardsPanel.repaint();
    }

    /** 创建可点击 KPI 卡：鼠标悬停变手型，点击滚动到下方标题匹配的详情小节 */
    private void addClickableStatCard(String label, String value, Color color, String sectionTitlePrefix) {
        JPanel card = createAnomalyStatCard(label, value, color);
        card.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        card.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) { scrollToSection(sectionTitlePrefix); }
        });
        familyStatCardsPanel.add(card);
    }

    /** 让详情滚动面板滚到标题以指定前缀开头的小节（理财按子类拆节后不能再按固定序号定位） */
    private void scrollToSection(String sectionTitlePrefix) {
        JScrollPane scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, familyContentPanel);
        if (scroll == null) return;
        for (int i = 0; i < sectionTitles.size(); i++) {
            if (!sectionTitles.get(i).startsWith(sectionTitlePrefix)) continue;
            int componentIndex = i < sectionLocations.size() ? sectionLocations.get(i) : -1;
            Component[] comps = familyContentPanel.getComponents();
            if (componentIndex < 0 || componentIndex >= comps.length) return;
            scroll.getVerticalScrollBar().setValue(comps[componentIndex].getBounds().y);
            familyContentPanel.revalidate();
            return;
        }
    }

    /**
     * 获取指定人员的工资总额（分类口径：SUB_SALARY 转入）
     */
    public java.math.BigDecimal getPersonSalaryTotal(String personName) {
        List<SalaryGroup> groups = classifiedSalaryGroups(personName);
        if (groups == null || groups.isEmpty()) return java.math.BigDecimal.ZERO;
        java.math.BigDecimal total = java.math.BigDecimal.ZERO;
        for (SalaryGroup g : groups) total = total.add(g.amount);
        return total;
    }

    /**
     * 获取指定人员的理财类净额（证券基金/家庭保险/信托理财：支出 − 流入，可为负，与收支缺口同口径）
     */
    public BigDecimal getPersonInvestmentTotal(String personName) {
        List<FinanceGroup> groups = classifiedFinanceGroups(personName);
        if (groups == null || groups.isEmpty()) return BigDecimal.ZERO;
        BigDecimal outflow = BigDecimal.ZERO, inflow = BigDecimal.ZERO;
        for (FinanceGroup g : groups) {
            outflow = outflow.add(g.outflow);
            inflow = inflow.add(g.inflow);
        }
        return outflow.subtract(inflow);
    }

    /** 判断指定人员是否有理财交易记录（不论净流出是否为0） */
    public boolean hasPersonInvestmentRecord(String personName) {
        List<FinanceGroup> groups = classifiedFinanceGroups(personName);
        return groups != null && !groups.isEmpty();
    }

    /**
     * 纵向堆叠面板：Scrollable + 自绘布局 + setBounds 强制贴左铺满
     * 替代 BoxLayout + doLayout hack，避免子组件首选宽度为 0 时被 JViewport 水平居中
     */
    private static class VerticalStackPanel extends JPanel implements Scrollable {
        VerticalStackPanel() {
            super();
            setLayout(new VerticalStackLayout());
        }
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) { return 20; }
        @Override public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) { return 60; }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }

        @Override public void setBounds(int x, int y, int w, int h) {
            Container parent = getParent();
            if (parent != null && parent.getWidth() > 0) {
                x = 0;
                w = parent.getWidth();
            }
            super.setBounds(x, y, w, h);
        }

        private static class VerticalStackLayout implements LayoutManager {
            @Override public void addLayoutComponent(String name, Component comp) {}
            @Override public void removeLayoutComponent(Component comp) {}
            @Override public Dimension preferredLayoutSize(Container parent) {
                Insets ins = parent.getInsets();
                int w = 0, h = 0;
                for (Component c : parent.getComponents()) {
                    if (!c.isVisible()) continue;
                    Dimension p = c.getPreferredSize();
                    w = Math.max(w, p.width);
                    h += p.height;
                }
                return new Dimension(w + ins.left + ins.right, h + ins.top + ins.bottom);
            }
            @Override public Dimension minimumLayoutSize(Container parent) { return preferredLayoutSize(parent); }
            @Override public void layoutContainer(Container parent) {
                Insets ins = parent.getInsets();
                int width = parent.getWidth() - ins.left - ins.right;
                int y = ins.top;
                for (Component c : parent.getComponents()) {
                    if (!c.isVisible()) continue;
                    Dimension p = c.getPreferredSize();
                    c.setBounds(ins.left, y, width, p.height);
                    y += p.height;
                }
            }
        }
    }
}
