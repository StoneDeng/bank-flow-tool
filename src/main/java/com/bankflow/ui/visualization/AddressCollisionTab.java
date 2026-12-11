package com.bankflow.ui.visualization;

import com.bankflow.analysis.AddressAnalyzer;
import com.bankflow.model.PropertyRecord;
import com.bankflow.ui.UIConstants;
import com.bankflow.ui.util.TableFiller;
import com.bankflow.util.TimingLogger;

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
 * 地址碰撞分析子页签（关系与碰撞 → 地址碰撞 / 地址聚集）
 * 同一套碰撞算法，按主体类型切换文案与过滤：
 * 人员主体显示「地址碰撞」（列名：关联人员 / 人数），企业主体显示「地址聚集」（列名：涉及主体 / 主体数）。
 * 上半区：目标主体地址信息汇总（房产坐落 + 各源声明地址，统一表格）
 * 下半区：地址碰撞结果（不同人共用同一地址）
 */
public class AddressCollisionTab extends JPanel {

    // 地址信息汇总表
    private DefaultTableModel addressTableModel;
    private JTable addressTable;

    // 碰撞结果表
    private DefaultTableModel collisionTableModel;
    private JTable collisionTable;

    // 两个分区标题（用于把条数/碰撞数并进标题，省掉顶部多余的摘要行）
    private JLabel addressTitleLabel;
    private JLabel collisionTitleLabel;

    // 数据
    private List<AddressAnalyzer.AddressCollisionResult> collisionResults = new ArrayList<>();
    /** 按当前主体过滤后的碰撞结果（与表格行一一对应，双击时按下标取） */
    private List<AddressAnalyzer.AddressCollisionResult> visibleCollisionResults = new ArrayList<>();

    /** 当前主体类型：false=人员（地址碰撞），true=企业（地址聚集） */
    private boolean organization;
    /** 当前分析主体名称，用于按主体过滤碰撞结果 */
    private String subjectName;

    // 回调
    private Consumer<String> navigateCallback;

    /** 碰撞结果列名：人员 / 企业两种口径 */
    private static final String[] PERSON_COLLISION_COLUMNS = {"共用地址", "关联人员", "人数", "地址类型", "来源"};
    private static final String[] ORG_COLLISION_COLUMNS = {"共用地址", "涉及主体", "主体数", "地址类型", "来源"};

    public AddressCollisionTab() {
        setLayout(new BorderLayout());
        setBackground(PAGE_BG);
        // 与其他页签统一：上8px/左右0/下0
        setBorder(BorderFactory.createEmptyBorder(UIConstants.SPACING_SM, 0, 0, 0));
        initUI();
    }

