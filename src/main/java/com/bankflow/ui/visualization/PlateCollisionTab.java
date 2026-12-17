package com.bankflow.ui.visualization;

import com.bankflow.analysis.PlateCollisionAnalyzer;
import com.bankflow.ui.UIConstants;
import com.bankflow.ui.util.TableFiller;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;

import static com.bankflow.ui.visualization.TabUIHelper.*;

/**
 * 车牌碰撞子页签（关系与碰撞 → 车牌碰撞）。
 * <p>新建原因：地址碰撞只解决"同地址"，车牌是另一维度（同车/同牌），无法用地址页签承载；
 * 本页签复用 {@link AddressCollisionTab} 的布局（上下 JSplitPane + 汇总表 + 碰撞表）、
 * {@code UIComponents.sectionHeader} 分区标题、{@code UIConstants} 字体/颜色令牌与 {@code TableFiller} 灌表，
 * 不新增任何视觉样式。
 * <p>上半区：当前分析主体名下、三个来源的车牌记录
 * （车辆登记 + 同车违章 + 机动车违章信息），按来源实际有值的字段动态出列；
 * 下半区：同一车牌关联两个及以上人员的碰撞结果。
 */
public class PlateCollisionTab extends JPanel {

    private DefaultTableModel summaryTableModel;
    private JTable summaryTable;

    private DefaultTableModel collisionTableModel;
    private JTable collisionTable;

    private JLabel summaryTitleLabel;
    private JLabel collisionTitleLabel;

    private List<PlateCollisionAnalyzer.PlateEntry> allEntries = new ArrayList<>();
    private List<PlateCollisionAnalyzer.PlateCollisionResult> collisionResults = new ArrayList<>();
    /** 按当前主体过滤后的碰撞结果（与表格行一一对应，双击时按下标取） */
    private List<PlateCollisionAnalyzer.PlateCollisionResult> visibleCollisionResults = new ArrayList<>();

    /** 当前分析主体：上表按「当事人/所有人」过滤，下碰撞表按「关联人员」过滤 */
    private String subjectName;

    private Consumer<String> navigateCallback;

    private static final String COL_PLATE = "车牌号";
    private static final String COL_PLATE_TYPE = "号牌种类";
    private static final String COL_REGISTER_DATE = "登记日期";
    private static final String COL_VIOLATION_TIME = "违法时间";
    private static final String COL_LOCATION = "违法地址";
    private static final String COL_ORG = "处理机关";
    private static final String COL_CODE = "违法行为";
    private static final String COL_SOURCE = "来源";

    /** 上表当前列集：按数据实际有值的字段动态组织，避免出现整列全空 */
    private List<String> summaryColumns = new ArrayList<>(
            Arrays.asList(COL_PLATE, COL_SOURCE));

    private static final String[] COLLISION_COLUMNS =
            {"车牌号", "关联人员", "人数", "号牌种类", "来源", "违法次数", "时间跨度"};

    public PlateCollisionTab() {
        setLayout(new BorderLayout());
        setBackground(PAGE_BG);
        setBorder(BorderFactory.createEmptyBorder(UIConstants.SPACING_SM, 0, 0, 0));
        initUI();
    }

