package com.bankflow.ui.visualization;

import com.bankflow.model.DataSourceStatus;
import com.bankflow.model.RelationshipInfo;
import com.bankflow.model.BankAccountInfo;
import com.bankflow.model.PropertyRecord;
import com.bankflow.model.TaxIncomeRecord;
import com.bankflow.model.VehicleRecord;
import com.bankflow.model.TransactionRecord;
import com.bankflow.analysis.AddressAnalyzer;
import com.bankflow.ui.UIConstants;
import com.bankflow.util.SalaryDetector;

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
    private Map<String, List<String[]>> personSalaryMap;
    private Map<String, Set<String>> personSalaryCounterparties; // 每人的已判定薪资对手方名称（用于投资检测排除）
    /** 每人的薪资对手方归桶明细：人名 → (对手方 → [进账, 出账])。收支缺口复用同一份数据，保证口径一致 */
    private Map<String, Map<String, BigDecimal[]>> personSalaryCpFlows;
    /** 每人的理财对手方归桶明细：人名 → (对手方 → [赎回进账, 申购出账])。收支缺口复用同一份数据 */
    private Map<String, Map<String, BigDecimal[]>> personInvestCpFlows;
    private Map<String, BigDecimal> personInvestmentMap; // 每人的理财净流出
    private Map<String, List<String[]>> personInvestmentDetailMap; // 每人的理财明细：[对手方, 收入(赎回), 支出(申购), 笔数]
    private List<String> familySelectedSubjects;

    // 流水数据（用于薪资/理财扫描）
    private List<TransactionRecord> transactions;
    /** 本方名称(清洗后) → 该主体的流水，按流水列表对象同一性懒建、跨主体复用 */
    private Map<String, List<TransactionRecord>> nameIndex;
    private List<TransactionRecord> nameIndexSource;
    /** 名称清洗：去掉空格/全角空格/零宽字符，与 TransactionRecord 的 nameClean 口径一致 */
    private static final java.util.regex.Pattern NAME_WS = java.util.regex.Pattern.compile("[\\s　​]");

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
        com.bankflow.ui.theme.UnderlineTabbedPaneUI.apply(subTabbedPane);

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

    /** 透传穿透回调：双击履历叠加明细/不明流入明细时在汇总流水中定位原始行 */
    public void setPenetrateCallback(java.util.function.Consumer<List<String>> callback) {
        if (resumeTimelineTab != null) resumeTimelineTab.setPenetrateCallback(callback);
        if (incomeGapPanel != null) incomeGapPanel.setPenetrateCallback(callback);
    }

    /** 透传按对手方+时间范围筛选回调：双击可疑对手方时在汇总流水按 (目标人员, 对手方, 起始月, 结束月) 筛选 */
    public void setFilterByCounterpartyCallback(ResumeTimelineTab.QuadFilter callback) {
        if (resumeTimelineTab != null) resumeTimelineTab.setFilterByCounterpartyCallback(callback);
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

        // 工资与理财共用一次全量扫描（94 万行的两次遍历合并为一次）
        detectFamilyAssets();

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
                incomeGapPanel.setData(getTransactionNameIndex(),
                        personSalaryCpFlows, personInvestCpFlows, taxIncomeRecords,
                        this.familyProperties, this.familyVehicles);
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
        JLabel hint = new JLabel("<html><div style='padding:40px;text-align:center;color:#999;'>"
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
        for (String personName : selectedNames) {
            familyContentPanel.add(createFamilySectionPanel("工资收入", createSalaryTable(personName)));
            familyContentPanel.add(createFamilySectionPanel("理财信息", createInvestmentTable(personName)));
            familyContentPanel.add(createFamilySectionPanel("房产信息", createPropertyTable(personName)));
            familyContentPanel.add(createFamilySectionPanel("车辆信息", createVehicleTable(personName)));
            JPanel separator = new JPanel(); separator.setBackground(UIConstants.BORDER_LIGHT);
            separator.setPreferredSize(new Dimension(0, 1)); separator.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1));
            familyContentPanel.add(separator);
            familyContentPanel.add(Box.createVerticalStrut(UIConstants.SPACING_MD));
        }
        familyContentPanel.revalidate(); familyContentPanel.repaint();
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
        List<String[]> salaries = personSalaryMap.get(personName);
        if (salaries == null || salaries.isEmpty()) return null;
        String[] columnNames = {"发薪单位", "净流入(万元)", "交易笔数"};
        Object[][] data = new Object[salaries.size()][3];
        for (int i = 0; i < salaries.size(); i++) {
            data[i][0] = salaries.get(i)[0];
            try {
                double netYuan = Double.parseDouble(salaries.get(i)[1]);
                data[i][1] = String.format("%.2f", netYuan / 10000.0);
            } catch (Exception e) {
                data[i][1] = salaries.get(i)[1];
            }
            data[i][2] = salaries.get(i)[2] + " 笔";
        }
        JTable table = createStyledTable(data, columnNames);
        table.getColumnModel().getColumn(0).setPreferredWidth(200); table.getColumnModel().getColumn(1).setPreferredWidth(120); table.getColumnModel().getColumn(2).setPreferredWidth(80);
        applyTablePreferredSize(table); return table;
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
        for (int i = 0; i < personProps.size(); i++) { PropertyRecord p = personProps.get(i); data[i][0] = p.getLocation(); data[i][1] = p.getArea() != null ? p.getArea().toPlainString() : ""; data[i][2] = p.getPurpose(); data[i][3] = p.getTransactionAmount() != null ? p.getTransactionAmount().toPlainString() : ""; data[i][4] = p.getStatus(); data[i][5] = p.getRegisterDate(); data[i][6] = p.getCoOwnership(); }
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
     * 理财明细表：按对手方展示申购/赎回/净流出（净赎回标红提示）
     */
    private JTable createInvestmentTable(String personName) {
        List<String[]> details = personInvestmentDetailMap != null ? personInvestmentDetailMap.get(personName) : null;
        if (details == null || details.isEmpty()) return null;
        // 按净流出降序（净流出的排前面，净赎回的排后面）
        List<String[]> sorted = new ArrayList<>(details);
        sorted.sort((a, b) -> new BigDecimal(b[3]).compareTo(new BigDecimal(a[3])));
        String[] columnNames = {"理财机构", "申购(万元)", "赎回(万元)", "净流出(万元)", "交易笔数"};
        Object[][] data = new Object[sorted.size()][5];
        for (int i = 0; i < sorted.size(); i++) {
            String[] d = sorted.get(i);
            data[i][0] = d[0];
            data[i][1] = String.format("%.2f", new BigDecimal(d[2]).doubleValue() / 10000.0);
            data[i][2] = String.format("%.2f", new BigDecimal(d[1]).doubleValue() / 10000.0);
            data[i][3] = String.format("%.2f", new BigDecimal(d[3]).doubleValue() / 10000.0);
            data[i][4] = d[4] + " 笔";
        }
        JTable table = createStyledTable(data, columnNames);
        // 净流出列：负值（净赎回）标红
        table.getColumnModel().getColumn(3).setCellRenderer(new javax.swing.table.DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                Component c = super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
                String text = value != null ? value.toString() : "";
                if (text.startsWith("-")) { setForeground(UIConstants.DANGER_COLOR); } else { setForeground(UIConstants.TEXT_PRIMARY); }
                return c;
            }
        });
        table.getColumnModel().getColumn(0).setPreferredWidth(220); table.getColumnModel().getColumn(1).setPreferredWidth(100);
        table.getColumnModel().getColumn(2).setPreferredWidth(100); table.getColumnModel().getColumn(3).setPreferredWidth(110); table.getColumnModel().getColumn(4).setPreferredWidth(80);
        applyTablePreferredSize(table); return table;
    }

    private void updateFamilyStatCards(List<String> names) {
        familyStatCardsPanel.removeAll();
        int totalProps = 0; BigDecimal totalArea = BigDecimal.ZERO; int totalVehs = 0; double totalSalary = 0; boolean hasSalary = false;
        BigDecimal investNetOutflow = BigDecimal.ZERO; boolean hasInvest = false; boolean hasInvestDetail = false; boolean hasInvestRecord = false;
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
            List<String[]> salaries = personSalaryMap.get(name);
            if (salaries != null) for (String[] s : salaries) { try { totalSalary += Double.parseDouble(s[1]); hasSalary = true; } catch (Exception ignored) {} }
            BigDecimal personInvest = personInvestmentMap != null ? personInvestmentMap.get(name) : null;
            if (personInvest != null) {
                hasInvestRecord = true;
                if (personInvest.compareTo(BigDecimal.ZERO) > 0) {
                    investNetOutflow = investNetOutflow.add(personInvest);
                    hasInvest = true;
                }
            }
            if (!hasInvestDetail && personInvestmentDetailMap != null && personInvestmentDetailMap.containsKey(name)) {
                hasInvestDetail = true;
            }
        }
        // KPI 卡顺序：工资收入 → 理财 → 房产 → 车辆（与下方详情区顺序一致，点击卡定位到对应 section）
        addClickableStatCard("工资收入", hasSalary ? formatAmount(BigDecimal.valueOf(totalSalary)) : "未检出", UIConstants.SALARY_FG, 0);
        String investText;
        Color investColor;
        if (hasInvest) {
            investText = String.format("%.2f 万元", investNetOutflow.doubleValue() / 10000.0);
            investColor = UIConstants.SALARY_FG;
        } else if (hasInvestRecord || hasInvestDetail) {
            investText = "已赎回";
            investColor = Color.GRAY;
        } else {
            investText = "未检出";
            investColor = Color.GRAY;
        }
        addClickableStatCard("理财", investText, investColor, 1);
        String propText = totalProps + " 套";
        if (totalArea.compareTo(BigDecimal.ZERO) > 0) propText += " / " + String.format("%.1f m\u00B2", totalArea.doubleValue());
        addClickableStatCard("房产", propText, UIConstants.INFO_COLOR, 2);
        addClickableStatCard("车辆", totalVehs + " 辆", UIConstants.STAR_ORANGE, 3);
        familyStatCardsPanel.revalidate(); familyStatCardsPanel.repaint();
    }

    /** 创建可点击 KPI 卡：鼠标悬停变手型，点击滚动到下方对应详情 section */
    private void addClickableStatCard(String label, String value, Color color, int sectionIndex) {
        JPanel card = createAnomalyStatCard(label, value, color);
        card.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        card.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) { scrollToSection(sectionIndex); }
        });
        familyStatCardsPanel.add(card);
    }

    /** 让详情滚动面板滚到指定 section（0=工资, 1=理财, 2=房产, 3=车辆） */
    private void scrollToSection(int sectionIndex) {
        JScrollPane scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, familyContentPanel);
        if (scroll == null) return;
        Component[] comps = familyContentPanel.getComponents();
        // VerticalStackPanel 里 section 按顺序连续排布（工资→理财→房产→车辆），最后才是一组 separator+strut；
        // 所以目标索引就是 sectionIndex 本身，不需要乘系数
        int targetIdx = Math.min(sectionIndex, comps.length - 1);
        Rectangle bounds = comps[targetIdx].getBounds();
        scroll.getVerticalScrollBar().setValue(bounds.y);
        familyContentPanel.revalidate();
    }

    /**
     * 一次性检测家庭成员的疑似工资与投资理财。
     * 两者共用同一份「本方名称 → 对手方」归桶结果，全量流水只扫一遍
     * （原先是两个方法各自扫一遍，94 万行 × 2）。
     */
    private void detectFamilyAssets() {
        this.personSalaryMap = new LinkedHashMap<>();
        this.personSalaryCounterparties = new LinkedHashMap<>();
        this.personSalaryCpFlows = new LinkedHashMap<>();
        this.personInvestCpFlows = new LinkedHashMap<>();
        this.personInvestmentMap = new LinkedHashMap<>();
        this.personInvestmentDetailMap = new LinkedHashMap<>();
        if (transactions == null || transactions.isEmpty()) return;
        Set<String> allPersons = collectFamilyPersons();
        if (allPersons.isEmpty()) return;

        // 只扫家庭成员自己的流水：按本方名称建一次索引（94 万行只建一次，跨主体复用），
        // 之后每次切换主体只需遍历这几千条记录，而不是全量 94 万行 × 逐条 trim。
        Map<String, List<TransactionRecord>> index = getTransactionNameIndex();
        Map<String, Map<String, BigDecimal[]>> personCpAmount = new LinkedHashMap<>();
        Map<String, Map<String, Set<String>>> personCpMonths = new LinkedHashMap<>();
        for (String person : allPersons) {
            List<TransactionRecord> personRecords = index.get(cleanName(person));
            if (personRecords == null || personRecords.isEmpty()) continue;
            for (TransactionRecord record : personRecords) {
                try {
                    String counterparty = record.counterpartyClean != null
                            ? record.counterpartyClean
                            : (record.counterparty != null ? record.counterparty.trim() : "");
                    if (counterparty.isEmpty()) continue;
                    BigDecimal amount = record.amount;
                    if (amount == null || amount.compareTo(BigDecimal.ZERO) == 0) continue;
                    String dc = record.debitCredit != null ? record.debitCredit.trim() : "";
                    boolean isIncome = dc.contains("进") || dc.contains("贷") || dc.contains("收");
                    BigDecimal[] flow = personCpAmount
                            .computeIfAbsent(person, k -> new LinkedHashMap<>())
                            .computeIfAbsent(counterparty, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
                    if (isIncome) flow[0] = flow[0].add(amount); else flow[1] = flow[1].add(amount);
                    flow[2] = flow[2].add(BigDecimal.ONE);
                    if (record.time != null) {
                        personCpMonths.computeIfAbsent(person, k -> new LinkedHashMap<>())
                                .computeIfAbsent(counterparty, k -> new LinkedHashSet<>())
                                .add(record.time.getYear() + "-" + record.time.getMonthValue());
                    }
                } catch (Exception ignored) {}
            }
        }

        for (Map.Entry<String, Map<String, BigDecimal[]>> personEntry : personCpAmount.entrySet()) {
            String personName = personEntry.getKey();
            Map<String, Set<String>> cpMonthsMap = personCpMonths.get(personName);
            List<String[]> salaries = new ArrayList<>();
            for (Map.Entry<String, BigDecimal[]> entry : personEntry.getValue().entrySet()) {
                String cpName = entry.getKey(); BigDecimal[] flow = entry.getValue();
                BigDecimal income = flow[0], expense = flow[1]; int txCount = flow[2].intValue();
                Set<String> months = cpMonthsMap != null ? cpMonthsMap.get(cpName) : null;
                // 委托给统一薪资判定工具类
                if (!SalaryDetector.isSuspectedSalary(cpName, txCount, income, expense, months)) continue;
                double netIncome = income.subtract(expense).doubleValue();
                salaries.add(new String[]{cpName, String.format("%.2f", netIncome), String.valueOf(txCount)});
            }
            if (!salaries.isEmpty()) {
                personSalaryMap.put(personName, salaries);
                // 收集薪资对手方名称，用于投资检测排除
                Set<String> cpNames = new LinkedHashSet<>();
                Map<String, BigDecimal[]> cpFlows = new LinkedHashMap<>();
                for (String[] s : salaries) {
                    cpNames.add(s[0]);
                    BigDecimal[] flow = personEntry.getValue().get(s[0]);
                    if (flow != null) cpFlows.put(s[0], new BigDecimal[]{flow[0], flow[1]});
                }
                personSalaryCounterparties.put(personName, cpNames);
                personSalaryCpFlows.put(personName, cpFlows);
            }

            // 理财：同一份归桶结果里筛出投资类对手方（排除已判定为工资的对手方）
            // 留存明细：[对手方, 收入(赎回), 支出(申购), 净流出, 笔数]
            List<String[]> details = new ArrayList<>();
            Map<String, BigDecimal[]> investCpFlows = new LinkedHashMap<>();
            BigDecimal totalPurchase = BigDecimal.ZERO;   // 申购总额（所有对手方）
            BigDecimal totalRedemption = BigDecimal.ZERO; // 赎回总额（所有对手方）
            Set<String> salaryCps = personSalaryCounterparties.get(personName);
            for (Map.Entry<String, BigDecimal[]> cpEntry : personEntry.getValue().entrySet()) {
                String cpName = cpEntry.getKey();
                if (salaryCps != null && salaryCps.contains(cpName)) continue;
                if (!isInvestmentCounterparty(cpName)) continue;
                BigDecimal[] flow = cpEntry.getValue();
                BigDecimal cpNet = flow[1].subtract(flow[0]); // 支出(申购) - 收入(赎回)
                details.add(new String[]{cpName, flow[0].toPlainString(), flow[1].toPlainString(),
                        cpNet.toPlainString(), String.valueOf(flow[2].intValue())});
                investCpFlows.put(cpName, new BigDecimal[]{flow[0], flow[1]});
                totalPurchase = totalPurchase.add(flow[1]);
                totalRedemption = totalRedemption.add(flow[0]);
            }
            if (!details.isEmpty()) {
                personInvestmentDetailMap.put(personName, details);
                personInvestCpFlows.put(personName, investCpFlows);
                // 按人汇总净流出：申购总额 - 赎回总额，仅当 > 0 时计入理财资产
                BigDecimal netOutflow = totalPurchase.subtract(totalRedemption);
                if (netOutflow.compareTo(BigDecimal.ZERO) > 0) {
                    personInvestmentMap.put(personName, netOutflow);
                }
            }
        }
    }

    /** 本方名称（清洗后）→ 流水列表。按流水列表对象同一性懒建，一次案件只建一次 */
    private Map<String, List<TransactionRecord>> getTransactionNameIndex() {
        int rows = transactions == null ? 0 : transactions.size();
        if (nameIndex != null && nameIndexSource == transactions) {
            com.bankflow.util.TimingLogger.record("click.index.name", 0,
                    "hit=true rows=" + rows + " keys=" + nameIndex.size());
            return nameIndex;
        }
        long t0 = System.nanoTime();
        Map<String, List<TransactionRecord>> index = new java.util.HashMap<>();
        if (transactions != null) {
            for (TransactionRecord r : transactions) {
                String key = r.nameClean != null ? r.nameClean : cleanName(r.name);
                if (key.isEmpty()) continue;
                index.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
            }
        }
        nameIndex = index;
        nameIndexSource = transactions;
        com.bankflow.util.TimingLogger.record("click.index.name",
                (System.nanoTime() - t0) / 1_000_000,
                "hit=false rows=" + rows + " keys=" + index.size());
        return index;
    }

    private static String cleanName(String raw) {
        return raw == null ? "" : NAME_WS.matcher(raw).replaceAll("");
    }

    /** 投资理财类对手方判定（唯一来源，收支缺口复用本判定的结果；含原缺口侧关键词并集） */
    private static boolean isInvestmentCounterparty(String counterparty) {
        return counterparty.contains("证券") || counterparty.contains("基金") || counterparty.contains("理财")
                || counterparty.contains("信托") || counterparty.contains("投资") || counterparty.contains("资管")
                || counterparty.contains("资产管理") || counterparty.contains("期货") || counterparty.contains("股权")
                || counterparty.contains("申购") || counterparty.contains("赎回")
                || counterparty.contains("保险") || counterparty.contains("人寿") || counterparty.contains("财险")
                || counterparty.contains("寿险") || counterparty.contains("年金") || counterparty.contains("股票")
                || counterparty.contains("债券")
                // 产品名不含"理财/基金"字样但确属理财申购赎回（建行乾元系列、财富系列、存款类）
                || counterparty.contains("乾元") || counterparty.contains("日鑫月溢")
                || counterparty.contains("日新月异") || counterparty.contains("建行财富")
                || counterparty.contains("大额存单") || counterparty.contains("结构性存款")
                || counterparty.contains("国债") || counterparty.contains("贵金属")
                || counterparty.contains("积存金");
    }

    /** 家庭成员集合：本人 + 房产/车辆持有人 + 家庭关系对象（去空） */
    private Set<String> collectFamilyPersons() {
        Set<String> allPersons = new LinkedHashSet<>();
        if (familySelectedSubjects != null) allPersons.addAll(familySelectedSubjects);
        for (PropertyRecord p : familyProperties) allPersons.add(p.getOwnerName());
        for (VehicleRecord v : familyVehicles) allPersons.add(v.getOwnerName());
        allPersons.addAll(familyRelationMap.keySet());
        allPersons.remove(null);
        return allPersons;
    }

    /**
     * 获取指定人员的疑似薪资总额
     */
    public java.math.BigDecimal getPersonSalaryTotal(String personName) {
        if (personSalaryMap == null) return java.math.BigDecimal.ZERO;
        List<String[]> salaries = personSalaryMap.get(personName);
        if (salaries == null || salaries.isEmpty()) return java.math.BigDecimal.ZERO;
        java.math.BigDecimal total = java.math.BigDecimal.ZERO;
        for (String[] s : salaries) {
            try { total = total.add(new java.math.BigDecimal(s[1])); } catch (Exception ignored) {}
        }
        return total;
    }

    /**
     * 获取指定人员的理财净流出总额
     */
    public BigDecimal getPersonInvestmentTotal(String personName) {
        if (personInvestmentMap == null) return BigDecimal.ZERO;
        BigDecimal val = personInvestmentMap.get(personName);
        return val != null ? val : BigDecimal.ZERO;
    }

    /** 判断指定人员是否有理财交易记录（无论净流出是否为0） */
    public boolean hasPersonInvestmentRecord(String personName) {
        if (personInvestmentMap != null && personInvestmentMap.containsKey(personName)) return true;
        if (personInvestmentDetailMap != null && personInvestmentDetailMap.containsKey(personName)) return true;
        return false;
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
