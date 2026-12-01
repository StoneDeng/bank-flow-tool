package com.bankflow.ui.visualization;

import com.bankflow.model.DataSourceStatus;
import com.bankflow.model.RelationshipInfo;
import com.bankflow.model.BankAccountInfo;
import com.bankflow.model.PropertyRecord;
import com.bankflow.model.TaxIncomeRecord;
import com.bankflow.model.VehicleRecord;
import com.bankflow.model.TransactionRecord;
import com.bankflow.analysis.AddressAnalyzer;
import com.bankflow.analysis.IncomeGapAnalyzer;
import com.bankflow.ui.UIConstants;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.JTableHeader;
import java.awt.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.List;

import static com.bankflow.ui.visualization.TabUIHelper.*;

/**
 * 人物画像分析页签（原：家庭资产分析）
 * 现有子页签：家庭资产、地址碰撞、履历时间轴；后续消费画像等画像类子页签直接在此添加
 */
public class FamilyAssetTab extends JPanel {

    private JList<String> familyPersonList;
    private DefaultListModel<String> familyPersonListModel;
    private JPanel familyStatCardsPanel;
    private JPanel familyContentPanel;

    // 家庭资产数据
    private List<PropertyRecord> familyProperties;
    private List<VehicleRecord> familyVehicles;
    /** 各数据源采集状态；用于把“未采集/解析失败”与“确实没有”区分开 */
    private Map<String, DataSourceStatus> dataSourceStatuses = new HashMap<>();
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
    /** 详情区小节标题（按渲染顺序），KPI 卡点击时按标题前缀定位 */
    private final List<String> sectionTitles = new ArrayList<>();
    /** 与 sectionTitles 一一对应的组件下标（小节之间夹着 separator/strut，不能按序号直接推算） */
    private final List<Integer> sectionLocations = new ArrayList<>();
    /** 无对手方但按备注/摘要等识别出的工资行显示名 */
    private static final String NO_COUNTERPARTY_SALARY_LABEL = "无对手方的备注型工资";
    /** 无对手方但按备注等识别出的理财行显示名 */
    private static final String NO_COUNTERPARTY_FINANCE_LABEL = "无对手方的备注型理财";

    /** 全案流水：透传给履历时间轴，并用于收支缺口日志 */
    private List<TransactionRecord> transactions;

    // 子页签
    private JTabbedPane subTabbedPane;
    private AddressCollisionTab addressCollisionTab;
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

        familyStatCardsPanel = createStatCardsPanel(4);
        rightPanel.add(familyStatCardsPanel, BorderLayout.NORTH);

        familyContentPanel = new VerticalStackPanel();
        familyContentPanel.setBackground(SECTION_BG);
        JScrollPane contentScroll = createStyledScrollPane(familyContentPanel);
        rightPanel.add(contentScroll, BorderLayout.CENTER);

        splitPane.setLeftComponent(leftPanel);
        splitPane.setRightComponent(rightPanel);
        familyAssetPanel.add(splitPane, BorderLayout.CENTER);

        subTabbedPane.addTab("家庭资产", familyAssetPanel);

        // Tab 2: 地址碰撞
        addressCollisionTab = new AddressCollisionTab();
        subTabbedPane.addTab("地址碰撞", addressCollisionTab);

        // Tab 3: 履历时间轴
        resumeTimelineTab = new ResumeTimelineTab();
        subTabbedPane.addTab("履历时间轴", resumeTimelineTab);

        // Tab 4: 关联企业（人企任职关系）
        affiliationPanel = new AffiliationPanel(AffiliationPanel.Mode.PERSON);
        subTabbedPane.addTab("关联企业", affiliationPanel);

        // Tab 5: 收支缺口审计（合法收入 vs 资产消费缺口）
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

    /** 透传银行账户信息（定向查询），供履历时间轴按身份证号绑定同名账户 */
    public void setBankAccountInfoMap(Map<String, List<BankAccountInfo>> bankAccountInfoMap) {
        if (resumeTimelineTab != null) resumeTimelineTab.setBankAccountInfoMap(bankAccountInfoMap);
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
    public void setDataSourceStatuses(Map<String, DataSourceStatus> statuses) {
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
        if (addressCollisionTab != null) addressCollisionTab.clearAll();
        if (resumeTimelineTab != null) resumeTimelineTab.clearAll();
        if (affiliationPanel != null) affiliationPanel.clearAll();
        if (incomeGapPanel != null) incomeGapPanel.clearAll();
        transactions = null; // 清掉旧的流水，避免切案件后仍用上一案件数据做碰撞
        personCategorySummaries = new LinkedHashMap<>();
        showFamilyAssetEmptyHint();
    }

    /**
     * 设置地址碰撞分析数据
     */
    public void setAddressCollisionData(List<AddressAnalyzer.AddressCollisionResult> collisions,
                                         List<PropertyRecord> properties,
                                         List<AddressAnalyzer.AddressEntry> addresses) {
        if (addressCollisionTab != null) {
            addressCollisionTab.setAddressCollisionData(collisions, properties, addresses);
        }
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
        familyContentPanel.add(createFamilySectionPanel(title, table));
        sectionTitles.add(title);
        sectionLocations.add(familyContentPanel.getComponentCount() - 1);
    }

    private JPanel createFamilySectionPanel(String title, JTable table) {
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
            JComponent titleLabel = com.bankflow.ui.theme.UIComponents.sectionHeader(title);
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
            JComponent titleLabel = com.bankflow.ui.theme.UIComponents.sectionHeader(title);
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
        String key;
        String collectedEmptyText;
        if ("房产信息".equals(sectionTitle)) {
            key = "property";
            collectedEmptyText = "已采集房产登记，该人员名下无记录";
        } else if ("车辆信息".equals(sectionTitle)) {
            key = "vehicle";
            collectedEmptyText = "已采集车辆登记，该人员名下无记录";
        } else {
            key = "bank_flow";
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
     * 理财明细小节：证券基金 / 家庭保险 / 信托理财 各一个独立小节、各一张表，
     * 无数据的小节省略；每节末尾一行小计（可双击穿透）。
     */
    private void addInvestmentSections(String personName) {
        List<FinanceGroup> groups = classifiedFinanceGroups(personName);
        if (groups == null || groups.isEmpty()) return;
        String[] wealthSubs = {
                com.bankflow.analysis.TransactionCategoryAnalyzer.SUB_SECURITIES,
                com.bankflow.analysis.TransactionCategoryAnalyzer.SUB_INSURANCE,
                com.bankflow.analysis.TransactionCategoryAnalyzer.SUB_FINANCE};
        for (String sub : wealthSubs) {
            List<FinanceGroup> list = new ArrayList<>();
            for (FinanceGroup g : groups) if (sub.equals(g.sub)) list.add(g);
            if (list.isEmpty()) continue;
            addFamilySection("理财信息 · " + sub, createWealthSubTable(personName, sub, list));
        }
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
                // 理财类净额（与收支缺口同口径）：证券基金 + 家庭保险 + 信托理财，可为负
                investNet = investNet.add(personOut.subtract(personIn));
            }
        }
        // KPI 卡顺序：工资收入 → 理财 → 房产 → 车辆（与下方详情区顺序一致，点击卡定位到对应 section）
        addClickableStatCard("工资收入", hasSalary ? formatAmount(BigDecimal.valueOf(totalSalary)) : "未检出", UIConstants.SALARY_FG, "工资收入");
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