    private void initUI() {
        JSplitPane splitPane = new JSplitPane(JSplitPane.VERTICAL_SPLIT);
        splitPane.setDividerSize(4);
        splitPane.setBorder(null);
        splitPane.setBackground(PAGE_BG);
        splitPane.setResizeWeight(0.75);

        // ===== 上半区：车牌关联明细 =====
        JPanel summaryArea = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        summaryArea.setBackground(PAGE_BG);
        summaryArea.setBorder(new EmptyBorder(8, 8, 8, 8));

        JComponent summaryTitle = com.bankflow.ui.theme.UIComponents.sectionHeader("车牌关联明细");
        summaryTitle.setOpaque(false);
        summaryTitleLabel = titleLabelOf(summaryTitle);
        summaryArea.add(summaryTitle, BorderLayout.NORTH);

        summaryTableModel = new DefaultTableModel(summaryColumns.toArray(new String[0]), 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        summaryTable = new JTable(summaryTableModel);
        summaryTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        summaryTable.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        styleDataTable(summaryTable);
        applySummaryColumnWidths();
        applySummaryRowRenderer();

        JScrollPane summaryScroll = new JScrollPane(summaryTable);
        summaryScroll.setBorder(null);
        summaryScroll.getViewport().setBackground(PAGE_BG);
        summaryArea.add(summaryScroll, BorderLayout.CENTER);

        // ===== 下半区：车牌碰撞结果 =====
        JPanel collisionArea = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        collisionArea.setBackground(PAGE_BG);
        collisionArea.setBorder(new EmptyBorder(8, 8, 8, 8));

        JComponent collisionTitle = com.bankflow.ui.theme.UIComponents.sectionHeader("车牌碰撞结果（同一车牌关联多人）");
        collisionTitle.setOpaque(false);
        collisionTitleLabel = titleLabelOf(collisionTitle);
        collisionArea.add(collisionTitle, BorderLayout.NORTH);

        collisionTableModel = new DefaultTableModel(COLLISION_COLUMNS, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        collisionTable = new JTable(collisionTableModel);
        collisionTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        collisionTable.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        styleDataTable(collisionTable);
        collisionTable.getColumnModel().getColumn(0).setPreferredWidth(110);
        collisionTable.getColumnModel().getColumn(1).setPreferredWidth(200);
        collisionTable.getColumnModel().getColumn(2).setPreferredWidth(56);
        collisionTable.getColumnModel().getColumn(3).setPreferredWidth(110);
        collisionTable.getColumnModel().getColumn(4).setPreferredWidth(150);
        collisionTable.getColumnModel().getColumn(5).setPreferredWidth(80);
        collisionTable.getColumnModel().getColumn(6).setPreferredWidth(190);

        // 人数列高亮（>=3 人标红）
        collisionTable.getColumnModel().getColumn(2).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                setBorder(new EmptyBorder(0, 12, 0, 12));
                setHorizontalAlignment(SwingConstants.LEFT);
                if (!isSelected) {
                    try {
                        int count = Integer.parseInt(String.valueOf(value));
                        if (count >= 3) {
                            c.setForeground(DANGER_COLOR);
                            c.setFont(UIConstants.TABLE_BOLD_FONT);
                        } else {
                            c.setForeground(TEXT_PRIMARY);
                        }
                    } catch (Exception e) {
                        c.setForeground(TEXT_PRIMARY);
                    }
                }
                return c;
            }
        });