    private void initUI() {
        // JSplitPane 上下分割
        JSplitPane splitPane = new JSplitPane(JSplitPane.VERTICAL_SPLIT);
        splitPane.setDividerSize(4);
        splitPane.setBorder(null);
        splitPane.setBackground(PAGE_BG);
        splitPane.setResizeWeight(0.75);  // 上半区（地址信息汇总）占75%，下半区（碰撞结果）占25%

        // ===== 上半区：地址信息汇总（统一表格） =====
        JPanel addressArea = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        addressArea.setBackground(PAGE_BG);
        addressArea.setBorder(new EmptyBorder(8, 8, 8, 8));

        JComponent addressTitle = com.bankflow.ui.theme.UIComponents.sectionHeader("地址信息汇总");
        addressTitle.setOpaque(false);
        addressTitleLabel = titleLabelOf(addressTitle);
        addressArea.add(addressTitle, BorderLayout.NORTH);

        String[] addrColumns = {"地址类型", "地址内容", "来源", "附加信息"};
        addressTableModel = new DefaultTableModel(addrColumns, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        addressTable = new JTable(addressTableModel);
        addressTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        addressTable.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        styleDataTable(addressTable);
        addressTable.getColumnModel().getColumn(0).setPreferredWidth(90);
        addressTable.getColumnModel().getColumn(1).setPreferredWidth(280);
        addressTable.getColumnModel().getColumn(2).setPreferredWidth(80);
        addressTable.getColumnModel().getColumn(3).setPreferredWidth(150);

        // 房产坐落整行用浅蓝色背景区分
        DefaultTableCellRenderer addressRowRenderer = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                setBorder(new EmptyBorder(0, 12, 0, 12));
                if (!isSelected) {
                    String type = String.valueOf(table.getValueAt(row, 0));
                    if ("房产坐落".equals(type)) {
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
        for (int i = 0; i < addressTable.getColumnCount(); i++) {
            addressTable.getColumnModel().getColumn(i).setCellRenderer(addressRowRenderer);
        }

        JScrollPane addressScroll = new JScrollPane(addressTable);
        addressScroll.setBorder(null);
        addressScroll.getViewport().setBackground(PAGE_BG);
        addressArea.add(addressScroll, BorderLayout.CENTER);

        // ===== 下半区：地址碰撞结果 =====
        JPanel collisionArea = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        collisionArea.setBackground(PAGE_BG);
        collisionArea.setBorder(new EmptyBorder(8, 8, 8, 8));

        JComponent collisionTitle = com.bankflow.ui.theme.UIComponents.sectionHeader("地址碰撞结果（不同人共用同一地址）");
        collisionTitle.setOpaque(false);
        collisionTitleLabel = titleLabelOf(collisionTitle);
        collisionArea.add(collisionTitle, BorderLayout.NORTH);

        String[] collisionColumns = PERSON_COLLISION_COLUMNS;
        collisionTableModel = new DefaultTableModel(collisionColumns, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        collisionTable = new JTable(collisionTableModel);
        collisionTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        collisionTable.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        styleDataTable(collisionTable);
        collisionTable.getColumnModel().getColumn(0).setPreferredWidth(200);
        collisionTable.getColumnModel().getColumn(1).setPreferredWidth(150);
        collisionTable.getColumnModel().getColumn(2).setPreferredWidth(56);
        collisionTable.getColumnModel().getColumn(3).setPreferredWidth(120);
        collisionTable.getColumnModel().getColumn(4).setPreferredWidth(150);

        // 人数列高亮（>=3人标红）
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
                        AddressAnalyzer.AddressCollisionResult result = visibleCollisionResults.get(row);
                        String firstName = result.personNames.iterator().next();
                        navigateCallback.accept(firstName);
                    }
                }
            }
        });

        JScrollPane collisionScroll = new JScrollPane(collisionTable);
        collisionScroll.setBorder(null);
        collisionScroll.getViewport().setBackground(PAGE_BG);
        collisionArea.add(collisionScroll, BorderLayout.CENTER);

        splitPane.setTopComponent(addressArea);
        splitPane.setBottomComponent(collisionArea);
        add(splitPane, BorderLayout.CENTER);

