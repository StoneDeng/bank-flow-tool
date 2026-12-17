package com.bankflow.ui.visualization;

import com.bankflow.analysis.AddressAnalyzer;
import com.bankflow.analysis.PlateCollisionAnalyzer;
import com.bankflow.model.CounterpartyRelation;
import com.bankflow.model.PersonInfo;
import com.bankflow.model.PropertyRecord;
import com.bankflow.model.TransactionRecord;
import com.bankflow.ui.UIConstants;
import com.bankflow.ui.theme.DialogStyle;

import javax.swing.*;
import javax.swing.RowSorter.SortKey;
import javax.swing.border.EmptyBorder;
import javax.swing.border.TitledBorder;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.text.DecimalFormat;
import java.util.*;
import java.util.List;
import java.util.function.Supplier;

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
 * 关系与碰撞页签 - 子页签：人员列表 / 交集分析 / 地址碰撞 / 车牌碰撞 / 柜员碰撞 / 时间碰撞。
 * 人员主体隐藏「时间碰撞」；企业主体时「地址碰撞」文案切换为「地址聚集」。
 */
public class RelatedPersonAnalysisTab extends JPanel {

    private JTabbedPane subTabbedPane;

    // ======== 人物列表 ========
    private JPanel personListPanel;
    private JTable counterpartyTable;
    private DefaultTableModel counterpartyTableModel;
    private TableRowSorter<DefaultTableModel> cpSorter;
    /** 关联人表格列名：批量灌入新模型时复用，避免列被重置 */
    private static final String[] CP_COLUMNS = {"关联人", "笔数", "转入", "转出", "净流入", "时间范围", "来源"};
    private JTextField counterpartySearchField;
    private JLabel counterpartyTitleLabel;
    private java.awt.CardLayout rightCardLayout;
    private JPanel rightContentPanel;
    private JDialog currentDetailDialog; // 当前打开的关联人详情弹窗（切换/重开时先关闭，避免堆叠）
    private Map<String, List<CounterpartyRelation>> allCounterpartyRelations;
    private Map<String, PersonInfo> allPersonsMap;
    private Map<String, PersonInfo> allPersonsByIdCard; // 按身份证号索引（解决同名不同人）
    private String currentPersonName; // 当前显示的人员名称（由外部设置）
    private String currentCounterpartyName; // 当前查看详情的关联人姓名
    private List<com.bankflow.model.TransactionRecord> crossTransactions; // 交叉对照数据源：全量流水（双腿）
    private Runnable summaryFlowCallback; // 查看汇总流水回调

    // ======== 交集分析 ========
    private CollisionAnalysisTab collisionAnalysisTab;
    // ======== 地址碰撞 / 地址聚集（同一实例，按主体类型切文案与过滤） ========
    private AddressCollisionTab addressCollisionTab;
    // ======== 车牌碰撞（车辆登记 + 同车违章 + 机动车违章信息） ========
    private PlateCollisionTab plateCollisionTab;
    // ======== 现金柜员碰撞 ========
    private TellerCollisionTab tellerCollisionTab;
    // ======== 时间碰撞（仅企业主体可见） ========
    private TimeCollisionPanel timeCollisionPanel;

    public RelatedPersonAnalysisTab() {
        setLayout(new BorderLayout());
        setBackground(PAGE_BG);

        subTabbedPane = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
        subTabbedPane.setFont(LABEL_FONT);
        com.bankflow.ui.theme.UnderlineTabbedPaneUI.applySub(subTabbedPane);

        // 1. 人物列表
        personListPanel = createPersonListPanel();
        subTabbedPane.addTab("关联人员", personListPanel);

        // 2. 交集分析
        collisionAnalysisTab = new CollisionAnalysisTab();
        subTabbedPane.addTab("交集分析", collisionAnalysisTab);

        // 3. 地址碰撞 / 地址聚集：同一个实例，按主体类型切文案与过滤
        addressCollisionTab = new AddressCollisionTab();
        subTabbedPane.addTab("地址碰撞", addressCollisionTab);

        // 3.1 车牌碰撞：同一车牌关联多人（车辆登记 + 同车违章 + 机动车违章信息）
        plateCollisionTab = new PlateCollisionTab();
        subTabbedPane.addTab("车牌碰撞", plateCollisionTab);

        // 4. 现金柜员碰撞（目标人员取现存现的柜员号是否与其他主体共用）
        tellerCollisionTab = new TellerCollisionTab();
        subTabbedPane.addTab("柜员碰撞", tellerCollisionTab);

        // 5. 时间碰撞：企业主体可见；人员主体下不保留空态页
        timeCollisionPanel = new TimeCollisionPanel();
        subTabbedPane.addTab("时间碰撞", timeCollisionPanel);

        // 子页签切换时触发交集分析刷新
        subTabbedPane.addChangeListener(e -> {
            int idx = subTabbedPane.getSelectedIndex();
            if (idx >= 0 && subTabbedPane.getComponentAt(idx) == collisionAnalysisTab) {
                collisionAnalysisTab.revalidate();
                collisionAnalysisTab.repaint();
            }
        });

        // 默认人员主体：隐藏时间碰撞
        setSubjectType(false);

        add(subTabbedPane, BorderLayout.CENTER);
    }

    // ==================== 主体类型 ====================

    /**
     * 切换主体类型：企业主体显示「地址聚集」并把「时间碰撞」加入子页签；
     * 人员主体显示「地址碰撞」并移除「时间碰撞」，不保留空态页。
     */
    public void setSubjectType(boolean organization) {
        if (addressCollisionTab != null) {
            addressCollisionTab.setSubjectType(organization);
        }
        int addressIndex = indexOfComponent(addressCollisionTab);
        if (addressIndex >= 0) {
            subTabbedPane.setTitleAt(addressIndex, organization ? "地址聚集" : "地址碰撞");
        }
        int timeIndex = indexOfComponent(timeCollisionPanel);
        if (organization) {
            if (timeIndex < 0) {
                subTabbedPane.addTab("时间碰撞", timeCollisionPanel);
            }
        } else if (timeIndex >= 0) {
            subTabbedPane.remove(timeCollisionPanel);
        }
        subTabbedPane.revalidate();
        subTabbedPane.repaint();
    }

    /** 当前分析主体名称：地址碰撞、车牌碰撞按该主体过滤 */
    public void setSubjectName(String subjectName) {
        if (addressCollisionTab != null) {
            addressCollisionTab.setSubjectName(subjectName);
        }
        if (plateCollisionTab != null) {
            plateCollisionTab.setSubjectName(subjectName);
        }
    }

    private int indexOfComponent(Component component) {
        if (component == null) return -1;
        for (int i = 0; i < subTabbedPane.getTabCount(); i++) {
            if (subTabbedPane.getComponentAt(i) == component) return i;
        }
        return -1;
    }

    // ==================== 公共更新方法 ====================

    public void setCounterpartyRelations(Map<String, List<CounterpartyRelation>> relations) {
        this.allCounterpartyRelations = relations;
    }

    public void setAllPersonsMap(Map<String, PersonInfo> personsMap) {
        this.allPersonsMap = personsMap;
    }

    public void setAllPersonsByIdCard(Map<String, PersonInfo> personsByIdCard) {
        this.allPersonsByIdCard = personsByIdCard;
    }

    public void updatePersonList(List<String> names) {
        // 人物列表已移至主UI左侧，此方法保留但无操作
    }