        // 双击跳转到关联人
        collisionTable.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2 && navigateCallback != null) {
                    int row = collisionTable.getSelectedRow();
                    if (row >= 0 && row < visibleCollisionResults.size()) {
                        PlateCollisionAnalyzer.PlateCollisionResult result = visibleCollisionResults.get(row);
                        if (!result.personNames.isEmpty()) {
                            navigateCallback.accept(result.personNames.iterator().next());
                        }
                    }
                }
            }
        });

        JScrollPane collisionScroll = new JScrollPane(collisionTable);
        collisionScroll.setBorder(null);
        collisionScroll.getViewport().setBackground(PAGE_BG);
        collisionArea.add(collisionScroll, BorderLayout.CENTER);

        splitPane.setTopComponent(summaryArea);
        splitPane.setBottomComponent(collisionArea);
        add(splitPane, BorderLayout.CENTER);

        updateTitles(0, 0);
    }

    public void setNavigateCallback(Consumer<String> callback) {
        this.navigateCallback = callback;
    }

    /** 设置车牌碰撞数据（碰撞结果 + 全量明细） */
    public void setPlateCollisionData(List<PlateCollisionAnalyzer.PlateCollisionResult> collisions,
                                      List<PlateCollisionAnalyzer.PlateEntry> entries) {
        this.collisionResults = collisions != null ? collisions : new ArrayList<>();
        this.allEntries = entries != null ? entries : new ArrayList<>();
        fillSummaryTable();
        fillCollisionTable();
    }

    /** 当前分析主体：上表只保留当事人/所有人为该主体的记录，碰撞表只保留包含该主体的车牌 */
    public void setSubjectName(String subjectName) {
        this.subjectName = subjectName;
        fillSummaryTable();
        fillCollisionTable();
    }

    /** 上表明细是否属于当前分析主体；未设置主体时展示全部 */
    private boolean isCurrentSubject(PlateCollisionAnalyzer.PlateEntry entry) {
        if (subjectName == null || subjectName.trim().isEmpty()) return true;
        return normalizeName(entry.personName).equals(normalizeName(subjectName));
    }

    /**
     * 上半部分：展示当前分析主体名下、三个来源（车辆登记/同车违章/机动车违章信息）的车牌明细。
     * 列按当前数据实际有值的字段动态组织，缺失字段不出列，避免整列全空。
     */
    private void fillSummaryTable() {
        List<PlateCollisionAnalyzer.PlateEntry> visibleEntries = new ArrayList<>();
        for (PlateCollisionAnalyzer.PlateEntry entry : allEntries) {
            if (isCurrentSubject(entry)) visibleEntries.add(entry);
        }

        List<String> columns = buildSummaryColumns(visibleEntries);
        applySummaryColumns(columns);

        List<Object[]> rows = new ArrayList<>(visibleEntries.size());
        for (PlateCollisionAnalyzer.PlateEntry entry : visibleEntries) {
            Object[] row = new Object[columns.size()];
            for (int i = 0; i < columns.size(); i++) {
                row[i] = summaryValue(entry, columns.get(i));
            }
            rows.add(row);
        }
        TableFiller.fill(summaryTableModel, rows, null);
        updateTitles(rows.size(), visibleCollisionResults.size());
    }

    /** 依据实际数据生成列集：基础列固定，其余列只有存在非空值时才加入 */
    private List<String> buildSummaryColumns(List<PlateCollisionAnalyzer.PlateEntry> entries) {
        List<String> columns = new ArrayList<>();
        columns.add(COL_PLATE);
        if (hasAnyValue(entries, COL_PLATE_TYPE)) columns.add(COL_PLATE_TYPE);
        if (hasAnyValue(entries, COL_REGISTER_DATE)) columns.add(COL_REGISTER_DATE);
        if (hasAnyValue(entries, COL_VIOLATION_TIME)) columns.add(COL_VIOLATION_TIME);
        if (hasAnyValue(entries, COL_LOCATION)) columns.add(COL_LOCATION);
        if (hasAnyValue(entries, COL_ORG)) columns.add(COL_ORG);
        if (hasAnyValue(entries, COL_CODE)) columns.add(COL_CODE);
        columns.add(COL_SOURCE);
        return columns;
    }

    private boolean hasAnyValue(List<PlateCollisionAnalyzer.PlateEntry> entries, String column) {
        for (PlateCollisionAnalyzer.PlateEntry entry : entries) {
            Object value = summaryValue(entry, column);
            if (value != null && !String.valueOf(value).trim().isEmpty()) return true;
        }
        return false;
    }

    private Object summaryValue(PlateCollisionAnalyzer.PlateEntry entry, String column) {
        switch (column) {
            case COL_PLATE: return safe(entry.plateNumber);
            case COL_PLATE_TYPE: return safe(entry.plateType);
            case COL_REGISTER_DATE: return safe(entry.registerDate);
            case COL_VIOLATION_TIME: return safe(entry.eventTime);
            case COL_LOCATION: return safe(entry.location);
            case COL_ORG: return safe(entry.processOrg);
            case COL_CODE: return safe(entry.violationCode);
            case COL_SOURCE: return safe(entry.source);
            default: return "";
        }
    }

    /** 列集变化时重建表头（保留 JTable 实例与既有样式） */
    private void applySummaryColumns(List<String> columns) {
        if (columns.equals(summaryColumns)) return;
        summaryColumns = new ArrayList<>(columns);
        summaryTableModel.setRowCount(0);
        summaryTableModel.setColumnIdentifiers(columns.toArray(new String[0]));
        applySummaryColumnWidths();
        applySummaryRowRenderer();
    }

    /** 来源为「公安部机动车」的行标蓝，配色沿用地址碰撞页签的高亮（PRIMARY_LIGHT / PRIMARY_ACTIVE） */
    private void applySummaryRowRenderer() {
        if (summaryTable == null) return;
        DefaultTableCellRenderer renderer = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                           boolean hasFocus, int row, int column) {
                Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                int modelRow = table.convertRowIndexToModel(row);
                int sourceColumn = summaryColumns.indexOf(COL_SOURCE);
                Object source = sourceColumn >= 0 ? summaryTableModel.getValueAt(modelRow, sourceColumn) : null;
                boolean vehicleRow = source != null && String.valueOf(source).contains("公安部机动车");
                if (!isSelected) {
                    if (vehicleRow) {
                        c.setBackground(UIConstants.PRIMARY_LIGHT);
                        c.setForeground(UIConstants.PRIMARY_ACTIVE);
                    } else {
                        c.setBackground(CARD_BG);
                        c.setForeground(TEXT_PRIMARY);
                    }
                }
                return c;
            }
        };
        for (int i = 0; i < summaryTable.getColumnModel().getColumnCount(); i++) {
            summaryTable.getColumnModel().getColumn(i).setCellRenderer(renderer);
        }
    }

    /** 列宽按列名固定，动态加列后仍保持一致观感 */
    private void applySummaryColumnWidths() {
        if (summaryTable == null) return;
        for (int i = 0; i < summaryColumns.size() && i < summaryTable.getColumnModel().getColumnCount(); i++) {
            summaryTable.getColumnModel().getColumn(i).setPreferredWidth(widthOf(summaryColumns.get(i)));
        }
    }

    private static int widthOf(String column) {
        switch (column) {
            case COL_PLATE: return 110;
            case COL_PLATE_TYPE: return 110;
            case COL_REGISTER_DATE: return 140;
            case COL_VIOLATION_TIME: return 150;
            case COL_LOCATION: return 240;
            case COL_ORG: return 210;
            case COL_CODE: return 90;
            case COL_SOURCE: return 110;
            default: return 120;
        }
    }

    private void fillCollisionTable() {
        visibleCollisionResults = filterBySubject(collisionResults);
        List<Object[]> rows = new ArrayList<>(visibleCollisionResults.size());
        for (PlateCollisionAnalyzer.PlateCollisionResult result : visibleCollisionResults) {
            rows.add(new Object[]{
                    safe(result.displayPlate),
                    String.join("、", result.personNames),
                    result.personNames.size(),
                    String.join("、", result.plateTypes),
                    String.join("、", result.sources),
                    result.violationCount,
                    result.timeSpan.isEmpty() ? "-" : result.timeSpan
            });
        }
        TableFiller.fill(collisionTableModel, rows, null);
        updateTitles(summaryTableModel.getRowCount(), visibleCollisionResults.size());
    }

    /** 只保留包含当前主体的碰撞结果；未设置主体时展示全部 */
    private List<PlateCollisionAnalyzer.PlateCollisionResult> filterBySubject(
            List<PlateCollisionAnalyzer.PlateCollisionResult> results) {
        if (results == null || results.isEmpty()) return new ArrayList<>();
        if (subjectName == null || subjectName.trim().isEmpty()) return new ArrayList<>(results);
        String key = normalizeName(subjectName);
        List<PlateCollisionAnalyzer.PlateCollisionResult> filtered = new ArrayList<>();
        for (PlateCollisionAnalyzer.PlateCollisionResult result : results) {
            for (String name : result.personNames) {
                if (normalizeName(name).equals(key)) {
                    filtered.add(result);
                    break;
                }
            }
        }
        return filtered;
    }

    private static String normalizeName(String name) {
        return name == null ? "" : name.replaceAll("[\\s\\u00a0\\u3000\\u200B\\u200C\\u200D\\uFEFF]", "");
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    /** 把统计数字并进分区标题，避免顶部再占一整行 */
    private void updateTitles(int entryCount, int collisionCount) {
        if (summaryTitleLabel != null) {
            summaryTitleLabel.setText("车牌关联明细（" + entryCount + " 条）");
        }
        if (collisionTitleLabel != null) {
            collisionTitleLabel.setText("车牌碰撞结果（同一车牌关联多人）· "
                    + (collisionCount > 0 ? collisionCount + " 个" : "无"));
        }
    }

    /** 取 sectionHeader 里的标题 JLabel（左侧竖线是空文本 JLabel，跳过） */
    private static JLabel titleLabelOf(JComponent header) {
        for (Component c : header.getComponents()) {
            if (c instanceof JLabel) {
                String text = ((JLabel) c).getText();
                if (text != null && !text.isEmpty()) {
                    return (JLabel) c;
                }
            }
        }
        return null;
    }

    public void clearAll() {
        allEntries.clear();
        collisionResults.clear();
        visibleCollisionResults.clear();
        summaryTableModel.setRowCount(0);
        collisionTableModel.setRowCount(0);
        updateTitles(0, 0);
    }
}
