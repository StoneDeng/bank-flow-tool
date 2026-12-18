package com.bankflow.ui.visualization;

import com.bankflow.analysis.HolidayCalendar;
import com.bankflow.analysis.RelationshipAnalyzer.Relationship;
import com.bankflow.analysis.TransactionCategoryAnalyzer;
import com.bankflow.io.CategoryOverrideStore;
import com.bankflow.model.TransactionRecord;
import com.bankflow.ui.UIConstants;
import com.bankflow.ui.theme.DialogStyle;
import com.bankflow.ui.theme.RoundedLineBorder;
import com.bankflow.ui.theme.UIComponents;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;

import static com.bankflow.ui.visualization.TabUIHelper.*;

/**
 * 关联账号分析面板
 * 职责：大类卡片 / 对手方概览 / 子类胶囊 / 关联人明细展示、筛选、详情弹窗。
 * <p>
 * 所有聚合数字（大类金额、占比、笔数、对手方个数、对手方性质、未计入项）
 * 均由分析层计算并写入 AnalysisResultStore，本面板只读展示，不重扫流水。
 */
public class RelationshipAnalysisPanel extends JPanel {

    /** 六个大类与对应卡片主题色（顺序即卡片展示顺序，映射关系由分析层给出） */
    private static final String[] MAJOR_TYPES = TransactionCategoryAnalyzer.MAJOR_ORDER;
    private static final Color[] MAJOR_COLORS = {
            SUCCESS_COLOR, INFO_COLOR, UIConstants.RELATION_ORANGE,
            UIConstants.RELATION_TEAL, TEXT_SECONDARY, WARNING_COLOR};

    /** 大类卡点击筛选：null = 全部 */
    private String majorFilter;
    /** 子类胶囊筛选：null = 当前大类下的全部子类 */
    private String subTypeFilter;
    /** 分析层算好的大类口径，界面只读 */
    private TransactionCategoryAnalyzer.Summary categorySummary;
    /** 时间性质筛选：null=全部；否则为 节假日 / 节前三天 / 节假日加前三天 */
    private String cashNatureFilter;
    private static final String NATURE_FILTER_ALL = "全部";
    private static final String NATURE_FILTER_HOLIDAY = HolidayCalendar.TimeNature.HOLIDAY.label();
    private static final String NATURE_FILTER_PRE = HolidayCalendar.TimeNature.PRE_HOLIDAY.label();
    private static final String NATURE_FILTER_BOTH = "节假日加前三天";
    /** 手工调整过的行在「交易类型」列前的可见标记 */
    private static final String MANUAL_MARK = "手工 · ";
    private JComboBox<String> timeNatureCombo;
    /** 时间性质筛选行容器：仅当子类筛选为「现金存取」时显示 */
    private JPanel timeNatureFilterPanel;
    /** 程序重置下拉框时抑制监听器，避免重复刷新 */
    private boolean syncingTimeNatureCombo;

    private final Map<String, JPanel> majorCardPanels = new LinkedHashMap<>();
    private final Map<String, Color> majorCardColors = new LinkedHashMap<>();

    private JPanel majorCardsPanel;
    private JLabel counterpartyMainLabel;
    private JLabel counterpartyWarnLabel;
    private JPanel subChipPanel;

    private JCheckBox[] suspicionLevelCheckBoxes;
    private JTable relationshipTable;
    private DefaultTableModel relationshipTableModel;
    private List<Relationship> currentRelationships;
    /** 与表格模型行一一对应的亲密标记，渲染器按模型行索引读取 */
    private final List<Boolean> rowIntimate = new ArrayList<>();
    /** 与表格模型行一一对应：该行是否含手工调整过分类的流水，渲染器据此加可见标记 */
    private final List<Boolean> rowManual = new ArrayList<>();
    /** 与表格模型行一一对应的对手方比对键（分类层 nameKey），子类视图下可能是分类有、关系列表没有的对手方 */
    private final List<String> rowPartyKeys = new ArrayList<>();
    /** 与表格模型行一一对应的关联档案，关系列表没有该对手方时为 null */
    private final List<Relationship> rowRelationships = new ArrayList<>();
    private String currentRelationshipTargetPerson;
    private Map<String, String> familyMemberMap = new LinkedHashMap<>();
    /** 双击穿透回调：(目标人员, 对手方姓名, 原始明细行号集合) → 打开汇总流水并按记录定位 */
    @FunctionalInterface
    public interface PenetrateCallback {
        void accept(String targetPerson, String counterparty, List<Integer> sourceRowIndexes);
    }

    private PenetrateCallback penetrateCallback;
    /** 手工分类调整落盘后的回调：(本次改判的逐笔流水, 新子类) → 外层就地刷新当前主体分类 */
    private java.util.function.BiConsumer<List<TransactionRecord>, String> manualCategoryChanged;

    public RelationshipAnalysisPanel() {
        setLayout(new BorderLayout());
        add(createRelationshipAnalysisPanel(), BorderLayout.CENTER);
    }

    public void setPenetrateCallback(PenetrateCallback callback) {
        this.penetrateCallback = callback;
    }

    /** 手工分类调整已保存到案件覆盖表后调用外部的就地刷新 */
    public void setManualCategoryChanged(java.util.function.BiConsumer<List<TransactionRecord>, String> callback) {
        this.manualCategoryChanged = callback;
    }

    public void setFamilyMemberMap(Map<String, String> map) {
        this.familyMemberMap = (map != null) ? new LinkedHashMap<>(map) : new LinkedHashMap<>();
    }

    /**
     * @param summary 分析层算好的大类口径（六张卡 + 对手方性质 + 未计入项），可为 null
     */
    public void update(List<Relationship> relationships, String targetPerson,
                       TransactionCategoryAnalyzer.Summary summary) {
        this.currentRelationships = relationships;
        this.currentRelationshipTargetPerson = targetPerson;
        this.categorySummary = summary;
        this.majorFilter = null;
        this.subTypeFilter = null;
        clearTimeNatureFilter();
        updateTimeNatureFilterVisibility();
        refreshMajorCards();
        refreshCounterpartyOverview();
        refreshSubChips();
        populateRelationshipTable();
        setupRelationshipTableSorting();
    }

    public void clearAll() {
        currentRelationships = null;
        currentRelationshipTargetPerson = null;
        categorySummary = null;
        majorFilter = null;
        subTypeFilter = null;
        clearTimeNatureFilter();
        updateTimeNatureFilterVisibility();
        majorCardPanels.clear();
        majorCardColors.clear();
        rowIntimate.clear();
        rowManual.clear();
        if (relationshipTableModel != null) relationshipTableModel.setRowCount(0);
        if (majorCardsPanel != null) { majorCardsPanel.removeAll(); majorCardsPanel.revalidate(); majorCardsPanel.repaint(); }
        if (subChipPanel != null) { subChipPanel.removeAll(); subChipPanel.revalidate(); subChipPanel.repaint(); }
        if (counterpartyMainLabel != null) counterpartyMainLabel.setText(" ");
        if (counterpartyWarnLabel != null) counterpartyWarnLabel.setText(" ");
    }

    private String getFamilyRelation(String name) {
        if (name == null || name.isEmpty()) return null;
        return familyMemberMap.get(name.trim());
    }

    private boolean isFamilyMember(String name) {
        return getFamilyRelation(name) != null;
    }

    // ==================== 页面骨架 ====================

