package com.bankflow.ui.visualization;

import com.bankflow.analysis.RelationshipAnalyzer.Relationship;
import com.bankflow.ui.UIConstants;
import com.bankflow.ui.theme.RoundedLineBorder;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.function.BiConsumer;

import static com.bankflow.ui.visualization.TabUIHelper.*;

/**
 * 关联账号分析面板
 * 职责：关联人交易统计展示、筛选、详情弹窗
 */
public class RelationshipAnalysisPanel extends JPanel {

    /** 8 种交易类型与对应卡片主题色（顺序即卡片展示顺序） */
    private static final String[] REL_TYPES = {"工资收入", "金融理财", "贷款还款", "生活缴费", "日常消费", "医疗教育", "第三方支付", "其他交易"};
    private static final Color[] REL_TYPE_COLORS = {
            SUCCESS_COLOR, UIConstants.TAG_PURPLE_FG, WARNING_COLOR, INFO_COLOR,
            UIConstants.RELATION_ORANGE, UIConstants.RELATION_PINK, UIConstants.RELATION_TEAL, TEXT_SECONDARY};

    /** KPI 卡点击筛选：null = 全部，否则为 REL_TYPES 之一 */
    private String typeFilter;
    private final Map<String, JPanel> typeCardPanels = new LinkedHashMap<>();
    private final Map<String, Color> typeCardColors = new LinkedHashMap<>();

    private JPanel relationshipStatsPanel;
    private JCheckBox[] suspicionLevelCheckBoxes;
    private JTable relationshipTable;
    private DefaultTableModel relationshipTableModel;
    private List<Relationship> currentRelationships;
    private String currentRelationshipTargetPerson;
    private Map<String, String> familyMemberMap = new LinkedHashMap<>();
    /** 双击穿透回调：(目标人员, 对手方姓名) → 打开汇总流水并按双方筛选 */
    private BiConsumer<String, String> penetrateCallback;

    public RelationshipAnalysisPanel() {
        setLayout(new BorderLayout());
        add(createRelationshipAnalysisPanel(), BorderLayout.CENTER);
    }

    public void setPenetrateCallback(BiConsumer<String, String> callback) {
        this.penetrateCallback = callback;
    }

    public void setFamilyMemberMap(Map<String, String> map) {
        this.familyMemberMap = (map != null) ? new LinkedHashMap<>(map) : new LinkedHashMap<>();
    }

    public void update(List<Relationship> relationships, String targetPerson) {
        this.currentRelationships = relationships;
        this.currentRelationshipTargetPerson = targetPerson;
        updateRelationshipStats(relationships);
        populateRelationshipTable();
        setupRelationshipTableSorting();
    }

    public void clearAll() {
        currentRelationships = null;
        currentRelationshipTargetPerson = null;
        typeFilter = null;
        typeCardPanels.clear();
        typeCardColors.clear();
        if (relationshipTableModel != null) relationshipTableModel.setRowCount(0);
        if (relationshipStatsPanel != null) { relationshipStatsPanel.removeAll(); relationshipStatsPanel.revalidate(); relationshipStatsPanel.repaint(); }
    }

    private String getFamilyRelation(String name) {
        if (name == null || name.isEmpty()) return null;
        return familyMemberMap.get(name.trim());
    }

    private boolean isFamilyMember(String name) {
        return getFamilyRelation(name) != null;
    }

    // ==================== 以下为原文搬出的代码 ====================