    public void updatePersonListFull(List<com.bankflow.model.PersonInfo> persons) {
        // 人物列表已移至主UI左侧，此方法保留但无操作
    }

    /**
     * 显示指定人员的关联人列表（由主UI左侧点击触发）
     */
    public void showPersonCounterparties(String personName) {
        this.currentPersonName = personName;
        showCounterparties(personName);
        if (rightCardLayout != null && rightContentPanel != null) {
            rightCardLayout.show(rightContentPanel, "TABLE");
        }
    }

    /** 设置查看汇总流水回调（由 VisualizationPanel 绑定） */
    public void setSummaryFlowCallback(Runnable callback) {
        this.summaryFlowCallback = callback;
    }

    /** 获取当前查看详情的关联人姓名 */
    public String getCurrentCounterpartyName() {
        return currentCounterpartyName;
    }

    /** 获取当前主体人员姓名 */
    public String getCurrentPersonName() {
        return currentPersonName;
    }



    public void clearAll() {
        if (currentDetailDialog != null) { currentDetailDialog.dispose(); currentDetailDialog = null; }
        counterpartyTableModel.setRowCount(0);
        currentPersonName = null;
        if (addressCollisionTab != null) addressCollisionTab.clearAll();
        if (plateCollisionTab != null) plateCollisionTab.clearAll();
        if (tellerCollisionTab != null) tellerCollisionTab.clear();
        if (timeCollisionPanel != null) timeCollisionPanel.clearAll();
    }

    // ==================== 地址碰撞 / 地址聚集 ====================

    /** 地址数据只推给本页签的地址子页签（人员/企业共用同一实例） */
    public void setAddressCollisionData(List<AddressAnalyzer.AddressCollisionResult> collisions,
                                         List<PropertyRecord> properties,
                                         List<AddressAnalyzer.AddressEntry> addresses) {
        if (addressCollisionTab != null) {
            addressCollisionTab.setAddressCollisionData(collisions, properties, addresses);
        }
    }

    /** 地址碰撞明细双击 → 跳转对应分析主体 */
    public void setAddressNavigateCallback(java.util.function.Consumer<String> callback) {
        if (addressCollisionTab != null) addressCollisionTab.setNavigateCallback(callback);
    }

    // ==================== 车牌碰撞 ====================

    /** 车牌碰撞数据只推给本页签的车牌子页签 */
    public void setPlateCollisionData(List<PlateCollisionAnalyzer.PlateCollisionResult> collisions,
                                      List<PlateCollisionAnalyzer.PlateEntry> entries) {
        if (plateCollisionTab != null) {
            plateCollisionTab.setPlateCollisionData(collisions, entries);
        }
    }

    /** 车牌碰撞明细双击 → 跳转对应分析主体 */
    public void setPlateNavigateCallback(java.util.function.Consumer<String> callback) {
        if (plateCollisionTab != null) plateCollisionTab.setNavigateCallback(callback);
    }

    // ==================== 时间碰撞（企业主体） ====================

    public void setTimeSubject(String subjectName) {
        if (timeCollisionPanel != null) timeCollisionPanel.setSubject(subjectName);
    }

    public void setTimeRegistration(com.bankflow.model.CompanyRegistration registration) {
        if (timeCollisionPanel != null) timeCollisionPanel.setRegistration(registration);
    }

    public void setTimeTransactions(List<TransactionRecord> transactions) {
        if (timeCollisionPanel != null) timeCollisionPanel.setTransactions(transactions);
    }

    public void setTimeAffiliations(java.util.List<com.bankflow.model.CompanyAffiliation> list) {
        if (timeCollisionPanel != null) timeCollisionPanel.setAffiliations(list);
    }

    public void setTimePersonCandidates(java.util.List<String> names) {
        if (timeCollisionPanel != null) timeCollisionPanel.setPersonCandidates(names);
    }

    /** 资金爆发期（50 万口径）跨页签共享给时间碰撞 */
    public void setSharedBursts(java.util.List<com.bankflow.model.BurstPeriod> bursts) {
        if (timeCollisionPanel != null) timeCollisionPanel.setSharedBursts(bursts);
    }

    // ==================== 人物列表面板 ====================