    private JPanel createRelationshipAnalysisPanel() {
        JPanel panel = createPagePanel();

        // 第一行：六个大类卡片排成一排（规格与异常交易检测页 KPI 卡一致）
        majorCardsPanel = createStatCardsPanel(MAJOR_TYPES.length);
        panel.add(majorCardsPanel, BorderLayout.NORTH);

        JPanel centerPanel = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        centerPanel.setOpaque(false);

        // 子类胶囊 / 概览条 / 可疑度筛选各占一行：概览条跟随层级，放在胶囊下方
        JPanel header = new JPanel(new GridBagLayout());
        header.setOpaque(false);
        GridBagConstraints headerGbc = new GridBagConstraints();
        headerGbc.gridx = 0;
        headerGbc.weightx = 1;
        headerGbc.fill = GridBagConstraints.HORIZONTAL;
        headerGbc.insets = new Insets(0, 0, UIConstants.SPACING_SM, 0);

        // 子类胶囊独占一行，左对齐
        subChipPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        subChipPanel.setOpaque(false);
        JPanel subChipRow = new JPanel(new BorderLayout(0, 0));
        subChipRow.setOpaque(false);
        subChipRow.add(subChipPanel, BorderLayout.WEST);
        headerGbc.gridy = 0;
        header.add(subChipRow, headerGbc);

        // 对手方概览：随选中大类/子类动态变化，置于胶囊下方
        headerGbc.gridy = 1;
        header.add(createCounterpartyOverviewBar(), headerGbc);

        // 可疑度筛选独占一行，与异常交易检测页的筛选条同一套 createFilterGroup 样式
        JPanel suspicionFilter = createFilterGroup("可疑度筛选",
                new FlowLayout(FlowLayout.LEFT, 12, 0));
        JPanel suspicionContent = (JPanel) suspicionFilter.getClientProperty("filterContent");
        String[] suspLevels = {"高", "中", "低"};
        suspicionLevelCheckBoxes = new JCheckBox[suspLevels.length];
        for (int i = 0; i < suspLevels.length; i++) {
            suspicionLevelCheckBoxes[i] = new JCheckBox(suspLevels[i]);
            suspicionLevelCheckBoxes[i].setSelected(true);
            suspicionLevelCheckBoxes[i].setFont(SMALL_FONT);
            suspicionLevelCheckBoxes[i].addActionListener(e -> filterRelationshipTable());
            suspicionContent.add(suspicionLevelCheckBoxes[i]);
        }
        JButton selAll = com.bankflow.ui.theme.UIComponents.textButton("全选");
        selAll.setFont(SMALL_FONT);
        selAll.addActionListener(e -> { for (JCheckBox cb : suspicionLevelCheckBoxes) cb.setSelected(true); populateRelationshipTable(); });
        suspicionContent.add(selAll);
        JButton deselAll = com.bankflow.ui.theme.UIComponents.textButton("全不选");
        deselAll.setFont(SMALL_FONT);
        deselAll.addActionListener(e -> resetRelationshipFilter());
        suspicionContent.add(deselAll);
        headerGbc.gridy = 2;
        headerGbc.insets = new Insets(0, 0, 0, 0);
        header.add(suspicionFilter, headerGbc);

        // 节假日存取现筛查：时间性质筛选仅在「待核实 → 现金存取」子类下显示
        timeNatureFilterPanel = createTimeNatureFilter();
        timeNatureFilterPanel.setVisible(false);
        headerGbc.gridy = 3;
        headerGbc.insets = new Insets(UIConstants.SPACING_SM, 0, 0, 0);
        header.add(timeNatureFilterPanel, headerGbc);

        centerPanel.add(header, BorderLayout.NORTH);

        // 明细表：八列（亲密标记改为整行样式，不再单独成列）
        String[] cols = {"对手方姓名", "交易类型", "交易笔数", "转入", "转出", "净流入", "可疑度", "时间范围"};
        relationshipTableModel = new DefaultTableModel(cols, 0) { @Override public boolean isCellEditable(int r, int c) { return false; } };
        relationshipTable = new JTable(relationshipTableModel);
        relationshipTable.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        styleDataTable(relationshipTable);
        relationshipTable.getColumnModel().getColumn(0).setPreferredWidth(190);
        relationshipTable.getColumnModel().getColumn(1).setPreferredWidth(100);
        relationshipTable.getColumnModel().getColumn(2).setPreferredWidth(70);
        relationshipTable.getColumnModel().getColumn(3).setPreferredWidth(105);
        relationshipTable.getColumnModel().getColumn(4).setPreferredWidth(105);
        relationshipTable.getColumnModel().getColumn(5).setPreferredWidth(105);
        relationshipTable.getColumnModel().getColumn(6).setPreferredWidth(65);
        relationshipTable.getColumnModel().getColumn(7).setPreferredWidth(170);

        relationshipTable.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) {
                    int row = relationshipTable.getSelectedRow();
                    if (row < 0) return;
                    int modelRow = relationshipTable.convertRowIndexToModel(row);
                    if (modelRow < 0 || modelRow >= rowPartyKeys.size()) return;
                    String partyKey = rowPartyKeys.get(modelRow);
                    Object shownName = relationshipTableModel.getValueAt(modelRow, 0);
                    List<Integer> sourceRows = collectSourceRows(partyKey);
                    if (penetrateCallback != null && (!sourceRows.isEmpty() || !partyKey.isEmpty())) {
                        penetrateCallback.accept(currentRelationshipTargetPerson,
                                shownName == null ? partyKey : shownName.toString(), sourceRows);
                    }
                }
            }
            public void mouseEntered(java.awt.event.MouseEvent e) { relationshipTable.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)); }
            public void mouseExited(java.awt.event.MouseEvent e) { relationshipTable.setCursor(Cursor.getDefaultCursor()); }
        });

        // 右键菜单只保留「调整分类」：大类级联子类，点一下即生效
        JPopupMenu relationshipPopup = new JPopupMenu();
        relationshipPopup.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            @Override public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                rebuildAdjustMenu(relationshipPopup);
            }
            @Override public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) { }
            @Override public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) { }
        });
        relationshipTable.setComponentPopupMenu(relationshipPopup);

        // 右键先把光标所在行设为选中行，避免菜单指向上一行
        relationshipTable.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { selectRowOnRightClick(e); }
            @Override public void mouseReleased(MouseEvent e) { selectRowOnRightClick(e); }
        });

        // 渲染器只初始化一次（性能：避免每次 populate 都新建匿名类）
        relationshipTable.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            /** 当前渲染的单元格是否是需要绘制 ♥ 的姓名格 */
            private boolean intimateCell;

            @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                int modelRow = table.convertRowIndexToModel(row);
                boolean intimate = modelRow >= 0 && modelRow < rowIntimate.size()
                        && Boolean.TRUE.equals(rowIntimate.get(modelRow));
                intimateCell = intimate && column == 0;
                String susp = String.valueOf(table.getValueAt(row, 6));
                applyRiskRowStyle(this, susp, isSelected);
                // 手工调整过的行：交易类型列用警告橙加粗，并在文本前带「手工 · 」标记
                boolean manualRow = modelRow >= 0 && modelRow < rowManual.size()
                        && Boolean.TRUE.equals(rowManual.get(modelRow));
                if (column == 1 && manualRow && !isSelected) {
                    setForeground(UIConstants.WARNING_COLOR);
                    setFont(UIConstants.TABLE_BOLD_FONT);
                }
                setToolTipText(column == 1 && manualRow ? "该行包含手工调整过分类的流水" : null);
                // 亲密行：整行浅粉底（选中时保留统一选中色，避免盖住选中态）
                if (!isSelected && intimate) setBackground(UIConstants.RELATION_ROW_BG);
                // 净流入列：负数红字、正数绿字
                if (column == 5) {
                    double nf = parseAmountString(String.valueOf(value));
                    if (nf < 0) setForeground(DANGER_COLOR);
                    else if (nf > 0) setForeground(SUCCESS_COLOR);
                }
                // 亲密行：姓名左侧 2px 红条；♥ 用矢量图形绘制，避免字体缺字形显示成方块
                if (intimateCell) {
                    setText(value == null ? "" : value.toString());
                    setBorder(BorderFactory.createCompoundBorder(
                            BorderFactory.createMatteBorder(0, 2, 0, 0, DANGER_COLOR),
                            BorderFactory.createEmptyBorder(5, 20, 5, 12)));
                } else {
                    setBorder(BorderFactory.createEmptyBorder(5, 12, 5, 12));
                }
                return this;
            }

            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                if (!intimateCell) return;
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int size = 9;
                int x = 9;
                int y = (getHeight() - size) / 2;
                java.awt.geom.Path2D.Double heart = new java.awt.geom.Path2D.Double();
                double w = size, h = size;
                heart.moveTo(w * 0.5, h * 0.96);
                heart.curveTo(w * 0.06, h * 0.62, 0, h * 0.28, w * 0.19, h * 0.12);
                heart.curveTo(w * 0.34, 0, w * 0.5, h * 0.06, w * 0.5, h * 0.26);
                heart.curveTo(w * 0.5, h * 0.06, w * 0.66, 0, w * 0.81, h * 0.12);
                heart.curveTo(w, h * 0.28, w * 0.94, h * 0.62, w * 0.5, h * 0.96);
                heart.closePath();
                g2.setColor(DANGER_COLOR);
                g2.fill(java.awt.geom.AffineTransform.getTranslateInstance(x, y).createTransformedShape(heart));
                g2.dispose();
            }
        });

        JScrollPane scroll = com.bankflow.ui.theme.UIComponents.cardTable(relationshipTable);
        centerPanel.add(scroll, BorderLayout.CENTER);
        panel.add(centerPanel, BorderLayout.CENTER);
        return panel;
    }

    // ==================== 节假日存取现筛查 ====================

    /** 时间性质筛选：全部 / 节假日 / 节前三天 / 节假日加前三天（选中后只看对应现金存取明细） */
    private JPanel createTimeNatureFilter() {
        JPanel filter = createFilterGroup("时间性质筛选", new FlowLayout(FlowLayout.LEFT, 12, 0));
        JPanel content = (JPanel) filter.getClientProperty("filterContent");
        timeNatureCombo = new JComboBox<>(new String[]{
                NATURE_FILTER_ALL, NATURE_FILTER_HOLIDAY, NATURE_FILTER_PRE, NATURE_FILTER_BOTH});
        timeNatureCombo.setFont(SMALL_FONT);
        timeNatureCombo.setToolTipText("按交易日期筛选现金存取：节假日 / 节前三天 / 节假日加前三天");
        timeNatureCombo.addActionListener(e -> applyTimeNatureFilter());
        content.add(timeNatureCombo);
        return filter;
    }

    /** 切换时间性质筛选：只在「现金存取」子类范围内生效 */
    private void applyTimeNatureFilter() {
        if (syncingTimeNatureCombo) return;
        Object selected = timeNatureCombo != null ? timeNatureCombo.getSelectedItem() : null;
        String sel = selected != null ? selected.toString() : NATURE_FILTER_ALL;
        cashNatureFilter = NATURE_FILTER_ALL.equals(sel) ? null : sel;
        refreshCounterpartyOverview();
        populateRelationshipTable();
    }

    /** 时间性质筛选行仅在子类筛选为「现金存取」时显示；隐藏时立即把筛选值复位为全部 */
    private void updateTimeNatureFilterVisibility() {
        boolean visible = categorySummary != null
                && TransactionCategoryAnalyzer.SUB_CASH.equals(subTypeFilter);
        if (timeNatureFilterPanel != null) {
            timeNatureFilterPanel.setVisible(visible);
            Container parent = timeNatureFilterPanel.getParent();
            if (parent != null) {
                parent.revalidate();
                parent.repaint();
            }
        }
        if (!visible) clearTimeNatureFilter();
    }

    /** 重置时间性质筛选（不触发下拉框监听） */
    private void clearTimeNatureFilter() {
        cashNatureFilter = null;
        if (timeNatureCombo != null
                && !NATURE_FILTER_ALL.equals(String.valueOf(timeNatureCombo.getSelectedItem()))) {
            syncingTimeNatureCombo = true;
            timeNatureCombo.setSelectedItem(NATURE_FILTER_ALL);
            syncingTimeNatureCombo = false;
        }
    }

    private boolean cashNatureFilterActive() {
        return cashNatureFilter != null && categorySummary != null;
    }

    private boolean matchesCashNature(HolidayCalendar.TimeNature nature) {
        if (cashNatureFilter == null || nature == null) return false;
        if (NATURE_FILTER_HOLIDAY.equals(cashNatureFilter)) {
            return nature == HolidayCalendar.TimeNature.HOLIDAY;
        }
        if (NATURE_FILTER_PRE.equals(cashNatureFilter)) {
            return nature == HolidayCalendar.TimeNature.PRE_HOLIDAY;
        }
        if (NATURE_FILTER_BOTH.equals(cashNatureFilter)) {
            return nature == HolidayCalendar.TimeNature.HOLIDAY
                    || nature == HolidayCalendar.TimeNature.PRE_HOLIDAY;
        }
        return false;
    }

    /** 时间性质筛选下的现金存取聚合行 */
    private static final class CashAgg {
        String key;
        String name;
        BigDecimal income = BigDecimal.ZERO;
        BigDecimal expense = BigDecimal.ZERO;
        int count;
        LocalDateTime first;
        LocalDateTime last;

        BigDecimal gross() {
            return income.add(expense);
        }
    }

    // ==================== 六张大类卡 ====================

    private void refreshMajorCards() {
        majorCardsPanel.removeAll();
        majorCardPanels.clear();
        majorCardColors.clear();
        for (int i = 0; i < MAJOR_TYPES.length; i++) {
            String major = MAJOR_TYPES[i];
            Color color = MAJOR_COLORS[i % MAJOR_COLORS.length];
            TransactionCategoryAnalyzer.MajorStat stat = categorySummary != null ? categorySummary.get(major) : null;
            JPanel card = buildMajorCard(major, stat, color);
            majorCardsPanel.add(card);
            majorCardPanels.put(major, card);
            majorCardColors.put(major, color);
        }
        majorCardsPanel.revalidate();
        majorCardsPanel.repaint();
    }

    /** 大类卡：与异常交易检测页 KPI 卡同一套规格（标题 + 主数字 + 口径副标题），点击筛选 */
    private JPanel buildMajorCard(String major, TransactionCategoryAnalyzer.MajorStat stat, Color color) {
        BigDecimal income = stat != null ? stat.income : BigDecimal.ZERO;
        BigDecimal expense = stat != null ? stat.expense : BigDecimal.ZERO;
        BigDecimal net = stat != null ? stat.net : BigDecimal.ZERO;
        BigDecimal percent = stat != null ? stat.percent : BigDecimal.ZERO;
        int txns = stat != null ? stat.transactionCount : 0;
        int parties = stat != null ? stat.counterpartyCount : 0;

        // 复用异常交易检测页的 KPI 卡：标题 CAPTION_FONT / 数值 PAGE_TITLE_FONT / 左侧 3px 竖条
        JPanel card = createAnomalyStatCard(major, formatNetAmount(net),
                net.signum() < 0 ? DANGER_COLOR : color);
        card.setToolTipText(String.format("点击只看「%s」，再次点击取消；占比 %.1f%%，转入 %s / 转出 %s · %,d 笔 · %,d 个对手方",
                major, percent.doubleValue(), formatAmount(income), formatAmount(expense), txns, parties));
        styleMajorCard(card, major.equals(majorFilter), color);
        MouseAdapter clickHandler = new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                applyMajorFilter(major);
            }
        };
        bindClickRecursively(card, clickHandler);
        return card;
    }

    /** 鼠标事件只投递给命中的最深层组件，卡片内的标签也要绑定同一响应，整卡才真正可点 */
    private static void bindClickRecursively(Component component, MouseAdapter listener) {
        component.addMouseListener(listener);
        component.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                bindClickRecursively(child, listener);
            }
        }
    }

    /** 大类卡状态：可点击 + 激活态主题色描边（内边距与异常页 KPI 卡一致：上下 6px、左右 16px） */
    private void styleMajorCard(JPanel card, boolean active, Color color) {
        card.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        card.setBackground(UIConstants.CARD_BG);
        javax.swing.border.Border inner = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 3, 0, 0, color),
                BorderFactory.createEmptyBorder(6, UIConstants.SPACING_MD, 6, UIConstants.SPACING_MD));
        Color outline = active ? color : BORDER_LIGHT;
        card.setBorder(BorderFactory.createCompoundBorder(new RoundedLineBorder(outline, UIConstants.RADIUS_MD), inner));
        card.repaint();
    }

    /** 切换大类筛选：子类胶囊随之重建，明细只做过滤不重新统计 */
    private void applyMajorFilter(String major) {
        clearTimeNatureFilter();
        majorFilter = major.equals(majorFilter) ? null : major;
        subTypeFilter = null;
        updateTimeNatureFilterVisibility();
        for (Map.Entry<String, JPanel> entry : majorCardPanels.entrySet()) {
            styleMajorCard(entry.getValue(), entry.getKey().equals(majorFilter), majorCardColors.get(entry.getKey()));
        }
        refreshSubChips();
        refreshCounterpartyOverview();
        populateRelationshipTable();
    }

    // ==================== 对手方概览条 ====================

    private JPanel createCounterpartyOverviewBar() {
        JPanel bar = new JPanel(new BorderLayout(16, 0));
        bar.setOpaque(true);
        bar.setBackground(UIConstants.SECTION_BG);
        bar.setBorder(BorderFactory.createCompoundBorder(
                new RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_SM),
                BorderFactory.createEmptyBorder(6, 10, 6, 10)));

        counterpartyMainLabel = new JLabel(" ");
        counterpartyMainLabel.setFont(LABEL_FONT);
        counterpartyMainLabel.setForeground(UIConstants.TEXT_PRIMARY);

        counterpartyWarnLabel = new JLabel(" ");
        counterpartyWarnLabel.setFont(SMALL_FONT);
        counterpartyWarnLabel.setForeground(UIConstants.WARNING_COLOR);

        JPanel warnWrap = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        warnWrap.setOpaque(false);
        warnWrap.add(counterpartyWarnLabel);

        bar.add(counterpartyMainLabel, BorderLayout.WEST);
        bar.add(warnWrap, BorderLayout.EAST);
        return bar;
    }

    /** 概览数字全部取自分析层 Summary，界面不重算；范围标签随选中大类/子类变化 */
    private void refreshCounterpartyOverview() {
        if (counterpartyMainLabel == null || counterpartyWarnLabel == null) return;
        if (categorySummary == null) {
            counterpartyMainLabel.setText("对手方 —");
            counterpartyWarnLabel.setText(" ");
            return;
        }
        // 子类层：范围标签 + 该子类对手方性质 + 笔数 + 转入/转出规模
        if (subTypeFilter != null) {
            TransactionCategoryAnalyzer.SubStat st = findSubStat(subTypeFilter);
            if (st != null) {
                counterpartyMainLabel.setText(buildScopeOverview(st.subType,
                        st.counterpartyCount, st.naturalCount, st.orgCount,
                        st.channelCount, st.missingCount, st.transactionCount,
                        st.income, st.expense));
                counterpartyWarnLabel.setText("");
                return;
            }
        }
        // 大类层
        if (majorFilter != null) {
            TransactionCategoryAnalyzer.MajorStat st = categorySummary.get(majorFilter);
            if (st != null) {
                counterpartyMainLabel.setText(buildScopeOverview(st.major,
                        st.counterpartyCount, st.naturalCount, st.orgCount,
                        st.channelCount, st.missingCount, st.transactionCount,
                        st.income, st.expense));
                counterpartyWarnLabel.setText("");
                return;
            }
        }
        // 未选层级：全量概览
        counterpartyMainLabel.setText("<html><b>全部</b> · 对手方 <b>" + fmtInt(categorySummary.counterpartyTotal)
                + "</b> · 自然人 <b>" + fmtInt(categorySummary.naturalCount) + "</b>"
                + " · 机构 <b>" + fmtInt(categorySummary.orgCount) + "</b>"
                + " · 通道 <b>" + fmtInt(categorySummary.channelCount) + "</b>"
                + " · 缺失 <b>" + fmtInt(categorySummary.missingCount) + "</b></html>");

        if (categorySummary.excludedOutflow.signum() <= 0
                && categorySummary.excludedInflow.signum() <= 0) {
            counterpartyWarnLabel.setText("");
            counterpartyWarnLabel.setToolTipText(null);
        } else {
            BigDecimal total = categorySummary.excludedOutflow.add(categorySummary.excludedInflow);
            int count = categorySummary.excludedOutflowCount + categorySummary.excludedInflowCount;
            counterpartyWarnLabel.setForeground(UIConstants.TEXT_SECONDARY);
            counterpartyWarnLabel.setText("<html>另有 <b>" + formatAmount(total)
                    + "</b> 为本人账户互转，未计入分类</html>");
            counterpartyWarnLabel.setToolTipText("转出 " + formatAmount(categorySummary.excludedOutflow)
                    + "（" + fmtInt(categorySummary.excludedOutflowCount) + " 笔）/ 转入 "
                    + formatAmount(categorySummary.excludedInflow)
                    + "（" + fmtInt(categorySummary.excludedInflowCount) + " 笔），共 "
                    + fmtInt(count) + " 笔");
        }
    }

    /** 某一层级（大类/子类）的概览文案，数字均来自落库的 MajorStat / SubStat */
    private static String buildScopeOverview(String scope, int parties, int natural, int org,
                                             int channel, int missing, int txns,
                                             BigDecimal income, BigDecimal expense) {
        return "<html><b>" + scope + "</b>"
                + " · 对手方 <b>" + fmtInt(parties) + "</b>"
                + " · 自然人 <b>" + fmtInt(natural) + "</b>"
                + " · 机构 <b>" + fmtInt(org) + "</b>"
                + " · 通道 <b>" + fmtInt(channel) + "</b>"
                + " · 缺失 <b>" + fmtInt(missing) + "</b>"
                + " · " + fmtInt(txns) + " 笔"
                + " · 转入 <b>" + formatScaleAmount(income) + "</b>"
                + " · 转出 <b>" + formatScaleAmount(expense) + "</b></html>";
    }

    /** 规模金额显示：沿用卡片格式，去掉货币符号，数字与单位之间留一个空格 */
    private static String formatScaleAmount(BigDecimal amount) {
        String s = formatAmount(amount);
        if (s.startsWith("¥")) s = s.substring(1);
        if (s.endsWith("万") || s.endsWith("亿")) {
            return s.substring(0, s.length() - 1) + " " + s.charAt(s.length() - 1);
        }
        return s + " 元";
    }

    private TransactionCategoryAnalyzer.SubStat findSubStat(String sub) {
        if (categorySummary == null || sub == null) return null;
        for (TransactionCategoryAnalyzer.SubStat st : categorySummary.subs) {
            if (sub.equals(st.subType)) return st;
        }
        return null;
    }

    // ==================== 子类胶囊 ====================

    /** 只显示当前选中大类下的子类；未选大类时展示全部子类，便于直接按子类筛选 */
    private void refreshSubChips() {
        subChipPanel.removeAll();
        for (String sub : subTypesForChips()) {
            subChipPanel.add(buildSubChip(sub, sub.equals(subTypeFilter)));
        }
        subChipPanel.revalidate();
        subChipPanel.repaint();
    }

    /**
     * 子类胶囊优先按 store 里落库的 categorySummary 顺序生成，保证与卡片口径一致；
     * 只取 SUB_ORDER 登记过的子类，旧版本残留或脏值（如历史子类名）一律不进胶囊。
     */
    private String[] subTypesForChips() {
        if (categorySummary != null && !categorySummary.subs.isEmpty()) {
            List<String> list = new ArrayList<>();
            for (TransactionCategoryAnalyzer.SubStat st : categorySummary.subs) {
                if (!TransactionCategoryAnalyzer.isKnownSub(st.subType)) continue;
                if (majorFilter == null || majorFilter.equals(st.major)) list.add(st.subType);
            }
            if (!list.isEmpty()) return list.toArray(new String[0]);
        }
        return majorFilter != null
                ? TransactionCategoryAnalyzer.subTypesOf(majorFilter)
                : allSubTypes();
    }

    private static String[] allSubTypes() {
        List<String> all = new ArrayList<>();
        for (String major : MAJOR_TYPES) all.addAll(Arrays.asList(TransactionCategoryAnalyzer.subTypesOf(major)));
        return all.toArray(new String[0]);
    }

    private JLabel buildSubChip(String text, boolean active) {
        JLabel chip = new JLabel(text);
        chip.setFont(SMALL_FONT.deriveFont(active ? Font.BOLD : Font.PLAIN));
        chip.setOpaque(true);
        chip.setBackground(active ? CHIP_ACTIVE_BG : UIConstants.CARD_BG);
        chip.setForeground(active ? Color.WHITE : UIConstants.TEXT_SECONDARY);
        chip.setBorder(BorderFactory.createCompoundBorder(
                new RoundedLineBorder(active ? CHIP_ACTIVE_BG : UIConstants.BORDER_LIGHT, UIConstants.RADIUS_SM),
                BorderFactory.createEmptyBorder(3, 10, 3, 10)));
        chip.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        chip.setToolTipText("点击只看「" + text + "」，再次点击取消");
        chip.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                applySubTypeFilter(text);
            }
        });
        return chip;
    }

    private static final Color CHIP_ACTIVE_BG = new Color(0x2F, 0x34, 0x38);

    private void applySubTypeFilter(String sub) {
        clearTimeNatureFilter();
        subTypeFilter = sub.equals(subTypeFilter) ? null : sub;
        updateTimeNatureFilterVisibility();
        refreshSubChips();
        refreshCounterpartyOverview();
        populateRelationshipTable();
    }

    // ==================== 明细表 ====================

    /**
     * 收集该对手方在期间明细中的原始流水行号，供汇总流水按记录定位。
     * 不依赖对手方文本匹配，名称被合并、改名或为空时也能落到明细。
     */
    private List<Integer> collectSourceRows(String counterparty) {
        if (categorySummary == null || counterparty == null) return Collections.emptyList();
        String key = nameKey(counterparty);
        Set<Integer> rows = new TreeSet<>();
        boolean cashScope = cashNatureFilterActive();
        for (TransactionCategoryAnalyzer.PeriodRecord pr : categorySummary.periodRecords) {
            if (pr == null || pr.record == null || pr.record.sourceRowIndex < 0) continue;
            if (cashScope) {
                // 时间性质视图：只穿透同性质、同对手方的现金存取记录
                if (!pr.cash || !matchesCashNature(pr.timeNature)) continue;
            } else {
                // 子类视图下只穿透当前子类的记录，保证明细与行上的切片数字一致
                if (subTypeFilter != null && !subTypeFilter.equals(pr.sub)) continue;
                // 大类视图下还要按当前大类收敛：空对手方（key 为空串）会把工资/现金/消费等
                // 各大类的无对手方记录都算进同一个桶，只按 key 匹配就会捞多
                if (subTypeFilter == null && majorFilter != null && !majorFilter.equals(pr.major)) continue;
            }
            if (key.equals(nameKey(pr.counterparty))) rows.add(pr.record.sourceRowIndex);
        }
        return new ArrayList<>(rows);
    }

    /** 姓名比对键：与分类层一致，去掉普通空格、全角空格与零宽字符 */
    private static String nameKey(String name) {
        return name == null ? "" : name.replaceAll("[\\s\\u3000\\u200B]", "");
    }

    // ==================== 手动分类调整 ====================

    /** 当前筛选范围（大类 / 子类 / 时间性质）下含手工调整流水的对手方键 */
    private Set<String> manualPartyKeysInScope() {
        if (categorySummary == null) return Collections.emptySet();
        Set<String> keys = new HashSet<>();
        for (TransactionCategoryAnalyzer.PeriodRecord pr : categorySummary.periodRecords) {
            if (pr == null || !pr.manual) continue;
            if (!matchesCurrentScope(pr)) continue;
            keys.add(pr.partyKey != null ? pr.partyKey : nameKey(pr.counterparty));
        }
        return keys;
    }

    /** 该逐笔记录是否落在当前明细表的筛选范围内 */
    private boolean matchesCurrentScope(TransactionCategoryAnalyzer.PeriodRecord pr) {
        if (cashNatureFilterActive()) return pr.cash && matchesCashNature(pr.timeNature);
        if (subTypeFilter != null) return subTypeFilter.equals(pr.sub);
        if (majorFilter != null) return majorFilter.equals(pr.major);
        return true;
    }

    /** 表格某行对应的逐笔流水（与明细行同一筛选范围） */
    private List<TransactionCategoryAnalyzer.PeriodRecord> recordsOfRow(int modelRow) {
        List<TransactionCategoryAnalyzer.PeriodRecord> list = new ArrayList<>();
        if (categorySummary == null || modelRow < 0 || modelRow >= rowPartyKeys.size()) return list;
        String key = rowPartyKeys.get(modelRow);
        for (TransactionCategoryAnalyzer.PeriodRecord pr : categorySummary.periodRecords) {
            if (pr == null || pr.record == null) continue;
            String partyKey = pr.partyKey != null ? pr.partyKey : nameKey(pr.counterparty);
            if (!key.equals(partyKey)) continue;
            if (!matchesCurrentScope(pr)) continue;
            list.add(pr);
        }
        return list;
    }

    private void selectRowOnRightClick(MouseEvent e) {
        if (!SwingUtilities.isRightMouseButton(e)) return;
        int row = relationshipTable.rowAtPoint(e.getPoint());
        if (row >= 0 && row < relationshipTable.getRowCount()) {
            relationshipTable.setRowSelectionInterval(row, row);
        }
    }

    /**
     * 右键菜单：只保留「调整分类」。
     * 有对手方的行按对手方聚合，直接级联大类 → 子类，一次覆盖该行全部逐笔；
     * 「对手方缺失」行没有对手方聚合口径，先弹窗选出该行的一笔，再选大类 → 子类，只改该笔。
     */
    private void rebuildAdjustMenu(JPopupMenu popup) {
        popup.removeAll();
        int viewRow = relationshipTable.getSelectedRow();
        int modelRow = viewRow >= 0 ? relationshipTable.convertRowIndexToModel(viewRow) : -1;
        List<TransactionCategoryAnalyzer.PeriodRecord> records = recordsOfRow(modelRow);
        String partyKey = modelRow >= 0 && modelRow < rowPartyKeys.size() ? rowPartyKeys.get(modelRow) : null;
        boolean missingParty = partyKey == null || partyKey.isEmpty();

        if (missingParty) {
            JMenuItem pick = new JMenuItem("调整分类");
            pick.setFont(LABEL_FONT);
            pick.setEnabled(!records.isEmpty());
            pick.addActionListener(e -> showMissingPartyAdjustDialog(records));
            popup.add(pick);
            return;
        }
        JMenu adjust = new JMenu("调整分类");
        adjust.setFont(LABEL_FONT);
        adjust.setEnabled(!records.isEmpty());
        for (String major : MAJOR_TYPES) {
            JMenu majorMenu = new JMenu(major);
            majorMenu.setFont(LABEL_FONT);
            for (String sub : TransactionCategoryAnalyzer.subTypesOf(major)) {
                JMenuItem subItem = new JMenuItem(sub);
                subItem.setFont(LABEL_FONT);
                subItem.addActionListener(e -> applyManualCategory(records, sub));
                majorMenu.add(subItem);
            }
            adjust.add(majorMenu);
        }
        popup.add(adjust);
    }

    /**
     * 把指定的逐笔流水归到子类：只写子类，大类由子类自动确定。
     * 覆盖表按去重键指纹写入案件根目录；随后的刷新只用内存数据就地重算分类结果，
     * 不重新读取 Excel、不走解析缓存。
     */
    private void applyManualCategory(List<TransactionCategoryAnalyzer.PeriodRecord> records, String sub) {
        if (records == null || records.isEmpty() || !TransactionCategoryAnalyzer.isKnownSub(sub)) return;
        List<TransactionRecord> targets = new ArrayList<>(records.size());
        for (TransactionCategoryAnalyzer.PeriodRecord pr : records) {
            if (pr != null && pr.record != null) targets.add(pr.record);
        }
        if (targets.isEmpty()) return;
        if (!CategoryOverrideStore.putAll(sub, targets)) {
            UIComponents.showInfo(this, "保存失败：案件目录未知或文件不可写。", "调整分类");
            return;
        }
        if (manualCategoryChanged != null) manualCategoryChanged.accept(targets, sub);
    }

    /**
     * 对手方缺失行的逐笔调整弹窗：没有对手方聚合口径，先列出该行流水供选一笔或多笔
     * （Ctrl 点选 / Shift 连选），再按「大类 → 子类」选择，一次覆盖所选的全部流水。
     * 视觉复用 UIComponents 的标题/表格/按钮与 UIConstants 令牌，不新造颜色字体。
     */
    private void showMissingPartyAdjustDialog(List<TransactionCategoryAnalyzer.PeriodRecord> records) {
        if (records == null || records.isEmpty()) return;
        JPanel root = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        root.setBackground(UIConstants.PAGE_BG);
        root.setBorder(BorderFactory.createEmptyBorder(UIConstants.SPACING_MD, UIConstants.SPACING_LG,
                UIConstants.SPACING_MD, UIConstants.SPACING_LG));

        JPanel head = new JPanel(new BorderLayout(0, UIConstants.SPACING_XS));
        head.setOpaque(false);
        head.add(UIComponents.sectionHeader("调整对手方缺失流水"), BorderLayout.NORTH);
        JLabel tip = new JLabel("<html>对手方缺失没有对手方聚合口径：先在逐笔列表选一笔或多笔（Ctrl 点选 / Shift 连选），"
                + "再选大类 → 子类，一次覆盖所选的流水；大类随子类自动确定。</html>");
        tip.setFont(SMALL_FONT);
        tip.setForeground(UIConstants.TEXT_SECONDARY);
        head.add(tip, BorderLayout.CENTER);
        root.add(head, BorderLayout.NORTH);

        DateTimeFormatter timeFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        String[] cols = {"交易时间", "借贷", "金额", "交易摘要", "当前子类"};
        Object[][] data = new Object[records.size()][cols.length];
        for (int i = 0; i < records.size(); i++) {
            TransactionCategoryAnalyzer.PeriodRecord pr = records.get(i);
            TransactionRecord r = pr.record;
            data[i][0] = r != null && r.time != null ? r.time.format(timeFmt) : "";
            data[i][1] = pr.income ? "进" : "出";
            data[i][2] = formatAmount(pr.amount);
            data[i][3] = r != null && r.summary != null ? r.summary : "";
            data[i][4] = pr.sub;
        }
        DefaultTableModel model = new DefaultTableModel(data, cols) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        JTable table = new JTable(model);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        styleDataTable(table);
        int[] widths = {150, 50, 100, 220, 120};
        for (int i = 0; i < widths.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }
        // 与 Swing 表格默认交互一致：多选区间选择，支持 Ctrl 点选 / Shift 连选
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        if (table.getRowCount() > 0) table.setRowSelectionInterval(0, 0);
        JScrollPane scroll = UIComponents.cardTable(table);
        scroll.setPreferredSize(new Dimension(620, 230));
        root.add(scroll, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        south.setOpaque(false);
        JPanel form = createFilterGroup("选择分类（大类 → 子类）", new FlowLayout(FlowLayout.LEFT, 12, 0));
        JPanel formContent = (JPanel) form.getClientProperty("filterContent");
        JComboBox<String> majorCombo = new JComboBox<>();
        majorCombo.setFont(SMALL_FONT);
        majorCombo.addItem("请选择大类");
        for (String major : MAJOR_TYPES) majorCombo.addItem(major);
        JComboBox<String> subCombo = new JComboBox<>();
        subCombo.setFont(SMALL_FONT);
        subCombo.setEnabled(false);
        majorCombo.addActionListener(e -> {
            subCombo.removeAllItems();
            String major = (String) majorCombo.getSelectedItem();
            if (major == null || "请选择大类".equals(major)) {
                subCombo.setEnabled(false);
                return;
            }
            for (String sub : TransactionCategoryAnalyzer.subTypesOf(major)) subCombo.addItem(sub);
            subCombo.setEnabled(subCombo.getItemCount() > 0);
            if (subCombo.getItemCount() > 0) subCombo.setSelectedIndex(0);
        });
        formContent.add(majorCombo);
        formContent.add(subCombo);
        south.add(form, BorderLayout.NORTH);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton cancel = UIComponents.secondaryButton("取消");
        cancel.addActionListener(e -> closeDialogOf(root));
        JButton ok = UIComponents.primaryButton("确定");
        ok.addActionListener(e -> {
            int[] rows = table.getSelectedRows();
            if (rows == null || rows.length == 0) {
                UIComponents.showInfo(root, "请至少选择一笔要调整的流水。", "调整分类");
                return;
            }
            String major = (String) majorCombo.getSelectedItem();
            if (major == null || "请选择大类".equals(major)) {
                UIComponents.showInfo(root, "请先选择大类。", "调整分类");
                return;
            }
            String sub = (String) subCombo.getSelectedItem();
            if (sub == null || sub.isEmpty()) {
                UIComponents.showInfo(root, "请选择子类。", "调整分类");
                return;
            }
            List<TransactionCategoryAnalyzer.PeriodRecord> picked = new ArrayList<>(rows.length);
            for (int row : rows) {
                if (row >= 0 && row < records.size()) picked.add(records.get(row));
            }
            if (picked.isEmpty()) return;
            closeDialogOf(root);
            applyManualCategory(picked, sub);
        });
        buttons.add(cancel);
        buttons.add(ok);
        south.add(buttons, BorderLayout.SOUTH);
        root.add(south, BorderLayout.SOUTH);

        DialogStyle.form(SwingUtilities.getWindowAncestor(this), "调整分类")
                .customSize(680, 1000, 480, 700)
                .content(root)
                .open();
    }

    private static void closeDialogOf(Component component) {
        Window window = SwingUtilities.getWindowAncestor(component);
        if (window != null) window.dispose();
    }

    /** 全选视图的「交易类型」：直接取分类结果里的主导子类，不再按名字重算 */
    private String dominantSubOf(String name) {
        if (categorySummary == null) return null;
        TransactionCategoryAnalyzer.PartyStat party = categorySummary.party(name);
        return party != null ? party.sub : null;
    }

    /**
     * 大类筛选下的「交易类型」：取该对手方在本大类内发生额最大的子类。
     * 一个银行可能同时有「房贷按揭」和「账户类（短信费）」两批记录，
     * 待核实视图里应显示账户类，而不是把全局主导的房贷按揭再显示一遍。
     */
    private String subInMajor(String name, String major) {
        if (categorySummary == null || major == null) return null;
        TransactionCategoryAnalyzer.PartyStat party = categorySummary.party(name);
        if (party == null) return null;
        String best = null;
        BigDecimal bestGross = new BigDecimal("-1");
        for (Map.Entry<String, TransactionCategoryAnalyzer.CellStat> e : party.subCells.entrySet()) {
            // 只认登记过的子类：majorOf 对未登记子类会兜底成「待核实」，
            // 旧结果里未登记的子类名会被算进待核实行，导致该行金额大于子类切片
            if (!TransactionCategoryAnalyzer.isKnownSub(e.getKey())) continue;
            if (!major.equals(TransactionCategoryAnalyzer.majorOf(e.getKey()))) continue;
            TransactionCategoryAnalyzer.CellStat cell = e.getValue();
            BigDecimal gross = cell.income.add(cell.expense);
            if (cell.count > 0 && gross.compareTo(bestGross) > 0) {
                bestGross = gross;
                best = e.getKey();
            }
        }
        return best;
    }

    /** 交易类型展示：有分类结果读主导子类，无分类数据才按名字兜底 */
    private String displaySubOf(Relationship rel) {
        String dominant = dominantSubOf(rel.getName());
        return dominant != null ? dominant : displayTypeOf(rel);
    }

    /** 关联人的展示类型：子类口径，与卡片统计、胶囊筛选共用同一个判定入口 */
    private String displayTypeOf(Relationship r) {
        // 家庭成员沿用 FamilyFlowClassifier 的认定结果，统一归「家庭往来」
        if (isFamilyMember(r.getName())) return TransactionCategoryAnalyzer.SUB_FAMILY;
        BigDecimal income = r.getIncomeAmount() != null ? r.getIncomeAmount() : BigDecimal.ZERO;
        BigDecimal expense = r.getExpenseAmount() != null ? r.getExpenseAmount() : BigDecimal.ZERO;
        BigDecimal net = income.subtract(expense);
        return TransactionCategoryAnalyzer.subTypeOf(r.getName(), r.getRelationshipType(), net);
    }

    private void populateRelationshipTable() {
        relationshipTableModel.setRowCount(0);
        rowIntimate.clear();
        rowManual.clear();
        rowPartyKeys.clear();
        rowRelationships.clear();
        if (currentRelationships == null) currentRelationships = new ArrayList<>();
        DateTimeFormatter dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd");
        Set<String> selLevels = selectedSuspicionLevels();
        boolean fLevel = suspicionLevelCheckBoxes != null
                && !selLevels.isEmpty() && selLevels.size() < suspicionLevelCheckBoxes.length;

        List<Object[]> rows = new ArrayList<>();
        List<Boolean> intimateFlags = new ArrayList<>();
        boolean subScoped = subTypeFilter != null;
        Set<String> subParties = subScoped && categorySummary != null
                ? categorySummary.partiesOfSub(subTypeFilter) : null;

        if (cashNatureFilterActive()) {
            // 节假日存取现筛查：只展示命中时间性质的现金存取对手方切片
            fillCashNatureRows(dateFmt, fLevel, selLevels, rows, intimateFlags);
        } else if (subScoped && subParties != null && !subParties.isEmpty()) {
            // 子类视图：行直接来自分类层的对手方切片。分类里有、关联分析列表里没有
            // （或名字对不上）的对手方也要出行，不能靠关系全量名单兜底
            fillSubScopedRows(subTypeFilter, dateFmt, fLevel, selLevels, rows, intimateFlags);
        } else if (!subScoped && majorFilter != null && categorySummary != null
                && !categorySummary.partiesOfMajor(majorFilter).isEmpty()) {
            // 大类视图：同样只取该大类的切片，金额与交易类型都按该大类收窄
            fillMajorScopedRows(majorFilter, dateFmt, fLevel, selLevels, rows, intimateFlags);
        } else {
            if (currentRelationships.isEmpty()) return;
            fillRelationshipRows(dateFmt, rows, intimateFlags);
        }
        // 手工调整标记：当前筛选范围内含手工分类流水的对手方行，交易类型前加标记
        Set<String> manualKeys = manualPartyKeysInScope();
        for (int i = 0; i < rows.size(); i++) {
            String partyKey = i < rowPartyKeys.size() ? rowPartyKeys.get(i) : "";
            boolean manual = manualKeys.contains(partyKey);
            if (manual) {
                Object type = rows.get(i)[1];
                rows.get(i)[1] = MANUAL_MARK + (type == null ? "" : type.toString());
            }
            rowManual.add(manual);
        }
        // 批量填充（只触发 1 次 fireTableDataChanged 事件）
        @SuppressWarnings({"unchecked", "rawtypes"})
        java.util.Vector dataVector = relationshipTableModel.getDataVector();
        dataVector.clear();
        for (Object[] row : rows) dataVector.add(new Vector(java.util.Arrays.asList(row)));
        rowIntimate.addAll(intimateFlags);
        relationshipTableModel.fireTableDataChanged();
    }

    /** 全选/无分类数据时的行：沿用关系分析列表，金额取对手方全量 */
    private void fillRelationshipRows(DateTimeFormatter dateFmt, List<Object[]> rows, List<Boolean> intimateFlags) {
        List<Relationship> filtered = filterRelationshipData();
        for (Relationship rel : filtered) {
            String name = rel.getName() != null ? rel.getName() : "";
            // 全选：读分类出来的主导子类；按大类筛选时收窄到该大类内的主导子类，
            // 不再用「只吃对手方名」的旧入口把同一笔显示成别的子类
            String scopedType = majorFilter != null ? subInMajor(name, majorFilter) : null;
            String displayType = scopedType != null ? scopedType : displaySubOf(rel);
            boolean isFamily = isFamilyMember(name);
            String suspLevel = rel.getSuspicionLevel() != null ? rel.getSuspicionLevel() : "低";
            if (isFamily) suspLevel = "低";
            // 亲密标记只对自然人对手方生效（家庭往来也算自然人）；
            // 机构、账户类、银行内部户、支付通道、对手方缺失一律不标
            boolean naturalParty = TransactionCategoryAnalyzer.NATURE_NATURAL.equals(
                    TransactionCategoryAnalyzer.natureOfSub(displayType));
            String timeRange = "";
            if (rel.getFirstTransactionTime() != null && rel.getLastTransactionTime() != null) {
                timeRange = rel.getFirstTransactionTime().format(dateFmt) + " ~ " + rel.getLastTransactionTime().format(dateFmt);
            } else if (rel.getFirstTransactionTime() != null) {
                timeRange = rel.getFirstTransactionTime().format(dateFmt) + " ~";
            } else if (rel.getLastTransactionTime() != null) {
                timeRange = "~ " + rel.getLastTransactionTime().format(dateFmt);
            }
            BigDecimal income = rel.getIncomeAmount() != null ? rel.getIncomeAmount() : BigDecimal.ZERO;
            BigDecimal expense = rel.getExpenseAmount() != null ? rel.getExpenseAmount() : BigDecimal.ZERO;
            rows.add(new Object[]{
                name, displayType,
                rel.getTransactionCount(), formatAmount(income), formatAmount(expense),
                formatNetAmount(income.subtract(expense)),
                suspLevel, timeRange
            });
            intimateFlags.add(naturalParty && rel.getIntimateTransactionCount() > 0);
            rowPartyKeys.add(nameKey(name));
            rowRelationships.add(rel);
        }
    }

    /**
     * 大类视图的行：只取该大类下的记录切片（与卡片对手方数、金额同源），
     * 交易类型显示该大类内发生额最大的子类。
     * 否则银行这类对手方会带着全量金额和全局主导子类（如房贷按揭）出现在待核实视图里。
     */
    private void fillMajorScopedRows(String major, DateTimeFormatter dateFmt, boolean fLevel,
                                     Set<String> selLevels, List<Object[]> rows, List<Boolean> intimateFlags) {
        Map<String, Relationship> relByKey = new HashMap<>();
        for (Relationship r : currentRelationships) relByKey.putIfAbsent(nameKey(r.getName()), r);

        // 该大类下每个对手方的首末交易时间，一次扫描取全
        Map<String, LocalDateTime[]> ranges = new HashMap<>();
        for (TransactionCategoryAnalyzer.PeriodRecord pr : categorySummary.periodRecords) {
            if (pr == null || pr.record == null || pr.record.time == null) continue;
            if (!major.equals(pr.major)) continue;
            String k = nameKey(pr.counterparty);
            LocalDateTime[] rg = ranges.get(k);
            if (rg == null) {
                ranges.put(k, new LocalDateTime[]{pr.record.time, pr.record.time});
            } else {
                if (pr.record.time.isBefore(rg[0])) rg[0] = pr.record.time;
                if (pr.record.time.isAfter(rg[1])) rg[1] = pr.record.time;
            }
        }

        List<Object[]> tmpRows = new ArrayList<>();
        List<BigDecimal> sortKeys = new ArrayList<>();
        List<Boolean> tmpIntimate = new ArrayList<>();
        List<String> tmpKeys = new ArrayList<>();
        List<Relationship> tmpRels = new ArrayList<>();
        for (String key : categorySummary.partiesOfMajor(major)) {
            TransactionCategoryAnalyzer.PartyStat party = categorySummary.party(key);
            if (party == null) continue;
            BigDecimal income = BigDecimal.ZERO;
            BigDecimal expense = BigDecimal.ZERO;
            int count = 0;
            for (Map.Entry<String, TransactionCategoryAnalyzer.CellStat> e : party.subCells.entrySet()) {
                // 与子类视图同口径：未登记子类不算进任何大类（majorOf 会把它兜底进待核实）
                if (!TransactionCategoryAnalyzer.isKnownSub(e.getKey())) continue;
                if (!major.equals(TransactionCategoryAnalyzer.majorOf(e.getKey()))) continue;
                income = income.add(e.getValue().income);
                expense = expense.add(e.getValue().expense);
                count += e.getValue().count;
            }
            if (count == 0) continue;
            String sub = subInMajor(key, major);
            Relationship rel = relByKey.get(key);
            String name = party.displayName != null && !party.displayName.isEmpty()
                    ? party.displayName
                    : (key.isEmpty() ? TransactionCategoryAnalyzer.SUB_MISSING_PARTY : key);
            boolean family = isFamilyMember(name);
            String suspLevel = rel != null && rel.getSuspicionLevel() != null ? rel.getSuspicionLevel() : "低";
            if (family) suspLevel = "低";
            if (fLevel && !selLevels.contains(suspLevel)) continue;
            String timeRange = "";
            LocalDateTime[] rg = ranges.get(key);
            if (rg != null) timeRange = rg[0].format(dateFmt) + " ~ " + rg[1].format(dateFmt);
            boolean naturalParty = TransactionCategoryAnalyzer.NATURE_NATURAL.equals(
                    TransactionCategoryAnalyzer.natureOfSub(sub));
            tmpRows.add(new Object[]{
                name, sub != null ? sub : TransactionCategoryAnalyzer.majorOf(sub),
                count, formatAmount(income), formatAmount(expense),
                formatNetAmount(income.subtract(expense)),
                suspLevel, timeRange
            });
            sortKeys.add(income.add(expense));
            tmpIntimate.add(naturalParty && rel != null && rel.getIntimateTransactionCount() > 0);
            tmpKeys.add(key);
            tmpRels.add(rel);
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < tmpRows.size(); i++) order.add(i);
        order.sort((x, y) -> sortKeys.get(y).compareTo(sortKeys.get(x)));
        for (int i : order) {
            rows.add(tmpRows.get(i));
            intimateFlags.add(tmpIntimate.get(i));
            rowPartyKeys.add(tmpKeys.get(i));
            rowRelationships.add(tmpRels.get(i));
        }
    }

    /**
     * 子类视图的行：直接遍历分类出口里该子类的对手方切片（PartyStat.subCells），
     * 与胶囊的「对手方 N / 笔数 / 转入 / 转出」同一份数据；
     * 关联分析列表里没有该对手方（如空对手方的现金存取）时仍出行，疑似级别按低处理。
     */
    /**
     * 时间性质筛选的行：只取命中性质（节假日 / 节前三天 / 两者）的现金存取记录，
     * 按对手方聚合转入、转出与笔数。时间性质与现金标记均为分析阶段缓存，界面不重算。
     */
    private void fillCashNatureRows(DateTimeFormatter dateFmt, boolean fLevel, Set<String> selLevels,
                                    List<Object[]> rows, List<Boolean> intimateFlags) {
        Map<String, CashAgg> aggMap = new LinkedHashMap<>();
        for (TransactionCategoryAnalyzer.PeriodRecord pr : categorySummary.periodRecords) {
            if (pr == null || !pr.cash || !matchesCashNature(pr.timeNature)) continue;
            String key = pr.partyKey != null ? pr.partyKey : nameKey(pr.counterparty);
            CashAgg agg = aggMap.get(key);
            if (agg == null) {
                agg = new CashAgg();
                agg.key = key;
                agg.name = pr.counterparty;
                aggMap.put(key, agg);
            }
            BigDecimal amt = pr.amount != null ? pr.amount.abs() : BigDecimal.ZERO;
            if (pr.income) agg.income = agg.income.add(amt);
            else agg.expense = agg.expense.add(amt);
            agg.count++;
            LocalDateTime t = pr.record != null ? pr.record.time : null;
            if (t != null) {
                if (agg.first == null || t.isBefore(agg.first)) agg.first = t;
                if (agg.last == null || t.isAfter(agg.last)) agg.last = t;
            }
        }
        if (aggMap.isEmpty()) return;

        Map<String, Relationship> relByKey = new HashMap<>();
        for (Relationship r : currentRelationships) relByKey.putIfAbsent(nameKey(r.getName()), r);

        List<CashAgg> ordered = new ArrayList<>(aggMap.values());
        ordered.sort((a, b) -> b.gross().compareTo(a.gross()));
        for (CashAgg agg : ordered) {
            Relationship rel = relByKey.get(agg.key);
            String name = agg.name != null && !agg.name.isEmpty()
                    ? agg.name : TransactionCategoryAnalyzer.SUB_MISSING_PARTY;
            boolean family = isFamilyMember(name);
            String suspLevel = rel != null && rel.getSuspicionLevel() != null ? rel.getSuspicionLevel() : "低";
            if (family) suspLevel = "低";
            if (fLevel && !selLevels.contains(suspLevel)) continue;
            String timeRange = "";
            if (agg.first != null && agg.last != null) {
                timeRange = agg.first.format(dateFmt) + " ~ " + agg.last.format(dateFmt);
            }
            rows.add(new Object[]{
                name, TransactionCategoryAnalyzer.SUB_CASH, agg.count,
                formatAmount(agg.income), formatAmount(agg.expense),
                formatNetAmount(agg.income.subtract(agg.expense)),
                suspLevel, timeRange
            });
            intimateFlags.add(false);
            rowPartyKeys.add(agg.key);
            rowRelationships.add(rel);
        }
    }

    private void fillSubScopedRows(String sub, DateTimeFormatter dateFmt, boolean fLevel, Set<String> selLevels,
                                   List<Object[]> rows, List<Boolean> intimateFlags) {
        Map<String, Relationship> relByKey = new HashMap<>();
        for (Relationship r : currentRelationships) relByKey.putIfAbsent(nameKey(r.getName()), r);

        // 该子类下每个对手方的首末交易时间，一次扫描取全
        Map<String, LocalDateTime[]> ranges = new HashMap<>();
        for (TransactionCategoryAnalyzer.PeriodRecord pr : categorySummary.periodRecords) {
            if (pr == null || pr.record == null || pr.record.time == null) continue;
            if (!sub.equals(pr.sub)) continue;
            String k = nameKey(pr.counterparty);
            LocalDateTime[] rg = ranges.get(k);
            if (rg == null) {
                ranges.put(k, new LocalDateTime[]{pr.record.time, pr.record.time});
            } else {
                if (pr.record.time.isBefore(rg[0])) rg[0] = pr.record.time;
                if (pr.record.time.isAfter(rg[1])) rg[1] = pr.record.time;
            }
        }

        List<Object[]> tmpRows = new ArrayList<>();
        List<BigDecimal> sortKeys = new ArrayList<>();
        List<Boolean> tmpIntimate = new ArrayList<>();
        List<String> tmpKeys = new ArrayList<>();
        List<Relationship> tmpRels = new ArrayList<>();
        for (String key : categorySummary.partiesOfSub(sub)) {
            TransactionCategoryAnalyzer.PartyStat party = categorySummary.party(key);
            if (party == null) continue;
            TransactionCategoryAnalyzer.CellStat cell = party.subCells.get(sub);
            if (cell == null || cell.count == 0) continue;
            Relationship rel = relByKey.get(key);
            String name = party.displayName != null && !party.displayName.isEmpty()
                    ? party.displayName
                    : (key.isEmpty() ? TransactionCategoryAnalyzer.SUB_MISSING_PARTY : key);
            boolean family = isFamilyMember(name);
            String suspLevel = rel != null && rel.getSuspicionLevel() != null ? rel.getSuspicionLevel() : "低";
            if (family) suspLevel = "低";
            if (fLevel && !selLevels.contains(suspLevel)) continue;
            String timeRange = "";
            LocalDateTime[] rg = ranges.get(key);
            if (rg != null) timeRange = rg[0].format(dateFmt) + " ~ " + rg[1].format(dateFmt);
            BigDecimal income = cell.income != null ? cell.income : BigDecimal.ZERO;
            BigDecimal expense = cell.expense != null ? cell.expense : BigDecimal.ZERO;
            boolean naturalParty = TransactionCategoryAnalyzer.NATURE_NATURAL.equals(
                    TransactionCategoryAnalyzer.natureOfSub(sub));
            tmpRows.add(new Object[]{
                name, sub, cell.count,
                formatAmount(income), formatAmount(expense),
                formatNetAmount(income.subtract(expense)),
                suspLevel, timeRange
            });
            sortKeys.add(income.add(expense));
            tmpIntimate.add(naturalParty && rel != null && rel.getIntimateTransactionCount() > 0);
            tmpKeys.add(key);
            tmpRels.add(rel);
        }
        // 与全选视图一致：按发生额从大到小
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < tmpRows.size(); i++) order.add(i);
        order.sort((x, y) -> sortKeys.get(y).compareTo(sortKeys.get(x)));
        for (int i : order) {
            rows.add(tmpRows.get(i));
            intimateFlags.add(tmpIntimate.get(i));
            rowPartyKeys.add(tmpKeys.get(i));
            rowRelationships.add(tmpRels.get(i));
        }
    }

    private Set<String> selectedSuspicionLevels() {
        Set<String> sel = new HashSet<>();
        if (suspicionLevelCheckBoxes == null) return sel;
        for (JCheckBox cb : suspicionLevelCheckBoxes) if (cb.isSelected()) sel.add(cb.getText());
        return sel;
    }

    private List<Relationship> filterRelationshipData() {
        if (currentRelationships == null || currentRelationships.isEmpty()) return new ArrayList<>();
        Set<String> selLevels = new HashSet<>(); for (JCheckBox cb : suspicionLevelCheckBoxes) if (cb.isSelected()) selLevels.add(cb.getText());
        boolean fLevel = !selLevels.isEmpty() && selLevels.size() < suspicionLevelCheckBoxes.length;
        boolean fMajor = majorFilter != null;
        boolean fSub = subTypeFilter != null;
        if (!fMajor && !fSub && !fLevel) return new ArrayList<>(currentRelationships);
        // 大类/子类范围直接取分析层落库的对手方集合，明细行数与概览条的对手方数逐一对齐；
        // 无逐笔流水（集合为空）时退回按展示类型过滤
        Set<String> scopeParties = null;
        if (categorySummary != null) {
            if (fSub) scopeParties = categorySummary.partiesOfSub(subTypeFilter);
            else if (fMajor) scopeParties = categorySummary.partiesOfMajor(majorFilter);
            if (scopeParties != null && scopeParties.isEmpty()) scopeParties = null;
        }
        List<Relationship> filtered = new ArrayList<>();
        for (Relationship r : currentRelationships) {
            boolean family = isFamilyMember(r.getName());
            String type = displayTypeOf(r);
            // 家庭往来留在资金往来大类，不再单列跳过
            // 缺失/内部户已归入「待核实」，筛选该类时要能看到
            if (scopeParties != null) {
                if (!scopeParties.contains(nameKey(r.getName()))) continue;
            } else if (fMajor && !majorFilter.equals(TransactionCategoryAnalyzer.majorOf(type))) {
                continue;
            } else if (fSub && !subTypeFilter.equals(type)) {
                continue;
            }
            if (fLevel) {
                String rl = r.getSuspicionLevel();
                if (family) rl = "低";
                if (rl == null) rl = "低";
                if (!selLevels.contains(rl)) continue;
            }
            filtered.add(r);
        }
        return filtered;
    }

    private void filterRelationshipTable() { populateRelationshipTable(); }
    private void resetRelationshipFilter() {
        resetRelationshipFilterSilent();
        populateRelationshipTable();
    }

    private void resetRelationshipFilterSilent() {
        if (suspicionLevelCheckBoxes != null) for (JCheckBox cb : suspicionLevelCheckBoxes) cb.setSelected(false);
    }

    private void setupRelationshipTableSorting() {
        TableRowSorter<DefaultTableModel> sorter = new TableRowSorter<>(relationshipTableModel);
        sorter.setComparator(2, (a, b) -> Integer.compare(parseIntSafe(a), parseIntSafe(b)));
        sorter.setComparator(3, (a, b) -> Double.compare(parseAmountString(String.valueOf(a)), parseAmountString(String.valueOf(b))));
        sorter.setComparator(4, (a, b) -> Double.compare(parseAmountString(String.valueOf(a)), parseAmountString(String.valueOf(b))));
        sorter.setComparator(5, (a, b) -> Double.compare(parseAmountString(String.valueOf(a)), parseAmountString(String.valueOf(b))));
        sorter.setComparator(6, (a, b) -> Integer.compare(suspicionRank(String.valueOf(a)), suspicionRank(String.valueOf(b))));
        relationshipTable.setRowSorter(sorter);
    }

    /** 本页签净流入专用：正数不带「+」，负数保留「-」；不改动其他页签的带号格式 */
    private static String formatNetAmount(BigDecimal v) {
        BigDecimal val = v != null ? v : BigDecimal.ZERO;
        if (val.signum() < 0) return "-" + formatAmount(val.negate());
        return formatAmount(val);
    }

    private static int suspicionRank(String s) {
        if ("高".equals(s)) return 3;
        if ("中".equals(s)) return 2;
        if ("低".equals(s)) return 1;
        return 0;
    }

    private static String fmtInt(int n) {
        return String.format("%,d", n);
    }

    private static double parseAmountString(String str) {
        if (str == null || str.isEmpty()) return 0;
        String s = str.replace("¥", "").replace(",", "").trim();
        try {
            if (s.contains("亿")) return Double.parseDouble(s.replace("亿", "").trim()) * 100000000;
            if (s.contains("万")) return Double.parseDouble(s.replace("万", "").trim()) * 10000;
            if (s.contains("元")) return Double.parseDouble(s.replace("元", "").trim());
            return Double.parseDouble(s);
        } catch (NumberFormatException e) { return 0; }
    }

    private static int parseIntSafe(Object obj) {
        if (obj instanceof Integer) return (Integer) obj;
        try { return Integer.parseInt(String.valueOf(obj)); } catch (NumberFormatException e) { return 0; }
    }
}