        updateTitles(0, 0);
    }

    public void setNavigateCallback(Consumer<String> callback) {
        this.navigateCallback = callback;
    }

    /**
     * 设置地址碰撞分析数据
     * @param collisions 碰撞结果
     * @param properties 目标人员的房产记录（自然资源部）
     * @param addresses 目标人员的各源地址条目
     */
    public void setAddressCollisionData(List<AddressAnalyzer.AddressCollisionResult> collisions,
                                         List<PropertyRecord> properties,
                                         List<AddressAnalyzer.AddressEntry> addresses) {
        this.collisionResults = collisions != null ? collisions : new ArrayList<>();

        TimingLogger.start("address.prepare");
        // 合并房产和各源地址到统一表格：先组装行数据
        List<Object[]> addressRows = new ArrayList<>();
        if (properties != null) {
            for (PropertyRecord p : properties) {
                StringBuilder extra = new StringBuilder();
                if (p.getArea() != null) extra.append("面积: ").append(p.getArea().toPlainString()).append("m²");
                if (p.getPurpose() != null && !p.getPurpose().isEmpty()) {
                    if (extra.length() > 0) extra.append("; ");
                    extra.append("用途: ").append(p.getPurpose());
                }
                if (p.getStatus() != null && !p.getStatus().isEmpty()) {
                    if (extra.length() > 0) extra.append("; ");
                    extra.append("状态: ").append(p.getStatus());
                }
                addressRows.add(new Object[]{
                        "房产坐落",
                        p.getLocation(),
                        "自然资源部",
                        extra.toString()
                });
            }
        }
        if (addresses != null) {
            for (AddressAnalyzer.AddressEntry entry : addresses) {
                addressRows.add(new Object[]{
                        entry.addressType,
                        entry.originalAddress,
                        entry.source,
                        ""
                });
            }
        }

        TimingLogger.stop("address.prepare");

        TimingLogger.start("address.fill");
        // 两个表格都灌完后才算「灌入结束」
        int[] pendingTables = {2};
        Runnable onTableFilled = () -> {
            if (--pendingTables[0] == 0) {
                TimingLogger.stop("address.fill");
                // 首次绘制近似打点：紧随其后的 EDT 任务通常已过一轮重绘
                TimingLogger.start("address.firstPaint");
                SwingUtilities.invokeLater(() -> TimingLogger.stop("address.firstPaint"));
            }
        };
        TableFiller.fill(addressTableModel, addressRows, onTableFilled);
        fillCollisionTable(onTableFilled);

        // 更新分区标题（条数并进标题，不再单独占一行；取组装行数，分片时也不受影响）
        updateTitles(addressRows.size(), visibleCollisionResults.size());
    }

    /**
     * 切换主体类型：人员主体 → 地址碰撞；企业主体 → 地址聚集。
     * 只切文案与过滤，不改碰撞算法与结果结构。
     */
    public void setSubjectType(boolean organization) {
        this.organization = organization;
        updateCollisionHeaders();
        fillCollisionTable(null);
        updateTitles(addressTableModel.getRowCount(), visibleCollisionResults.size());
    }

    /** 当前分析主体名称：碰撞结果只保留包含该主体的行 */
    public void setSubjectName(String subjectName) {
        this.subjectName = subjectName;
        fillCollisionTable(null);
        updateTitles(addressTableModel.getRowCount(), visibleCollisionResults.size());
    }

    /** 碰撞表列名随主体类型切换（直接改表头，保留列宽与渲染器） */
    private void updateCollisionHeaders() {
        if (collisionTable == null || collisionTable.getColumnModel().getColumnCount() < 3) return;
        String[] columns = organization ? ORG_COLLISION_COLUMNS : PERSON_COLLISION_COLUMNS;
        for (int i = 0; i < collisionTable.getColumnModel().getColumnCount() && i < columns.length; i++) {
            collisionTable.getColumnModel().getColumn(i).setHeaderValue(columns[i]);
        }
        collisionTable.getTableHeader().repaint();
    }

    /** 按当前主体过滤碰撞结果并灌入表格 */
    private void fillCollisionTable(Runnable onFilled) {
        visibleCollisionResults = filterBySubject(collisionResults);
        List<Object[]> collisionRows = new ArrayList<>(visibleCollisionResults.size());
        for (AddressAnalyzer.AddressCollisionResult result : visibleCollisionResults) {
            String persons = String.join("、", result.personNames);
            String types = String.join("、", result.addressTypes);
            String sources = String.join("、", result.sources);
            collisionRows.add(new Object[]{
                    result.displayAddress,
                    persons,
                    result.personNames.size(),
                    types,
                    sources
            });
        }
        TableFiller.fill(collisionTableModel, collisionRows, onFilled);
        updateTitles(addressTableModel.getRowCount(), visibleCollisionResults.size());
    }

    /** 只保留包含当前主体的碰撞结果；未设置主体时展示全部 */
    private List<AddressAnalyzer.AddressCollisionResult> filterBySubject(
            List<AddressAnalyzer.AddressCollisionResult> results) {
        if (results == null || results.isEmpty()) return new ArrayList<>();
        if (subjectName == null || subjectName.trim().isEmpty()) return new ArrayList<>(results);
        String key = normalizeName(subjectName);
        List<AddressAnalyzer.AddressCollisionResult> filtered = new ArrayList<>();
        for (AddressAnalyzer.AddressCollisionResult result : results) {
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

    /** 把统计数字并进两个分区标题，避免顶部再占一整行 */
    private void updateTitles(int addrCount, int collisionCount) {
        if (addressTitleLabel != null) {
            addressTitleLabel.setText("地址信息汇总（" + addrCount + " 条）");
        }
        if (collisionTitleLabel != null) {
            String title = organization
                    ? "地址聚集结果（多个主体登记在同一地址）"
                    : "地址碰撞结果（不同人共用同一地址）";
            collisionTitleLabel.setText(title + "· "
                    + (collisionCount > 0 ? collisionCount + " 处" : "无"));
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
        collisionResults.clear();
        visibleCollisionResults.clear();
        addressTableModel.setRowCount(0);
        collisionTableModel.setRowCount(0);
        updateTitles(0, 0);
    }
}