    private JPanel createPersonListPanel() {
        JPanel panel = createPagePanel(new BorderLayout(0, UIConstants.SPACING_XS));

        // 关联人列表（占满整个区域，人物列表已移至主UI左侧）
        // 说明与筛选框直接落在灰色页面上，不套白色容器（对齐收支缺口页签样式）
        counterpartyTitleLabel = new JLabel("请在主界面左侧选择分析主体");
        counterpartyTitleLabel.setFont(UIConstants.CAPTION_FONT);
        counterpartyTitleLabel.setForeground(UIConstants.TEXT_SECONDARY);

        // 搜索框
        counterpartySearchField = new JTextField(15);
        counterpartySearchField.setFont(SMALL_FONT);
        counterpartySearchField.setToolTipText("输入关键词搜索关联人（支持模糊匹配）");
        counterpartySearchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            private void doFilter() { applyCounterpartySearch(); }
            @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { doFilter(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { doFilter(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { doFilter(); }
        });

        JPanel titleBar = new JPanel(new BorderLayout(UIConstants.SPACING_SM, 0));
        titleBar.setOpaque(false);
        JPanel headerLeft = new JPanel(new BorderLayout(UIConstants.SPACING_MD, 0));
        headerLeft.setOpaque(false);
        headerLeft.add(counterpartyTitleLabel, BorderLayout.WEST);
        JLabel interactHint = new JLabel("单击姓名看详情 · 双击定位流水");
        interactHint.setFont(UIConstants.CAPTION_FONT);
        interactHint.setForeground(UIConstants.TEXT_PLACEHOLDER);
        headerLeft.add(interactHint, BorderLayout.CENTER);
        titleBar.add(headerLeft, BorderLayout.WEST);
        titleBar.add(counterpartySearchField, BorderLayout.EAST);
        panel.add(titleBar, BorderLayout.NORTH);

        rightCardLayout = new java.awt.CardLayout();
        rightContentPanel = new JPanel(rightCardLayout);
        rightContentPanel.setOpaque(false);

        // 关联人表格：白色表格体直接铺在灰色页面上，只留一道细线边框（同收支缺口台账）
        JPanel tableCard = new JPanel(new BorderLayout());
        tableCard.setOpaque(false);

        String[] cpColumns = CP_COLUMNS;
        counterpartyTableModel = new DefaultTableModel(cpColumns, 0) { @Override public boolean isCellEditable(int r, int c) { return false; } };
        counterpartyTable = new JTable(counterpartyTableModel);
        styleDataTable(counterpartyTable);
        counterpartyTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION); counterpartyTable.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        counterpartyTable.getColumnModel().getColumn(0).setPreferredWidth(60);
        counterpartyTable.getColumnModel().getColumn(1).setPreferredWidth(40);
        counterpartyTable.getColumnModel().getColumn(2).setPreferredWidth(70);
        counterpartyTable.getColumnModel().getColumn(3).setPreferredWidth(70);
        counterpartyTable.getColumnModel().getColumn(4).setPreferredWidth(80);
        counterpartyTable.getColumnModel().getColumn(5).setPreferredWidth(160);
        counterpartyTable.getColumnModel().getColumn(6).setPreferredWidth(200);

        // 表头点击排序：笔数按整数，转入/转出/净流入按金额数值
        // 覆盖 toggleSortOrder 实现三态循环（升序→降序→取消），
        // 不能额外添加表头 MouseListener，否则会与 JTable 默认排序机制叠加冲突
        cpSorter = createCounterpartySorter();
        counterpartyTable.setRowSorter(cpSorter);

        Color multiSourceBg = UIConstants.RISK_MID_BG;
        Color singleTransferBg = UIConstants.DANGER_BG; // #FFEBEE 浅红色，标记单项转账
        counterpartyTable.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                setBorder(new javax.swing.border.EmptyBorder(0, 12, 0, 12));
                int modelRow = table.convertRowIndexToModel(row);
                if (!isSelected) {
                    // 判断是否为单项转账（转入=0 或 转出=0）
                    String inStr = String.valueOf(table.getModel().getValueAt(modelRow, 2));
                    String outStr = String.valueOf(table.getModel().getValueAt(modelRow, 3));
                    boolean isInZero = "0.00".equals(inStr) || "0".equals(inStr);
                    boolean isOutZero = "0.00".equals(outStr) || "0".equals(outStr);
                    boolean isSingleTransfer = isInZero || isOutZero;
                    if (isSingleTransfer) {
                        c.setBackground(singleTransferBg);
                    } else {
                        String source = String.valueOf(table.getModel().getValueAt(modelRow, 6));
                        c.setBackground(!source.equals("银行流水") ? multiSourceBg : Color.WHITE);
                    }
                }
                // 净流入列：正数绿色（净收）、负数红色（净付）
                if (column == 4) {
                    String v = String.valueOf(value);
                    if (v.startsWith("-")) c.setForeground(DANGER_COLOR);
                    else if (!"0.00".equals(v)) c.setForeground(SUCCESS_COLOR);
                    else c.setForeground(TEXT_PRIMARY);
                } else if (column == 0) {
                    // 关联人姓名：链接蓝（可单击查看详情）
                    if (!isSelected) c.setForeground(UIConstants.PRIMARY_COLOR);
                } else {
                    c.setForeground(TEXT_PRIMARY);
                }
                if (column == 0 && c instanceof JComponent) ((JComponent) c).setToolTipText("点击查看 " + String.valueOf(value) + " 的详情");
                if (column == 6 && c instanceof JComponent) ((JComponent) c).setToolTipText(String.valueOf(value));
                if (column == 5 && c instanceof JComponent) ((JComponent) c).setToolTipText(String.valueOf(value));
                return c;
            }
        });

        counterpartyTable.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                int viewRow = counterpartyTable.rowAtPoint(e.getPoint());
                if (viewRow < 0) return;
                int viewCol = counterpartyTable.columnAtPoint(e.getPoint());
                int modelRow = counterpartyTable.convertRowIndexToModel(viewRow);
                String cpName = String.valueOf(counterpartyTableModel.getValueAt(modelRow, 0));
                if (viewCol == 0) {
                    // 单击"关联人"姓名列 → 弹窗查看详情（双击姓名列时第二次点击不重复弹窗）
                    if (e.getClickCount() == 1) {
                        counterpartyTable.setRowSelectionInterval(viewRow, viewRow);
                        showCounterpartyDetailDialog(cpName);
                    }
                } else if (e.getClickCount() == 2) {
                    // 双击其它列 → 直接定位流水（原二层的"定位流水"能力上移到列表）
                    currentCounterpartyName = cpName;
                    if (summaryFlowCallback != null) summaryFlowCallback.run();
                }
            }
            @Override public void mousePressed(java.awt.event.MouseEvent e) { handleTablePopup(e); }
            @Override public void mouseReleased(java.awt.event.MouseEvent e) { handleTablePopup(e); }
        });
        // 姓名列悬停手型光标，提示可点击
        counterpartyTable.addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
            @Override public void mouseMoved(java.awt.event.MouseEvent e) {
                int row = counterpartyTable.rowAtPoint(e.getPoint());
                int col = counterpartyTable.columnAtPoint(e.getPoint());
                counterpartyTable.setCursor((col == 0 && row >= 0)
                        ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                        : Cursor.getDefaultCursor());
            }
        });

        JScrollPane rightScroll = new JScrollPane(counterpartyTable);
        rightScroll.setBorder(BorderFactory.createLineBorder(BORDER_LIGHT));
        rightScroll.getViewport().setBackground(CARD_BG);
        tableCard.add(rightScroll, BorderLayout.CENTER);

        rightContentPanel.add(tableCard, "TABLE");
        panel.add(rightContentPanel, BorderLayout.CENTER);

        return panel;
    }

    private void handleTablePopup(java.awt.event.MouseEvent e) {
        if (!e.isPopupTrigger()) return;
        int viewRow = counterpartyTable.rowAtPoint(e.getPoint());
        if (viewRow < 0) return;
        counterpartyTable.setRowSelectionInterval(viewRow, viewRow);
        int modelRow = counterpartyTable.convertRowIndexToModel(viewRow);
        String cpName = String.valueOf(counterpartyTableModel.getValueAt(modelRow, 0));
        JPopupMenu popup = new JPopupMenu();
        JMenuItem copyItem = new JMenuItem("复制名称");
        copyItem.setFont(LABEL_FONT);
        copyItem.addActionListener(ev -> copyNameToClipboard(cpName));
        popup.add(copyItem);

        // 与目标人员交叉对照（A=当前目标人员，B=右键的关联人）
        if (currentPersonName != null && !currentPersonName.equals(cpName)
                && crossTransactions != null && !crossTransactions.isEmpty()) {
            JMenuItem crossItem = new JMenuItem("与分析主体交叉对照");
            crossItem.setFont(LABEL_FONT);
            crossItem.addActionListener(ev -> {
                Window owner = SwingUtilities.getWindowAncestor(this);
                new PersonCrossDialog(owner, currentPersonName, cpName, crossTransactions).setVisible(true);
            });
            popup.add(crossItem);
        }

        popup.show(counterpartyTable, e.getX(), e.getY());
    }

    /** 注入交叉对照数据源（全量流水双腿，由 VisualizationPanel 更新数据时同步） */
    public void setCrossAnalysisData(List<com.bankflow.model.TransactionRecord> allTransactions) {
        this.crossTransactions = allTransactions;
    }

    /** 复制名称到系统剪贴板（供汇总流水按列筛选粘贴使用） */
    private void copyNameToClipboard(String name) {
        if (name == null || name.isEmpty()) return;
        java.awt.datatransfer.StringSelection selection = new java.awt.datatransfer.StringSelection(name);
        java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().setContents(selection, null);
    }

    /** 关联人列表搜索过滤（模糊匹配关联人名称） */
    private void applyCounterpartySearch() {
        if (cpSorter == null) return;
        String keyword = counterpartySearchField.getText();
        if (keyword == null || keyword.trim().isEmpty()) {
            cpSorter.setRowFilter(null);
        } else {
            final String kw = keyword.trim().toLowerCase();
            cpSorter.setRowFilter(new RowFilter<DefaultTableModel, Integer>() {
                @Override
                public boolean include(Entry<? extends DefaultTableModel, ? extends Integer> entry) {
                    // 搜索关联人名称（列0）和来源（列6）
                    String name = String.valueOf(entry.getValue(0)).toLowerCase();
                    String source = String.valueOf(entry.getValue(6)).toLowerCase();
                    return name.contains(kw) || source.contains(kw);
                }
            });
        }
    }

    /** 关联人表格排序器：金额/笔数按数值排，表头三态循环（升序→降序→取消） */
    private TableRowSorter<DefaultTableModel> createCounterpartySorter() {
        TableRowSorter<DefaultTableModel> sorter = new TableRowSorter<DefaultTableModel>(counterpartyTableModel) {
            @Override
            public void toggleSortOrder(int column) {
                java.util.List<SortKey> keys = new java.util.ArrayList<>(getSortKeys());
                int index = -1;
                for (int i = 0; i < keys.size(); i++) {
                    if (keys.get(i).getColumn() == column) { index = i; break; }
                }
                if (index == -1) {
                    keys.add(0, new SortKey(column, SortOrder.ASCENDING));
                } else if (keys.get(index).getSortOrder() == SortOrder.ASCENDING) {
                    keys.set(index, new SortKey(column, SortOrder.DESCENDING));
                } else {
                    keys.remove(index); // 降序状态下再次点击 → 取消排序，恢复原始顺序
                }
                setSortKeys(keys);
            }
        };
        java.util.Comparator<Object> amountComparator = (a, b) -> Double.compare(parseMoney(String.valueOf(a)), parseMoney(String.valueOf(b)));
        sorter.setComparator(2, amountComparator);
        sorter.setComparator(3, amountComparator);
        sorter.setComparator(4, amountComparator);
        // 笔数列（列1）按整数数值排序，避免字符串排序导致"10"排在"2"前面
        sorter.setComparator(1, (a, b) -> Integer.compare(parseIntSafe(String.valueOf(a)), parseIntSafe(String.valueOf(b))));
        return sorter;
    }

    private void showCounterparties(String personName) {
        final long cpT0 = System.nanoTime();
        if (currentDetailDialog != null) { currentDetailDialog.dispose(); currentDetailDialog = null; }
        counterpartyTableModel.setRowCount(0);
        if (counterpartySearchField != null) counterpartySearchField.setText("");
        if (allCounterpartyRelations == null || !allCounterpartyRelations.containsKey(personName)) {
            counterpartyTitleLabel.setText(personName + " — 无关联人数据");
            com.bankflow.util.TimingLogger.record("click.related",
                    (System.nanoTime() - cpT0) / 1_000_000,
                    "rows=0 outcome=noData person=" + personName);
            return;
        }
        List<CounterpartyRelation> relations = allCounterpartyRelations.get(personName);
        counterpartyTitleLabel.setText(personName + " — 关联人: " + relations.size() + " 人");
        // 默认按往来总金额降序展示（总金额列已隐藏，转入+转出可在表头点击排序）
        // 先拷贝再排序，避免原地修改调用方共享的关联人列表
        relations = new ArrayList<>(relations);
        relations.sort((r1, r2) -> Double.compare(r2.getTotalAmount(), r1.getTotalAmount()));
        DecimalFormat df = new DecimalFormat("#,##0.00");
        // 逐行 addRow 会为每一行触发一次表模型事件 + JTable 重排/重绘，关联人上千时单次要好几秒。
        // 先在未挂到表格上的新模型里灌完，最后一次性 setModel 提交（列宽由 ColumnModel 保留，不受影响）。
        DefaultTableModel fresh = new DefaultTableModel(CP_COLUMNS, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        for (CounterpartyRelation rel : relations) {
            String sourceDisplay = rel.getDataSource();
            String relType = rel.getRelationshipType();
            if (relType != null && !relType.isEmpty() && !"资金往来".equals(relType)) sourceDisplay += "(" + relType + ")";
            String firstTime = rel.getFirstTime();
            String lastTime = rel.getLastTime();
            String timeRange = buildTimeRange(firstTime, lastTime);
            double netIn = rel.getInAmount() - rel.getOutAmount();
            fresh.addRow(new Object[]{rel.getToPerson(), rel.getTxCount(), df.format(rel.getInAmount()), df.format(rel.getOutAmount()), df.format(netIn), timeRange, sourceDisplay});
        }
        counterpartyTable.setRowSorter(null);
        counterpartyTable.setModel(fresh);
        counterpartyTableModel = fresh;
        cpSorter = createCounterpartySorter();
        counterpartyTable.setRowSorter(cpSorter);
        // setModel 会重建列模型，初始列宽随之丢失，需按内容重新适配
        fitCounterpartyColumnWidths();
        com.bankflow.util.TimingLogger.record("click.related",
                (System.nanoTime() - cpT0) / 1_000_000,
                "rows=" + fresh.getRowCount() + " outcome=ok person=" + personName);
    }

    /**
     * 按内容自适应列宽：以表头 + 前若干行实际渲染宽度为准，夹在每列的 min/max 之间。
     * 数值列（笔数/转入/转出/净流入）收紧到刚好放下，富余空间留给名称/时间范围/来源。
     */
    private void fitCounterpartyColumnWidths() {
        JTable t = counterpartyTable;
        if (t == null || t.getColumnModel().getColumnCount() != CP_COLUMNS.length) return;
        int[] minW = {90, 44, 76, 76, 84, 176, 100};
        int[] maxW = {200, 72, 140, 140, 150, 214, 420};
        int rows = Math.min(t.getRowCount(), 200); // 采样 200 行足够覆盖常见数值长度
        for (int col = 0; col < CP_COLUMNS.length; col++) {
            Component hc = t.getTableHeader().getDefaultRenderer()
                    .getTableCellRendererComponent(t, t.getColumnName(col), false, false, -1, col);
            int w = hc.getPreferredSize().width + 26; // 含排序箭头余量
            for (int r = 0; r < rows; r++) {
                Component c = t.getCellRenderer(r, col)
                        .getTableCellRendererComponent(t, t.getValueAt(r, col), false, false, r, col);
                w = Math.max(w, c.getPreferredSize().width + 14);
            }
            w = Math.max(minW[col], Math.min(maxW[col], w));
            javax.swing.table.TableColumn tc = t.getColumnModel().getColumn(col);
            tc.setMinWidth(minW[col]);
            tc.setPreferredWidth(w);
        }
    }

    /**
     * 解析金额单元格字符串为double（支持含逗号、负号格式）
     */
    private static double parseMoney(String s) {
        try { return Double.parseDouble(s.replace(",", "").replace("，", "").replace("¥", "").trim()); }
        catch (NumberFormatException e) { return 0; }
    }

    /** 解析整数（兼容 null/空串/异常，返回0） */
    private static int parseIntSafe(String s) {
        if (s == null) return 0;
        try { return Integer.parseInt(s.trim()); }
        catch (NumberFormatException e) { return 0; }
    }

    /**
     * 构建时间范围展示文本：起始时间 ~ 结束时间
     */
    private String buildTimeRange(String firstTime, String lastTime) {
        boolean hasFirst = firstTime != null && !firstTime.isEmpty();
        boolean hasLast = lastTime != null && !lastTime.isEmpty();
        if (hasFirst && hasLast) {
            if (firstTime.equals(lastTime)) return firstTime;
            return firstTime + " ~ " + lastTime;
        } else if (hasFirst) {
            return firstTime;
        } else if (hasLast) {
            return lastTime;
        }
        return "—";
    }

    private void showCounterpartyDetailDialog(String counterpartyName) {
        if (currentPersonName == null) return;
        CounterpartyRelation relation = null;
        if (allCounterpartyRelations != null) {
            List<CounterpartyRelation> rels = allCounterpartyRelations.get(currentPersonName);
            if (rels != null) for (CounterpartyRelation r : rels) if (r.getToPerson().equals(counterpartyName)) { relation = r; break; }
        }
        PersonInfo personInfo = null;
        if (allPersonsMap != null) {
            // 优先按身份证号精确匹配（解决同名不同人问题）
            String relIdCard = relation != null ? relation.getIdCard() : null;
            if (relIdCard != null && !relIdCard.isEmpty() && allPersonsByIdCard != null) {
                personInfo = allPersonsByIdCard.get(relIdCard);
            }
            // 无身份证号或未按idCard匹配到，回退到姓名查找
            if (personInfo == null) {
                personInfo = allPersonsMap.get(counterpartyName);
            }
        }

        currentCounterpartyName = counterpartyName; // 记录当前查看的关联人

        // 详情根面板：灰底 + 白色圆角卡片（对齐"编辑档案"弹窗风格）
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(UIConstants.PAGE_BG);
        root.setBorder(new EmptyBorder(12, 14, 12, 14));

        // 中部：可滚动内容（宽度跟踪视口）
        VerticalScrollPanel content = new VerticalScrollPanel();
        content.setBackground(UIConstants.PAGE_BG);
        content.add(buildProfileCard(counterpartyName, relation, personInfo));
        content.add(Box.createVerticalStrut(12));
        content.add(buildIdentityCard(personInfo));
        content.add(Box.createVerticalStrut(12));
        JPanel creditCard = buildCreditCard(personInfo);
        if (creditCard != null) { content.add(creditCard); content.add(Box.createVerticalStrut(12)); }
        JPanel evidenceCard = buildEvidenceCard(relation);
        if (evidenceCard != null) { content.add(evidenceCard); content.add(Box.createVerticalStrut(12)); }

        JScrollPane contentScroll = new JScrollPane(content);
        contentScroll.setBorder(null);
        contentScroll.getViewport().setBackground(UIConstants.PAGE_BG);
        contentScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        contentScroll.getVerticalScrollBar().setUnitIncrement(16);
        root.add(contentScroll, BorderLayout.CENTER);

        // —— 卡片2：办案备注（区块标题 + 提示 + 可滚动编辑区，紧凑 2 行） ——
        final JTextArea notesArea = new JTextArea(2, 40);
        notesArea.setFont(UIConstants.SMALL_FONT);
        notesArea.setLineWrap(true);
        notesArea.setWrapStyleWord(true);
        notesArea.setBackground(Color.WHITE);
        notesArea.setBorder(new EmptyBorder(4, 8, 4, 8));
        JScrollPane notesScroll = new JScrollPane(notesArea);
        notesScroll.setBorder(new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_SM));
        notesScroll.setPreferredSize(new Dimension(0, 56));
        notesScroll.getViewport().setBackground(Color.WHITE);
        notesScroll.getVerticalScrollBar().setUnitIncrement(16);

        JPanel notesHead = new JPanel(new BorderLayout());
        notesHead.setOpaque(false);
        notesHead.add(com.bankflow.ui.theme.UIComponents.sectionHeader("办案备注"), BorderLayout.WEST);
        JLabel notesHint = new JLabel("失焦自动保存到案件缓存");
        notesHint.setFont(UIConstants.CAPTION_FONT);
        notesHint.setForeground(UIConstants.TEXT_PLACEHOLDER);
        notesHead.add(notesHint, BorderLayout.EAST);

        // 备注区用 DETAIL_FILL_BG 浅灰背景降权，与上方白卡形成层次区分
        JPanel notesCard = new JPanel(new BorderLayout(0, 8));
        notesCard.setBackground(UIConstants.DETAIL_FILL_BG);
        notesCard.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.DETAIL_BORDER, UIConstants.RADIUS_MD),
                new EmptyBorder(UIConstants.SPACING_MD, UIConstants.SPACING_LG,
                        UIConstants.SPACING_MD, UIConstants.SPACING_LG)));
        notesCard.add(notesHead, BorderLayout.NORTH);
        notesCard.add(notesScroll, BorderLayout.CENTER);
        // 与上方卡片保持同一套 BoxLayout 约束：左对齐 + 宽度铺满；高度不锁定（理由见上方卡片注释）
        notesCard.setAlignmentX(Component.LEFT_ALIGNMENT);
        notesCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        // 备注紧跟在内容流末尾（上方卡片后已留 12px 间距），不再钉在弹窗底部：
        // 避免内容少时中间大段灰空、内容多时与备注隔得远
        content.add(notesCard);

        // 加载已有备注（优先从持久化存储读取，跨会话保留）
        String savedNote = CounterpartyNotesStore.get(currentPersonName, counterpartyName);
        if (savedNote != null && !savedNote.isEmpty()) {
            notesArea.setText(savedNote);
            if (relation != null) relation.setNotes(savedNote);
        } else if (relation != null && relation.getNotes() != null) {
            notesArea.setText(relation.getNotes());
        }
        // 失焦自动保存（内存 + 持久化文件）——用局部final捕获，避免多弹窗/切换时误存到其它关联人
        final CounterpartyRelation relForNote = relation;
        final String personForKey = currentPersonName;
        notesArea.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override public void focusLost(java.awt.event.FocusEvent e) {
                if (relForNote != null) {
                    String text = notesArea.getText().trim();
                    relForNote.setNotes(text.isEmpty() ? null : text);
                    CounterpartyNotesStore.put(personForKey, counterpartyName, text);
                }
            }
        });

        root.revalidate(); root.repaint();

        // 构建标题摘要：笔数 + 净流入（一眼识别弹窗内容）
        String titleSummary;
        if (relation != null && relation.getTxCount() > 0) {
            double netIn = relation.getInAmount() - relation.getOutAmount();
            String netStr = (netIn >= 0 ? "+" : "") + formatAmount(netIn);
            titleSummary = " | " + relation.getTxCount() + "笔 · 净流入 " + netStr;
        } else {
            titleSummary = "";
        }

        // 统一弹窗风格：MODELESS 详情 + 自定义尺寸桶（600~640 宽 / 480~760 高）
        if (currentDetailDialog != null) { currentDetailDialog.dispose(); }
        JDialog dialog = DialogStyle.detail(this, counterpartyName + " 详情" + titleSummary)
                .customSize(600, 640, 480, 760)
                .content(root)
                .open();
        currentDetailDialog = dialog;

        SwingUtilities.invokeLater(() -> contentScroll.getVerticalScrollBar().setValue(0));
    }

    // ==================== 碰撞分析代理方法 ====================

    public CollisionAnalysisTab getCollisionAnalysisTab() {
        return collisionAnalysisTab;
    }

    /** 刷新碰撞分析子页签（如果当前可见） */
    public void refreshCollisionIfVisible() {
        if (subTabbedPane.getSelectedComponent() == collisionAnalysisTab) {
            collisionAnalysisTab.revalidate();
            collisionAnalysisTab.repaint();
        }
    }

    /** 刷新现金柜员碰撞：全量流水 + 当前分析主体 */
    public void updateTellerCollisionData(List<com.bankflow.model.TransactionRecord> globalRecords, String targetPerson) {
        if (tellerCollisionTab != null) {
            tellerCollisionTab.setData(globalRecords, targetPerson);
        }
    }

    /** 柜员碰撞明细双击穿透到汇总流水 */
    public void setTellerPenetrateCallback(java.util.function.Consumer<List<String>> callback) {
        if (tellerCollisionTab != null) tellerCollisionTab.setPenetrateCallback(callback);
    }

    // ==================== 关联人详情弹窗：Swing 原生卡片构建 ====================

    // 设计令牌（克制配色，对齐"编辑档案"弹窗风格）
    // 关联人详情弹窗设计令牌已收敛到 UIConstants.DETAIL_*

    /**
     * 详情弹窗 KV 值列的保守折行宽度。
     * 弹窗最小 600 宽，扣除根边距、滚动条、卡片与卡片内边距、标签列后，值列实际可用约 430px。
     * 构建期父容器尚未分配宽度，JTextArea 会按长文本单行返回首选高度，需先按该宽度量出折行高度。
     */
    private static final int DETAIL_KV_VALUE_WRAP_WIDTH = 400;

    private static boolean notEmpty(String s) { return s != null && !s.isEmpty(); }

    /** 只读但可鼠标选择复制的多行文本（透明背景、自动换行），替代不可选中的 JLabel */
    private static JTextArea selectableText(String text, Font font, Color fg) {
        JTextArea ta = new JTextArea(text);
        ta.setFont(font);
        ta.setForeground(fg);
        ta.setEditable(false);
        ta.setOpaque(false);
        ta.setLineWrap(true);
        ta.setWrapStyleWord(true);
        ta.setBorder(null);
        ta.setHighlighter(null);
        ta.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override public void focusGained(java.awt.event.FocusEvent e) { ta.setCaretPosition(0); }
        });
        return ta;
    }

    private static String formatAmount(double v) {
        if (v >= 1e8) return String.format("%.2f亿", v / 1e8);
        if (v >= 1e4) return String.format("%.1f万", v / 1e4);
        return String.format("%,.0f", v);
    }

    /** 名片头卡片：头像 + 姓名 + 关系/可疑徽章 + 来源副标题 + 右侧核心指标 */
    private JPanel buildProfileCard(String name, CounterpartyRelation relation, PersonInfo personInfo) {
        JPanel card = com.bankflow.ui.theme.UIComponents.card();
        card.setLayout(new BorderLayout(12, 0));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        Avatar avatar = new Avatar(notEmpty(name) ? name.substring(0, 1) : "?");

        JPanel mid = new JPanel();
        mid.setOpaque(false);
        mid.setLayout(new BoxLayout(mid, BoxLayout.Y_AXIS));

        JPanel nameRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        nameRow.setOpaque(false);
        nameRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel nameLbl = new JLabel(name != null ? name : "");
        nameLbl.setFont(PAGE_TITLE_FONT);
        nameLbl.setForeground(UIConstants.DETAIL_TEXT_FG);
        nameRow.add(nameLbl);
        if (relation != null) {
            if (notEmpty(relation.getRelationshipType()))
                nameRow.add(new Chip(relation.getRelationshipType(), UIConstants.DETAIL_INFO_BG, UIConstants.PRIMARY_COLOR));
            if (notEmpty(relation.getSuspicionLevel()))
                nameRow.add(new Chip(relation.getSuspicionLevel(), UIConstants.DETAIL_DANGER_BG, UIConstants.DETAIL_DANGER_FG));
        }
        mid.add(nameRow);

        StringBuilder sub = new StringBuilder();
        Set<String> srcs = (personInfo != null) ? personInfo.getDataSources() : null;
        if (srcs != null && !srcs.isEmpty()) sub.append("来源：").append(String.join("、", srcs));
        else if (relation != null && notEmpty(relation.getDataSource())) sub.append("来源：").append(relation.getDataSource());
        if (relation != null) {
            String tr = buildTimeRange(relation.getFirstTime(), relation.getLastTime());
            if (notEmpty(tr) && !"—".equals(tr)) { if (sub.length() > 0) sub.append("　｜　"); sub.append("往来：").append(tr); }
        }
        if (sub.length() > 0) {
            // 来源/往来行：只读 JTextArea，长文本自动换行且可鼠标选择复制
            JTextArea subLbl = selectableText(sub.toString(), UIConstants.SMALL_FONT, UIConstants.DETAIL_WEAK_FG);
            subLbl.setBorder(new EmptyBorder(4, 2, 0, 0));
            subLbl.setAlignmentX(Component.LEFT_ALIGNMENT);
            mid.add(subLbl);
        }

        JPanel left = new JPanel(new BorderLayout(12, 0));
        left.setOpaque(false);
        left.add(avatar, BorderLayout.WEST);
        left.add(mid, BorderLayout.CENTER);

        // metrics 等宽对齐：动态收集后设 GridLayout 列数，避免 FlowLayout 缩窄时挤压错位
        List<JPanel> metricList = new ArrayList<>();
        if (relation != null && relation.getTxCount() > 0) {
            metricList.add(metric(String.valueOf(relation.getTxCount()), "交易笔数"));
            metricList.add(metric(formatAmount(relation.getTotalAmount()), "交易总额"));
            if (notEmpty(relation.getDirection())) metricList.add(metric(relation.getDirection(), "资金方向"));
        }
        JPanel metrics = new JPanel(new GridLayout(1, metricList.size(), 18, 0));
        metrics.setOpaque(false);
        for (JPanel m : metricList) metrics.add(m);

        card.add(left, BorderLayout.CENTER);
        card.add(metrics, BorderLayout.EAST);
        // 高度不在构建时锁死：构建时首选高度按无限宽度计算（长文本不换行），
        // 实际弹窗更窄、文本换行后需要更高，锁定会被 GridBagLayout 上下居中裁掉；
        // 外层 VerticalScrollPanel 不按视口高度拉伸，解锁高度也不会撑高卡片
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        return card;
    }

    private static JPanel metric(String value, String label) {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        JLabel v = new JLabel(value);
        v.setFont(TITLE_FONT);
        v.setForeground(UIConstants.DETAIL_TEXT_FG);
        v.setAlignmentX(Component.CENTER_ALIGNMENT);
        JLabel l = new JLabel(label);
        l.setFont(UIConstants.CAPTION_FONT);
        l.setForeground(UIConstants.DETAIL_WEAK_FG);
        l.setAlignmentX(Component.CENTER_ALIGNMENT);
        p.add(v); p.add(Box.createVerticalStrut(2)); p.add(l);
        return p;
    }

    /** 身份信息卡片：两列 KV */
    private JPanel buildIdentityCard(PersonInfo personInfo) {
        JPanel card = com.bankflow.ui.theme.UIComponents.card();
        card.setLayout(new BorderLayout(0, 6));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(com.bankflow.ui.theme.UIComponents.sectionHeader("身份信息"), BorderLayout.NORTH);

        List<String[]> kvs = new ArrayList<>();
        if (personInfo != null) {
            if (notEmpty(personInfo.getIdCard())) kvs.add(new String[]{"身份证号", personInfo.getIdCard()});
            if (notEmpty(personInfo.getPhone())) kvs.add(new String[]{"手机号", personInfo.getPhone()});
            Map<String, Object> attrs = personInfo.getAttributes();
            if (attrs != null) for (Map.Entry<String, Object> e : attrs.entrySet()) {
                String k = e.getKey();
                if ("关系".equals(k) || "与主体关系".equals(k)) continue;
                if (k != null && k.startsWith("征信_")) continue;
                String v = e.getValue() != null ? String.valueOf(e.getValue()) : "";
                if (!v.isEmpty()) kvs.add(new String[]{k, v});
            }
        }

        JPanel body = new JPanel(new GridBagLayout());
        body.setOpaque(false);
        if (kvs.isEmpty()) {
            JLabel empty = new JLabel(personInfo == null ? "无多源身份信息（仅银行流水交易对方）" : "无多源身份信息");
            empty.setFont(UIConstants.SMALL_FONT);
            empty.setForeground(UIConstants.DETAIL_FAINT_FG);
            GridBagConstraints g0 = new GridBagConstraints();
            g0.anchor = GridBagConstraints.WEST; g0.gridx = 0; g0.gridy = 0;
            body.add(empty, g0);
        } else {
            GridBagConstraints gc = new GridBagConstraints();
            gc.anchor = GridBagConstraints.NORTHWEST;
            int row = 0;
            for (String[] kv : kvs) row = addKvRow(body, gc, row, kv[0], kv[1]);
        }
        card.add(body, BorderLayout.CENTER);
        // 高度不在构建时锁死：构建时首选高度按无限宽度计算（长文本不换行），
        // 实际弹窗更窄、文本换行后需要更高，锁定会被 GridBagLayout 上下居中裁掉；
        // 外层 VerticalScrollPanel 不按视口高度拉伸，解锁高度也不会撑高卡片
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        return card;
    }

    private static int addKvRow(JPanel p, GridBagConstraints gc, int row, String label, String value) {
        gc.gridy = row; gc.gridx = 0; gc.weightx = 0; gc.fill = GridBagConstraints.NONE;
        gc.insets = new Insets(3, 0, 3, 10);
        JLabel l = new JLabel(label);
        l.setFont(UIConstants.SMALL_FONT);
        l.setForeground(UIConstants.DETAIL_WEAK_FG);
        l.setPreferredSize(new Dimension(76, 20));
        p.add(l, gc);

        gc.gridx = 1; gc.weightx = 1; gc.fill = GridBagConstraints.HORIZONTAL;
        gc.insets = new Insets(3, 0, 3, 0);
        // 值用只读 JTextArea：自动换行 + 可鼠标选择复制（替代固定宽度的 HTML JLabel）
        JTextArea v = selectableText(value, UIConstants.LABEL_FONT, UIConstants.DETAIL_TEXT_FG);
        // 构建期父容器还没分配宽度，JTextArea 会按长文本单行返回首选高度；
        // 弹窗实际更窄、文本折行后需要更高，而卡片内框按构建期首选高度锁高，
        // 第二行就会被裁掉（航班同行人只看到去程、回程看不到）。
        // 这里先按值列可用宽度的保守值量一次折行后的高度并固定为首选高度，
        // 让父布局一开始就按多行高度分配空间，航班/铁路等多记录卡片表现一致。
        v.setSize(DETAIL_KV_VALUE_WRAP_WIDTH, Short.MAX_VALUE);
        Dimension wrapped = v.getPreferredSize();
        v.setPreferredSize(new Dimension(wrapped.width, wrapped.height));
        p.add(v, gc);
        return row + 1;
    }

    /** 征信信息卡片：概要徽章 + 大额贷款提示条 */
    private JPanel buildCreditCard(PersonInfo personInfo) {
        if (personInfo == null) return null;
        Map<String, Object> attrs = personInfo.getAttributes();
        if (attrs == null) return null;
        String loan = attrs.containsKey("征信_贷款") ? String.valueOf(attrs.get("征信_贷款")) : null;
        String credit = attrs.containsKey("征信_贷记卡") ? String.valueOf(attrs.get("征信_贷记卡")) : null;
        String guarantee = attrs.containsKey("征信_担保") ? String.valueOf(attrs.get("征信_担保")) : null;
        String overdue = attrs.containsKey("征信_逾期") ? String.valueOf(attrs.get("征信_逾期")) : null;
        String largeLoans = attrs.containsKey("征信_大额贷款") ? String.valueOf(attrs.get("征信_大额贷款")) : null;
        boolean has = loan != null || credit != null || guarantee != null || overdue != null || largeLoans != null;
        if (!has) return null;

        JPanel card = com.bankflow.ui.theme.UIComponents.card();
        card.setLayout(new BorderLayout(0, 8));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(com.bankflow.ui.theme.UIComponents.sectionHeader("征信信息"), BorderLayout.NORTH);

        JPanel body = new JPanel();
        body.setOpaque(false);
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));

        JPanel chips = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        chips.setOpaque(false);
        chips.setAlignmentX(Component.LEFT_ALIGNMENT);
        if (loan != null) chips.add(new Chip("贷款 " + loan, UIConstants.DETAIL_INFO_BG, UIConstants.PRIMARY_COLOR));
        if (credit != null) chips.add(new Chip("贷记卡 " + credit, UIConstants.DETAIL_INFO_BG, UIConstants.PRIMARY_COLOR));
        if (guarantee != null) chips.add(new Chip("担保 " + guarantee, UIConstants.DETAIL_INFO_BG, UIConstants.PRIMARY_COLOR));
        if (overdue != null) chips.add(new Chip("逾期 " + overdue, UIConstants.DETAIL_DANGER_BG, UIConstants.DETAIL_DANGER_FG));
        body.add(chips);

        if (notEmpty(largeLoans)) {
            List<String> active = new ArrayList<>(), settled = new ArrayList<>();
            for (String ll : largeLoans.split("；")) { if (ll.contains("[已结清]")) settled.add(ll.trim()); else active.add(ll.trim()); }
            if (!active.isEmpty()) { body.add(Box.createVerticalStrut(8)); body.add(alertBox("⚠ 大额贷款（未结清）", active, UIConstants.DETAIL_DANGER_FG, UIConstants.DETAIL_DANGER_BG)); }
            if (!settled.isEmpty()) { body.add(Box.createVerticalStrut(8)); body.add(alertBox("历史贷款（均已结清）", settled, UIConstants.DETAIL_WEAK_FG, UIConstants.DETAIL_FILL_BG)); }
        }
        card.add(body, BorderLayout.CENTER);
        // 高度不在构建时锁死：构建时首选高度按无限宽度计算（长文本不换行），
        // 实际弹窗更窄、文本换行后需要更高，锁定会被 GridBagLayout 上下居中裁掉；
        // 外层 VerticalScrollPanel 不按视口高度拉伸，解锁高度也不会撑高卡片
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        return card;
    }

    private static JPanel alertBox(String title, List<String> lines, Color accent, Color bg) {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(bg);
        p.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 3, 0, 0, accent),
                new EmptyBorder(8, 10, 8, 10)));
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel wrap = new JPanel();
        wrap.setOpaque(false);
        wrap.setLayout(new BoxLayout(wrap, BoxLayout.Y_AXIS));
        JLabel t = new JLabel(title);
        t.setFont(SMALL_BOLD_FONT);
        t.setForeground(accent);
        t.setAlignmentX(Component.LEFT_ALIGNMENT);
        wrap.add(t);
        for (String ln : lines) {
            JLabel l = new JLabel("<html><body style='width:360px; margin:0;'>" + escapeHtml(ln) + "</body></html>");
            l.setFont(UIConstants.SMALL_FONT);
            l.setForeground(UIConstants.DETAIL_TEXT_FG);
            l.setBorder(new EmptyBorder(2, 0, 0, 0));
            l.setAlignmentX(Component.LEFT_ALIGNMENT);
            wrap.add(l);
        }
        p.add(wrap, BorderLayout.CENTER);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, p.getPreferredSize().height));
        return p;
    }

    /** 关联详情卡片：多源证据小卡 */
    private JPanel buildEvidenceCard(CounterpartyRelation relation) {
        if (relation == null) return null;
        boolean hasViolation = relation.getViolationDetails() != null && !relation.getViolationDetails().isEmpty();
        boolean hasDetail = notEmpty(relation.getEvidenceDetail());
        if (!hasViolation && !hasDetail) return null;

        JPanel body = new JPanel();
        body.setOpaque(false);
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));

        if (hasViolation) {
            List<Map<String, Object>> details = relation.getViolationDetails();
            List<Map<String, Object>> traffic = new ArrayList<>(), others = new ArrayList<>();
            for (Map<String, Object> d : details) { if (d.containsKey("车号牌")) traffic.add(d); else others.add(d); }
            Set<String> identityFields = new HashSet<>(Arrays.asList("证件号", "性别", "年龄", "户籍地址", "民族", "文化程度", "出生日期", "关系"));
            boolean first = true;
            if (!traffic.isEmpty()) {
                List<String[]> kvs = new ArrayList<>();
                for (Map<String, Object> d : traffic) for (Map.Entry<String, Object> e : d.entrySet()) {
                    String v = e.getValue() != null ? String.valueOf(e.getValue()) : "";
                    if (v.isEmpty() || "null".equalsIgnoreCase(v)) continue;
                    kvs.add(new String[]{e.getKey(), v});
                }
                if (!kvs.isEmpty()) { body.add(evidenceItem("同车违章", kvs)); first = false; }
            }
            for (Map<String, Object> d : others) {
                Map<String, Object> filtered = new LinkedHashMap<>();
                for (Map.Entry<String, Object> e : d.entrySet()) if (!identityFields.contains(e.getKey())) filtered.put(e.getKey(), e.getValue());
                if (filtered.isEmpty()) continue;
                String title = d.containsKey("同行记录") ? "铁路同行人" : d.containsKey("航班记录") ? "航班同行人" : d.containsKey("同次数") ? "同出入境" : d.containsKey("任职期间") ? "任职受雇" : d.containsKey("企业名称") ? (d.containsKey("出资详情") ? "共同投资" : "企业任职") : null;
                if (title == null) continue;
                List<String[]> kvs = new ArrayList<>();
                for (Map.Entry<String, Object> e : filtered.entrySet()) {
                    String v = e.getValue() != null ? String.valueOf(e.getValue()) : "";
                    if (v.isEmpty() || "null".equalsIgnoreCase(v)) continue;
                    kvs.add(new String[]{e.getKey(), v});
                }
                if (kvs.isEmpty()) continue;
                if (!first) body.add(Box.createVerticalStrut(8));
                body.add(evidenceItem(title, kvs));
                first = false;
            }
        } else {
            boolean first = true;
            for (String d : relation.getEvidenceDetail().split("；")) {
                String t = d.trim(); if (t.isEmpty()) continue;
                if (!first) body.add(Box.createVerticalStrut(8));
                body.add(evidenceTextItem(t)); first = false;
            }
        }

        if (body.getComponentCount() == 0) return null;

        JPanel card = com.bankflow.ui.theme.UIComponents.card();
        card.setLayout(new BorderLayout(0, 8));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(com.bankflow.ui.theme.UIComponents.sectionHeader("关联详情"), BorderLayout.NORTH);
        card.add(body, BorderLayout.CENTER);
        // 高度不在构建时锁死：构建时首选高度按无限宽度计算（长文本不换行），
        // 实际弹窗更窄、文本换行后需要更高，锁定会被 GridBagLayout 上下居中裁掉；
        // 外层 VerticalScrollPanel 不按视口高度拉伸，解锁高度也不会撑高卡片
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        return card;
    }

    private static JPanel evidenceItem(String title, List<String[]> kvs) {
        JPanel box = new JPanel(new BorderLayout(0, 6));
        box.setBackground(UIConstants.DETAIL_FILL_BG);
        box.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.DETAIL_BORDER, 8),
                new EmptyBorder(10, 12, 10, 12)));
        box.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel head = new JPanel(new BorderLayout(7, 0));
        head.setOpaque(false);
        JLabel dot = new JLabel();
        dot.setOpaque(true);
        dot.setBackground(UIConstants.DETAIL_ACCENT_DOT);
        dot.setPreferredSize(new Dimension(3, 13));
        JLabel t = new JLabel(title);
        t.setFont(SMALL_BOLD_FONT);
        t.setForeground(UIConstants.DETAIL_TEXT_FG);
        head.add(dot, BorderLayout.WEST);
        head.add(t, BorderLayout.CENTER);
        box.add(head, BorderLayout.NORTH);

        JPanel kvp = new JPanel(new GridBagLayout());
        kvp.setOpaque(false);
        GridBagConstraints gc = new GridBagConstraints();
        gc.anchor = GridBagConstraints.NORTHWEST;
        int row = 0;
        for (String[] kv : kvs) row = addKvRow(kvp, gc, row, kv[0], kv[1]);
        box.add(kvp, BorderLayout.CENTER);
        box.setMaximumSize(new Dimension(Integer.MAX_VALUE, box.getPreferredSize().height));
        return box;
    }

    private static JPanel evidenceTextItem(String text) {
        JPanel box = new JPanel(new BorderLayout());
        box.setBackground(UIConstants.DETAIL_FILL_BG);
        box.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.DETAIL_BORDER, 8),
                new EmptyBorder(9, 12, 9, 12)));
        box.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel l = new JLabel("<html><body style='width:400px; margin:0;'>" + escapeHtml(text) + "</body></html>");
        l.setFont(UIConstants.SMALL_FONT);
        l.setForeground(UIConstants.DETAIL_TEXT_FG);
        box.add(l, BorderLayout.CENTER);
        box.setMaximumSize(new Dimension(Integer.MAX_VALUE, box.getPreferredSize().height));
        return box;
    }

    /** 圆角胶囊标签（紧凑版：圆角 8px、高度 18px） */
    private static class Chip extends JLabel {
        private final Color bg;
        Chip(String text, Color bg, Color fg) {
            super(text);
            this.bg = bg;
            setForeground(fg);
            setFont(CAPTION_FONT);
            setBorder(new EmptyBorder(0, 8, 0, 8));
            setOpaque(false);
            setHorizontalAlignment(SwingConstants.CENTER);
        }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(bg);
            g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 8, 8);
            g2.dispose();
            super.paintComponent(g);
        }
        @Override public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            return new Dimension(d.width, 18);
        }
    }

    /** 圆角头像（姓名首字） */
    private static class Avatar extends JPanel {
        private final String text;
        Avatar(String text) {
            this.text = text;
            setOpaque(false);
            setPreferredSize(new Dimension(46, 46));
        }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(UIConstants.PRIMARY_COLOR);
            g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 14, 14);
            g2.setColor(Color.WHITE);
            g2.setFont(VALUE_SM_FONT);
            FontMetrics fm = g2.getFontMetrics();
            int x = (getWidth() - fm.stringWidth(text)) / 2;
            int y = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
            g2.drawString(text, x, y);
            g2.dispose();
        }
    }

    /** 纵向滚动面板：宽度跟踪视口，避免 BoxLayout 横向溢出 */
    private static class VerticalScrollPanel extends JPanel implements Scrollable {
        VerticalScrollPanel() { setLayout(new BoxLayout(this, BoxLayout.Y_AXIS)); }
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle r, int o, int d) { return 16; }
        @Override public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return 60; }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

}