    private JPanel createRelationshipAnalysisPanel() {
        JPanel panel = createPagePanel();

        relationshipStatsPanel = createStatCardsPanel(8);
        panel.add(relationshipStatsPanel, BorderLayout.NORTH);

        JPanel centerPanel = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        centerPanel.setOpaque(false);

        // 可疑度筛选（交易类型筛选已改为顶部 KPI 卡片点击）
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
        centerPanel.add(suspicionFilter, BorderLayout.NORTH);

        // 表格
        JPanel tablePanel = createTableCardPanel();

        String[] cols = {"对手方姓名", "交易类型", "交易笔数", "交易金额", "净流入", "可疑度", "时间范围", "亲密标记"};
        relationshipTableModel = new DefaultTableModel(cols, 0) { @Override public boolean isCellEditable(int r, int c) { return false; } };
        relationshipTable = new JTable(relationshipTableModel);
        relationshipTable.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        styleDataTable(relationshipTable);
        relationshipTable.getColumnModel().getColumn(0).setPreferredWidth(100);
        relationshipTable.getColumnModel().getColumn(1).setPreferredWidth(100);
        relationshipTable.getColumnModel().getColumn(2).setPreferredWidth(70);
        relationshipTable.getColumnModel().getColumn(3).setPreferredWidth(100);
        relationshipTable.getColumnModel().getColumn(4).setPreferredWidth(100);
        relationshipTable.getColumnModel().getColumn(5).setPreferredWidth(60);
        relationshipTable.getColumnModel().getColumn(6).setPreferredWidth(170);
        relationshipTable.getColumnModel().getColumn(7).setPreferredWidth(90);

        relationshipTable.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) {
                    int row = relationshipTable.getSelectedRow();
                    if (row < 0) return;
                    int modelRow = relationshipTable.convertRowIndexToModel(row);
                    List<Relationship> filtered = filterRelationshipData();
                    if (modelRow < 0 || modelRow >= filtered.size()) return;
                    Relationship rel = filtered.get(modelRow);
                    if (penetrateCallback != null && rel.getName() != null && !rel.getName().isEmpty()) {
                        penetrateCallback.accept(currentRelationshipTargetPerson, rel.getName());
                    }
                }
            }
            public void mouseEntered(java.awt.event.MouseEvent e) { relationshipTable.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)); }
            public void mouseExited(java.awt.event.MouseEvent e) { relationshipTable.setCursor(Cursor.getDefaultCursor()); }
        });

        // 右键菜单：查看详情（原双击打开的关联人详情弹窗移到这里）
        JPopupMenu relationshipPopup = new JPopupMenu();
        JMenuItem detailItem = new JMenuItem("查看详情");
        detailItem.setFont(LABEL_FONT);
        detailItem.addActionListener(ev -> {
            int row = relationshipTable.getSelectedRow();
            if (row >= 0) showRelationshipDetail(relationshipTable.convertRowIndexToModel(row));
        });
        relationshipPopup.add(detailItem);
        relationshipTable.setComponentPopupMenu(relationshipPopup);

        // 渲染器只初始化一次（性能：避免每次 populate 都新建匿名类）
        relationshipTable.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                String susp = (String) table.getValueAt(row, 5);
                TabUIHelper.applyRiskRowStyle(this, susp, isSelected, row);
                // 亲密标记行：粉红底（在 applyRiskRowStyle 斑马纹之上额外覆盖）
                if (!isSelected) {
                    String im = (String) table.getValueAt(row, 7);
                    if (im != null && !im.isEmpty()) setBackground(UIConstants.RELATION_MARK_BG);
                }
                // 特定列覆盖
                if (column == 4) { String nf = (String) value; if (nf != null && nf.contains("-")) setForeground(DANGER_COLOR); else if (nf != null && !"¥0".equals(nf)) setForeground(SUCCESS_COLOR); }
                if (column == 7) { String m = (String) value; if (m != null && !m.isEmpty()) { setForeground(UIConstants.RELATION_PINK); setFont(SMALL_BOLD_FONT); } }
                setBorder(BorderFactory.createEmptyBorder(5, 10, 5, 10)); return this;
            }
        });

        JScrollPane scroll = new JScrollPane(relationshipTable); scroll.setBorder(null); scroll.getViewport().setBackground(Color.WHITE);
        tablePanel.add(scroll, BorderLayout.CENTER);
        centerPanel.add(tablePanel, BorderLayout.CENTER);
        panel.add(centerPanel, BorderLayout.CENTER);
        return panel;
    }

    /**
     * 刷新 KPI 卡片：8 种交易类型，值为该类型关联人的交易金额合计。
     * 金额与人数都在这同一次遍历中数出，与下方明细共用一份数据，口径天然一致。
     * 家庭成员行显示为「家庭往来」，不计入任何类型卡（与点击卡片后明细隐藏家庭行一致）。
     */
    private void updateRelationshipStats(List<Relationship> relationships) {
        typeFilter = null;
        typeCardPanels.clear();
        typeCardColors.clear();
        relationshipStatsPanel.removeAll();

        Map<String, BigDecimal> typeAmounts = new LinkedHashMap<>();
        Map<String, Integer> typeCounts = new LinkedHashMap<>();
        if (relationships != null) {
            for (Relationship r : relationships) {
                if (isFamilyMember(r.getName())) continue; // 家庭往来单列，不进类型卡
                String type = displayTypeOf(r);
                typeAmounts.merge(type, r.getTotalAmount() != null ? r.getTotalAmount() : BigDecimal.ZERO, BigDecimal::add);
                typeCounts.merge(type, 1, Integer::sum);
            }
        }
        for (int i = 0; i < REL_TYPES.length; i++) {
            String type = REL_TYPES[i];
            BigDecimal amount = typeAmounts.getOrDefault(type, BigDecimal.ZERO);
            int count = typeCounts.getOrDefault(type, 0);
            relationshipStatsPanel.add(buildTypeCard(type, formatAmount(amount), REL_TYPE_COLORS[i],
                    count + " 人 · 点击仅看此类"));
        }
        relationshipStatsPanel.revalidate(); relationshipStatsPanel.repaint();
    }

    /** 创建可点击的类型卡：点击 = 单选过滤该类型明细，再点同一张取消 */
    private JPanel buildTypeCard(String type, String value, Color color, String tooltip) {
        JPanel card = createAnomalyStatCard(type, value, color);
        card.setToolTipText(tooltip);
        styleStatCard(card, type.equals(typeFilter), color);
        card.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                applyTypeFilter(type.equals(typeFilter) ? null : type);
            }
        });
        typeCardPanels.put(type, card);
        typeCardColors.put(type, color);
        return card;
    }

    /** 切换类型过滤：仅更新卡片描边与明细，不重新统计数值 */
    private void applyTypeFilter(String type) {
        typeFilter = type;
        for (Map.Entry<String, JPanel> entry : typeCardPanels.entrySet()) {
            styleStatCard(entry.getValue(), entry.getKey().equals(type), typeCardColors.get(entry.getKey()));
        }
        populateRelationshipTable();
    }

    /** 卡片可点击化：手型光标 + 激活态主题色描边（与异常交易检测 KPI 卡一致） */
    private void styleStatCard(JPanel card, boolean active, Color color) {
        card.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        javax.swing.border.Border inner = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 3, 0, 0, color),
                BorderFactory.createEmptyBorder(6, UIConstants.SPACING_MD, 6, UIConstants.SPACING_MD));
        Color outline = active ? color : BORDER_LIGHT;
        card.setBorder(BorderFactory.createCompoundBorder(new RoundedLineBorder(outline, UIConstants.RADIUS_MD), inner));
    }

    /** 关联人的展示类型：空类型归「其他交易」，与筛选/统计共用同一口径 */
    private static String displayTypeOf(Relationship r) {
        String rt = r.getRelationshipType();
        return (rt != null && !rt.isEmpty()) ? rt : "其他交易";
    }

    private void populateRelationshipTable() {
        relationshipTableModel.setRowCount(0);
        if (currentRelationships == null || currentRelationships.isEmpty()) return;
        List<Relationship> filtered = filterRelationshipData();
        DateTimeFormatter monthFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd");
        // 先收集所有行数据到 List<Object[]>，最后一次性填充（性能：避免 N 次 fireTableRowsInserted）
        List<Object[]> rows = new ArrayList<>();
        for (Relationship rel : filtered) {
            String name = rel.getName() != null ? rel.getName() : "";
            String displayType = displayTypeOf(rel);
            String familyRel = getFamilyRelation(name);
            boolean isFamily = familyRel != null;
            if (isFamily) displayType = "家庭往来";
            String suspLevel = rel.getSuspicionLevel() != null ? rel.getSuspicionLevel() : "低";
            if (isFamily) suspLevel = "低";
            String intimateMark = "";
            if (rel.getIntimateTransactionCount() > 0) {
                int ac = rel.getIntimateAmounts() != null ? rel.getIntimateAmounts().size() : 0;
                int rc = rel.getIntimateRemarks() != null ? rel.getIntimateRemarks().size() : 0;
                StringBuilder mk = new StringBuilder("\u2764");
                if (ac > 0) mk.append(" 特殊金额").append(ac).append("笔");
                if (rc > 0) mk.append(" 亲密备注").append(rc).append("笔");
                intimateMark = mk.toString();
            }
            String timeRange = "";
            if (rel.getFirstTransactionTime() != null && rel.getLastTransactionTime() != null) {
                timeRange = rel.getFirstTransactionTime().format(monthFmt) + " ~ " + rel.getLastTransactionTime().format(monthFmt);
            } else if (rel.getFirstTransactionTime() != null) {
                timeRange = rel.getFirstTransactionTime().format(monthFmt) + " ~";
            } else if (rel.getLastTransactionTime() != null) {
                timeRange = "~ " + rel.getLastTransactionTime().format(monthFmt);
            }
            rows.add(new Object[]{
                name, displayType,
                rel.getTransactionCount(), formatAmount(rel.getTotalAmount()), formatAmount(rel.getNetFlow()),
                suspLevel, timeRange, intimateMark
            });
        }
        // 批量填充（只触发 1 次 fireTableDataChanged 事件）
        @SuppressWarnings({"unchecked", "rawtypes"})
        java.util.Vector dataVector = relationshipTableModel.getDataVector();
        dataVector.clear();
        for (Object[] row : rows) dataVector.add(new Vector(java.util.Arrays.asList(row)));
        relationshipTableModel.fireTableDataChanged();
    }

    private List<Relationship> filterRelationshipData() {
        if (currentRelationships == null || currentRelationships.isEmpty()) return new ArrayList<>();
        Set<String> selLevels = new HashSet<>(); for (JCheckBox cb : suspicionLevelCheckBoxes) if (cb.isSelected()) selLevels.add(cb.getText());
        boolean fLevel = !selLevels.isEmpty() && selLevels.size() < suspicionLevelCheckBoxes.length;
        if (typeFilter == null && !fLevel) return new ArrayList<>(currentRelationships);
        List<Relationship> filtered = new ArrayList<>();
        for (Relationship r : currentRelationships) {
            // 类型过滤（KPI 卡单选）：家庭成员显示为「家庭往来」，选中任一类型卡时随之隐藏
            if (typeFilter != null && !isFamilyMember(r.getName())) {
                if (!typeFilter.equals(displayTypeOf(r))) continue;
            } else if (typeFilter != null) {
                continue; // 家庭往来不属于 8 种类型卡
            }
            if (fLevel) {
                String rl = r.getSuspicionLevel();
                if (isFamilyMember(r.getName())) rl = "低";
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

    private void showRelationshipDetail(int rowIndex) {
        if (currentRelationships == null || currentRelationships.isEmpty()) return;
        List<Relationship> filtered = filterRelationshipData();
        if (rowIndex < 0 || rowIndex >= filtered.size()) return;
        Relationship rel = filtered.get(rowIndex);
        String familyRel = getFamilyRelation(rel.getName());
        StringBuilder html = new StringBuilder("<html><head><style>");
        html.append("body { font-family: '").append(CHINESE_FONT.getName()).append("'; font-size: 11px; padding: 8px; }");
        html.append(".section { margin-top: 10px; margin-bottom: 3px; font-weight: bold; font-size: 12px; color: #333; border-bottom: 1px solid #ddd; padding-bottom: 3px; }");
        html.append(".label { color: #666; } .value { color: #333; } .intimate { color: #e91e63; font-weight: bold; }");
        html.append(".intimate-box { background: #fce4ec; border: 1px solid #f48fb1; border-radius: 6px; padding: 6px; margin: 6px 0; }");
        html.append(".high { color: #d32f2f; font-weight: bold; } .medium { color: #f57c00; font-weight: bold; } .low { color: #388e3c; font-weight: bold; }");
        html.append(".family-box { background: #e3f2fd; border: 1px solid #90caf9; border-radius: 6px; padding: 6px; margin: 6px 0; }");
        html.append(".expert { background: #fff8e1; border: 1px solid #ffe082; border-radius: 6px; padding: 6px; margin-top: 6px; }");
        html.append("</style></head><body>");
        html.append("<div class='section'>关联人基本信息</div><table cellpadding='2'>");
        html.append("<tr><td class='label'>对手方姓名：</td><td class='value'>").append(escapeHtml(rel.getName())).append("</td></tr>");
        html.append("<tr><td class='label'>交易类型：</td><td class='value'>").append(familyRel != null ? "家庭往来(" + familyRel + ")" : escapeHtml(rel.getRelationshipType())).append("</td></tr>");
        html.append("<tr><td class='label'>核心类型：</td><td class='value'>").append(escapeHtml(rel.getCoreType())).append("</td></tr>");
        String sc = "高".equals(rel.getSuspicionLevel()) ? "high" : "中".equals(rel.getSuspicionLevel()) ? "medium" : "low";
        html.append("<tr><td class='label'>可疑度：</td><td class='").append(sc).append("'>").append(isFamilyMember(rel.getName()) ? "低(家庭成员)" : escapeHtml(rel.getSuspicionLevel())).append("</td></tr></table>");
        if (familyRel != null) {
            html.append("<div class='family-box'><div style='font-weight:bold;color:#1565c0'>&#x1f468; 家庭成员确认</div>");
            html.append("<div>该关联人为目标人员的 <span style='color:#1565c0;font-weight:bold'>").append(escapeHtml(familyRel)).append("</span></div>");
            html.append("<div>数据来源：外部输入源（国税/征信）</div></div>");
        }
        boolean hasIntimate = rel.getIntimateTransactionCount() > 0;
        if (hasIntimate) {
            html.append("<div class='intimate-box'><div style='font-weight:bold;color:#c2185b'>&#x1f495; 亲密关系信号</div>");
            html.append("<div>发现 <span class='intimate'>").append(rel.getIntimateTransactionCount()).append(" 笔</span> 含特殊金额或亲密备注的交易</div>");
            List<String> details = rel.getIntimateTransactionDetails();
            if (details != null) for (int i = 0; i < details.size(); i++) html.append("<div style='color:#880e4f;margin-top:2px;padding-left:8px'>").append(i+1).append(". ").append(escapeHtml(details.get(i))).append("</div>");
            html.append("</div>");
        }
        html.append("<div class='section'>交易统计</div><table cellpadding='2'>");
        html.append("<tr><td class='label'>交易笔数：</td><td class='value'>").append(rel.getTransactionCount()).append(" 笔</td></tr>");
        html.append("<tr><td class='label'>交易金额：</td><td class='value'>").append(formatAmount(rel.getTotalAmount())).append("</td></tr>");
        html.append("<tr><td class='label'>收入金额：</td><td class='value'>").append(formatAmount(rel.getIncomeAmount())).append("</td></tr>");
        html.append("<tr><td class='label'>支出金额：</td><td class='value'>").append(formatAmount(rel.getExpenseAmount())).append("</td></tr>");
        html.append("<tr><td class='label'>资金流向：</td><td class='value'>").append(escapeHtml(rel.getFlowDirection())).append(" (").append(formatAmount(rel.getNetFlow())).append(")</td></tr></table>");
        DateTimeFormatter tf = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        html.append("<div class='section'>时间范围</div><table cellpadding='2'>");
        if (rel.getFirstTransactionTime() != null) html.append("<tr><td class='label'>首次交易：</td><td class='value'>").append(rel.getFirstTransactionTime().format(tf)).append("</td></tr>");
        if (rel.getLastTransactionTime() != null) html.append("<tr><td class='label'>最近交易：</td><td class='value'>").append(rel.getLastTransactionTime().format(tf)).append("</td></tr>");
        html.append("</table>");
        html.append("<div class='expert'><div style='font-weight:bold;color:#e65100'>办案专家视角分析</div>");
        String susp = rel.getSuspicionLevel();
        if ("高".equals(susp)) { html.append("<div class='high'>&#x1f6a8; 高度可疑</div>建议重点调查该关联人。<br>"); }
        else if ("中".equals(susp)) { html.append("<div class='medium'>&#x26a1; 中等可疑</div>建议进一步核实。<br>"); }
        else { html.append("<div class='low'>&#x2705; 低可疑度</div>该关联关系较为正常。<br>"); }
        if (hasIntimate) html.append("<span class='intimate'>存在亲密关系信号</span><br>");
        html.append("</div></body></html>");
        JEditorPane ep = new JEditorPane("text/html", html.toString());
        showHtmlDetailDialog(SwingUtilities.getWindowAncestor(this), "关联人详情", ep, new Dimension(550, 580));
    }

    private void setupRelationshipTableSorting() {
        TableRowSorter<DefaultTableModel> sorter = new TableRowSorter<>(relationshipTableModel);
        sorter.setComparator(2, (a, b) -> Integer.compare(parseIntSafe(a), parseIntSafe(b)));
        sorter.setComparator(3, (a, b) -> Double.compare(parseAmountString(String.valueOf(a)), parseAmountString(String.valueOf(b))));
        sorter.setComparator(4, (a, b) -> Double.compare(parseAmountString(String.valueOf(a)), parseAmountString(String.valueOf(b))));
        sorter.setComparator(5, (a, b) -> Double.compare(parsePercentString(String.valueOf(a)), parsePercentString(String.valueOf(b))));
        relationshipTable.setRowSorter(sorter);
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

    private static double parsePercentString(String str) {
        if (str == null || str.isEmpty()) return 0;
        String s = str.replace("%", "").trim();
        try { return Double.parseDouble(s); } catch (NumberFormatException e) { return 0; }
    }

    private static int parseIntSafe(Object obj) {
        if (obj instanceof Integer) return (Integer) obj;
        try { return Integer.parseInt(String.valueOf(obj)); } catch (NumberFormatException e) { return 0; }
    }
}
