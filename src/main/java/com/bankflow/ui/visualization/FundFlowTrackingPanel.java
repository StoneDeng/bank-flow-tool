package com.bankflow.ui.visualization;

import com.bankflow.analysis.FundFlowAnalyzer;
import com.bankflow.analysis.FundFlowAnalyzer.FundPath;
import com.bankflow.ui.UIConstants;
import com.bankflow.ui.theme.DialogStyle;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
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
import java.util.function.Consumer;

import static com.bankflow.ui.theme.Colors.toHex;
import static com.bankflow.ui.visualization.TabUIHelper.*;

/**
 * 资金流向追踪面板
 * 职责：资金链路展示、筛选、详情弹窗、定位到汇总流水
 */
public class FundFlowTrackingPanel extends JPanel {

    private static final java.util.regex.Pattern PRODUCT_CODE_PATTERN = java.util.regex.Pattern.compile("[A-Za-z0-9]{4,}");

    private JPanel fundFlowStatsPanel;
    private JTable fundFlowTable;
    private DefaultTableModel fundFlowTableModel;
    private List<FundPath> currentFundPaths;
    private List<FundPath> filteredFundPaths;
    private JCheckBox[] riskLevelCheckBoxesFundFlow;
    private String currentTargetPerson;

    /** KPI 卡点击筛选：链路特征维度（NONE=全部 / 循环或回流 / 有断链），与风险等级复选框叠加生效 */
    private enum StatFilter { NONE, CIRCULAR_OR_BACKFLOW, BROKEN }
    private StatFilter statFilter = StatFilter.NONE;
    private final Map<StatFilter, JPanel> statCardPanels = new EnumMap<>(StatFilter.class);
    private final Map<StatFilter, Color> statCardColors = new EnumMap<>(StatFilter.class);

    private Consumer<FundFlowAnalyzer.Transaction> locateCallback;
    /** 嵌入其它卡片时去掉页面级内边距与灰底，避免嵌套出现双层边框 */
    private final boolean embedded;

    public FundFlowTrackingPanel() {
        this(false);
    }

    public FundFlowTrackingPanel(boolean embedded) {
        this.embedded = embedded;
        setLayout(new BorderLayout());
        setOpaque(false);
        add(createFundFlowTrackingPanel(), BorderLayout.CENTER);
    }

    public void setLocateCallback(Consumer<FundFlowAnalyzer.Transaction> callback) {
        this.locateCallback = callback;
    }

    public void update(List<FundPath> fundPaths, String targetPerson) {
        this.currentFundPaths = fundPaths;
        this.currentTargetPerson = targetPerson;
        updateFundFlowStats(fundPaths);
        populateFundFlowTable();
        setupFundFlowTableSorting();
    }

    public void clearAll() {
        currentFundPaths = null;
        filteredFundPaths = null;
        currentTargetPerson = null;
        statFilter = StatFilter.NONE;
        statCardPanels.clear();
        statCardColors.clear();
        if (fundFlowTableModel != null) fundFlowTableModel.setRowCount(0);
        if (fundFlowStatsPanel != null) { fundFlowStatsPanel.removeAll(); fundFlowStatsPanel.revalidate(); fundFlowStatsPanel.repaint(); }
    }

    // ==================== 以下为原文搬出的代码 ====================

    private JPanel createFundFlowTrackingPanel() {
        JPanel panel = createPagePanel();
        if (embedded) {
            panel.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));
            panel.setBackground(PAGE_BG);
        }
        // 嵌入企业「资金爆发」时不再显示统计卡与风险筛选：事件区间已限定范围，整块让位给链路明细
        if (!embedded) {
            JPanel topPanel = new JPanel(new BorderLayout(8, 8));
            topPanel.setBackground(PAGE_BG);
            fundFlowStatsPanel = createStatCardsPanel(3);
            topPanel.add(fundFlowStatsPanel, BorderLayout.NORTH);

            JPanel filterC = new JPanel(new BorderLayout()); filterC.setOpaque(false);

            // 风险等级筛选（现代浅灰分组卡片）
            JPanel rlF = createFilterGroup("风险等级筛选", new FlowLayout(FlowLayout.LEFT, 12, 0));
            JPanel rlContent = (JPanel) rlF.getClientProperty("filterContent");
            String[] rls = {"高", "中", "低"};
            riskLevelCheckBoxesFundFlow = new JCheckBox[rls.length];
            // 默认全选，显示全部风险等级（高/中/低）；筛选器叠加 KPI 卡筛选
            for (int i = 0; i < rls.length; i++) { riskLevelCheckBoxesFundFlow[i] = new JCheckBox(rls[i]); riskLevelCheckBoxesFundFlow[i].setSelected(true); riskLevelCheckBoxesFundFlow[i].setFont(SMALL_FONT); riskLevelCheckBoxesFundFlow[i].addActionListener(e -> filterFundFlowTable()); rlContent.add(riskLevelCheckBoxesFundFlow[i]); }
            JButton sa = com.bankflow.ui.theme.UIComponents.textButton("全选"); sa.setFont(SMALL_FONT); sa.addActionListener(e -> { for (JCheckBox cb : riskLevelCheckBoxesFundFlow) cb.setSelected(true); populateFundFlowTable(); }); rlContent.add(sa);
            JButton da = com.bankflow.ui.theme.UIComponents.textButton("全不选"); da.setFont(SMALL_FONT); da.addActionListener(e -> { for (JCheckBox cb : riskLevelCheckBoxesFundFlow) cb.setSelected(false); populateFundFlowTable(); }); rlContent.add(da);
            filterC.add(rlF, BorderLayout.NORTH);
            topPanel.add(filterC, BorderLayout.CENTER);
            panel.add(topPanel, BorderLayout.NORTH);
        }

        String[] cols = embedded
                ? new String[]{"资金链", "上游金额", "下游金额", "时间跨度", "断链提示"}
                : new String[]{"资金链", "上游金额", "下游金额", "时间跨度", "风险等级", "断链提示"};
        fundFlowTableModel = new DefaultTableModel(cols, 0) { @Override public boolean isCellEditable(int r, int c) { return false; } };
        fundFlowTable = new JTable(fundFlowTableModel);
        fundFlowTable.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        styleDataTable(fundFlowTable);
        if (embedded) {
            fundFlowTable.getColumnModel().getColumn(0).setPreferredWidth(500);
            fundFlowTable.getColumnModel().getColumn(1).setPreferredWidth(100);
            fundFlowTable.getColumnModel().getColumn(2).setPreferredWidth(100);
            fundFlowTable.getColumnModel().getColumn(3).setPreferredWidth(170);
            fundFlowTable.getColumnModel().getColumn(4).setPreferredWidth(300);
        } else {
            fundFlowTable.getColumnModel().getColumn(0).setPreferredWidth(400); fundFlowTable.getColumnModel().getColumn(1).setPreferredWidth(100);
            fundFlowTable.getColumnModel().getColumn(2).setPreferredWidth(100); fundFlowTable.getColumnModel().getColumn(3).setPreferredWidth(190);
            fundFlowTable.getColumnModel().getColumn(4).setPreferredWidth(80);
            fundFlowTable.getColumnModel().getColumn(5).setPreferredWidth(280);
        }
        fundFlowTable.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) { if (e.getClickCount() == 2) { int row = fundFlowTable.getSelectedRow(); if (row >= 0) showFundFlowDetail(fundFlowTable.convertRowIndexToModel(row)); } }
            public void mouseEntered(java.awt.event.MouseEvent e) { fundFlowTable.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)); }
            public void mouseExited(java.awt.event.MouseEvent e) { fundFlowTable.setCursor(Cursor.getDefaultCursor()); }
        });
        // 渲染器只初始化一次（性能：避免每次 populate 都新建匿名类）
        fundFlowTable.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                // 取当前行风险等级（有 TableRowSorter 时必须查 model 值）。
                // 嵌入式（资金爆发）没有「风险等级」列，model.findColumn 找不到时返回 -1，
                // 不能用 table.getColumn(名称)：JTable.getColumn 找不到会直接抛 IllegalArgumentException。
                int riskColModel = fundFlowTableModel.findColumn("风险等级");
                String risk = null;
                if (riskColModel >= 0) risk = (String) table.getModel().getValueAt(table.convertRowIndexToModel(row), riskColModel);
                TabUIHelper.applyRiskRowStyle(this, risk, isSelected);
                String colName = table.getColumnName(column);
                // 特定列覆盖颜色/加粗
                if ("风险等级".equals(colName)) { String r = (String) value; if ("高".equals(r)) { setForeground(DANGER_COLOR); setFont(UIConstants.TABLE_BOLD_FONT); } else if ("中".equals(r)) { setForeground(WARNING_COLOR); } else { setForeground(SUCCESS_COLOR); } }
                else if ("断链提示".equals(colName)) { String tip = (String) value; if (tip != null && !tip.trim().isEmpty()) { setForeground(DANGER_COLOR); setFont(UIConstants.TABLE_BODY_FONT); } }
                setBorder(BorderFactory.createEmptyBorder(5, 12, 5, 12)); return this;
            }
        });
        JScrollPane sc = com.bankflow.ui.theme.UIComponents.cardTable(fundFlowTable);
        panel.add(sc, BorderLayout.CENTER); return panel;
    }

    /**
     * 刷新 KPI 卡片：3 张卡对应链路特征维度（全部 / 循环或回流 / 有断链）。
     * 数值在这同一次遍历中数出，与明细共用一份数据；点击卡片只切换过滤，不重算。
     * 风险等级筛选保持不变，与卡片筛选叠加生效。
     */
    private void updateFundFlowStats(List<FundPath> fundPaths) {
        if (fundFlowStatsPanel == null) return;
        statFilter = StatFilter.NONE;
        statCardPanels.clear();
        statCardColors.clear();
        fundFlowStatsPanel.removeAll();
        int total = fundPaths != null ? fundPaths.size() : 0, circOrBack = 0, broken = 0, upNeed = 0, downNeed = 0;
        if (fundPaths != null) for (FundPath p : fundPaths) {
            if (p.isCircular() || p.isSuspectedBackflow()) circOrBack++;
            boolean up = p.getUpstreamTerminationReason() != null && !p.getUpstreamTerminationReason().trim().isEmpty();
            boolean down = p.getDownstreamTerminationReason() != null && !p.getDownstreamTerminationReason().trim().isEmpty();
            if (up) upNeed++;
            if (down) downNeed++;
            if (up || down) broken++;
        }
        fundFlowStatsPanel.add(buildStatCard(StatFilter.NONE, "缝合链路", total + " 条", PRIMARY_COLOR,
                "全部链路 · 点击取消特征筛选"));
        fundFlowStatsPanel.add(buildStatCard(StatFilter.CIRCULAR_OR_BACKFLOW, "循环/回流", circOrBack + " 条", DANGER_COLOR,
                "资金回流到起始账号（循环）或路径中间节点（疑似回流） · 点击仅看此类"));
        fundFlowStatsPanel.add(buildStatCard(StatFilter.BROKEN, "断链提示", broken + " 条", INFO_COLOR,
                "上游 " + upNeed + " 条 / 下游 " + downNeed + " 条断链 · 点击仅看此类"));
        fundFlowStatsPanel.revalidate(); fundFlowStatsPanel.repaint();
    }

    /** 创建可点击的 KPI 卡片：点击 = 单选过滤该特征，再点同一张（或点「缝合链路」）回到全部 */
    private JPanel buildStatCard(StatFilter filter, String title, String value, Color color, String tooltip) {
        JPanel card = createAnomalyStatCard(title, value, color);
        card.setToolTipText(tooltip);
        styleStatCard(card, filter != StatFilter.NONE && statFilter == filter, color);
        card.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                applyStatFilter(statFilter == filter ? StatFilter.NONE : filter);
            }
        });
        statCardPanels.put(filter, card);
        statCardColors.put(filter, color);
        return card;
    }

    /** 切换特征过滤：仅更新卡片描边与明细，不重新统计数值 */
    private void applyStatFilter(StatFilter filter) {
        statFilter = filter;
        for (Map.Entry<StatFilter, JPanel> entry : statCardPanels.entrySet()) {
            styleStatCard(entry.getValue(), entry.getKey() != StatFilter.NONE && entry.getKey() == filter,
                    statCardColors.get(entry.getKey()));
        }
        populateFundFlowTable();
    }

    /** 卡片可点击化：手型光标 + 激活态主题色描边（与异常交易检测 KPI 卡一致） */
    private void styleStatCard(JPanel card, boolean active, Color color) {
        card.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        javax.swing.border.Border inner = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 3, 0, 0, color),
                BorderFactory.createEmptyBorder(6, UIConstants.SPACING_MD, 6, UIConstants.SPACING_MD));
        Color outline = active ? color : BORDER_LIGHT;
        card.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(outline, UIConstants.RADIUS_MD), inner));
    }

    private void populateFundFlowTable() {
        fundFlowTableModel.setRowCount(0); filteredFundPaths = new ArrayList<>();
        if (currentFundPaths == null || currentFundPaths.isEmpty()) return;
        List<FundPath> timeSorted = new ArrayList<>(currentFundPaths);
        timeSorted.sort(Comparator.comparing(FundFlowTrackingPanel::firstStepTime,
                Comparator.nullsLast(Comparator.naturalOrder())));
        Set<String> selRisks = new HashSet<>(); if (riskLevelCheckBoxesFundFlow != null) for (JCheckBox cb : riskLevelCheckBoxesFundFlow) if (cb.isSelected()) selRisks.add(cb.getText());
        // 先收集所有行数据到 List<Object[]>，最后一次性 setDataVector（性能：避免 N 次 fireTableRowsInserted）
        List<Object[]> rows = new ArrayList<>();
        for (FundPath path : timeSorted) {
            String rl = "低"; if (path.getRiskLevel() != null) { switch (path.getRiskLevel()) { case CRITICAL: case HIGH: rl = "高"; break; case MEDIUM: rl = "中"; break; case LOW: rl = "低"; break; } }
            if (!selRisks.isEmpty() && !selRisks.contains(rl)) continue;
            // KPI 卡特征筛选（与风险等级复选框叠加）
            if (statFilter == StatFilter.CIRCULAR_OR_BACKFLOW && !(path.isCircular() || path.isSuspectedBackflow())) continue;
            if (statFilter == StatFilter.BROKEN) {
                boolean up = path.getUpstreamTerminationReason() != null && !path.getUpstreamTerminationReason().trim().isEmpty();
                boolean down = path.getDownstreamTerminationReason() != null && !path.getDownstreamTerminationReason().trim().isEmpty();
                if (!up && !down) continue;
            }
            filteredFundPaths.add(path);
            if (embedded) {
                rows.add(new Object[]{generateChainText(path), formatAmount(path.getAnchorAmount()),
                        formatAmount(path.getOutflowAmount()), generateTimeSpan(path), generateBreakTip(path)});
            } else {
                rows.add(new Object[]{generateChainText(path), formatAmount(path.getAnchorAmount()),
                        formatAmount(path.getOutflowAmount()), generateTimeSpan(path), rl, generateBreakTip(path)});
            }
        }
        // 批量填充（只触发 1 次 fireTableDataChanged 事件）
        @SuppressWarnings({"unchecked", "rawtypes"})
        java.util.Vector dataVector = fundFlowTableModel.getDataVector();
        dataVector.clear();
        for (Object[] row : rows) dataVector.add(new Vector(java.util.Arrays.asList(row)));
        fundFlowTableModel.fireTableDataChanged();
    }

    private static LocalDateTime firstStepTime(FundPath path) {
        if (path == null || path.getSteps() == null) return null;
        LocalDateTime min = null;
        for (FundFlowAnalyzer.Transaction t : path.getSteps()) {
            if (t.time == null) continue;
            if (min == null || t.time.isBefore(min)) min = t.time;
        }
        return min;
    }

    private String generateChainText(FundPath path) {
        List<FundFlowAnalyzer.Transaction> steps = path.getSteps();
        if (steps == null || steps.isEmpty()) return "";
        String target = path.getTargetPerson() != null && !path.getTargetPerson().trim().isEmpty()
                ? path.getTargetPerson().trim()
                : (currentTargetPerson != null ? currentTargetPerson : "");
        if (path.isPooled()) {
            String src = path.getPooledSourceDesc() != null && !path.getPooledSourceDesc().trim().isEmpty()
                    ? path.getPooledSourceDesc().trim() : "多笔进账";
            String dst = path.getPooledTargetDesc() != null && !path.getPooledTargetDesc().trim().isEmpty()
                    ? path.getPooledTargetDesc().trim() : "未知去向";
            String hub = target.isEmpty() ? "分析主体" : target;
            return src + " → " + highlightTarget(hub, target) + " → " + dst;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < steps.size(); i++) {
            FundFlowAnalyzer.Transaction t = steps.get(i);
            boolean income = "进".equals(t.debitCredit);
            String from = shortenNodeName(nodeName(income ? t.counterparty : t.name, t));
            String to = shortenNodeName(nodeName(income ? t.name : t.counterparty, t));
            if (i == 0) {
                sb.append(highlightTarget(from, target));
            }
            if (from.equals(to)) {
                sb.append(" → ").append(highlightTarget(to, target)).append("(本主体跨卡)");
            } else {
                sb.append(" → ").append(highlightTarget(to, target));
            }
        }
        return sb.toString();
    }

    private String nodeName(String rawName, FundFlowAnalyzer.Transaction t) {
        if (rawName == null || rawName.trim().isEmpty() || "-".equals(rawName.trim())) {
            String summary = (t.tradeType != null && !t.tradeType.trim().isEmpty()) ? t.tradeType.trim() : "";
            return summary.isEmpty() ? "未知" : summary;
        }
        return rawName;
    }

    private String shortenNodeName(String name) {
        if (name == null || name.trim().isEmpty()) return "未知";
        String trimmed = name.trim();
        if (trimmed.contains("暂收结算款项") || trimmed.contains("产品实时申购") || trimmed.contains("产品实时赎回")) {
            String code = extractProductCode(trimmed);
            return code.isEmpty() ? "理财平台" : "理财(" + code + ")";
        }
        return trimmed;
    }

    private String highlightTarget(String name, String target) {
        if (target != null && !target.isEmpty() && target.equals(name.trim())) {
            return "【" + name.trim() + "】";
        }
        return name.trim();
    }

    private String generateTimeSpan(FundPath path) {
        List<FundFlowAnalyzer.Transaction> steps = path.getSteps();
        if (steps == null || steps.isEmpty()) return "";
        LocalDateTime start = steps.get(0).time;
        LocalDateTime end = steps.get(steps.size() - 1).time;
        DateTimeFormatter f = DateTimeFormatter.ofPattern("yyyy-MM-dd");
        if (start == null && end == null) return "";
        if (start == null) return "~~ " + end.format(f);
        if (end == null) return start.format(f) + " ~";
        return start.format(f) + " ~ " + end.format(f);
    }

    private String generateBreakTip(FundPath path) {
        String up = path.getUpstreamTerminationReason();
        String down = path.getDownstreamTerminationReason();
        StringBuilder tip = new StringBuilder();
        if (up != null && !up.isEmpty()) tip.append("上游断链：").append(up);
        if (down != null && !down.isEmpty()) {
            if (tip.length() > 0) tip.append("；");
            tip.append("下游断链：").append(down);
        }
        return tip.toString();
    }

    private void filterFundFlowTable() { populateFundFlowTable(); }

    private void resetFundFlowFilterSilent() {
        if (riskLevelCheckBoxesFundFlow != null) for (JCheckBox cb : riskLevelCheckBoxesFundFlow) cb.setSelected(true);
    }

    private void showFundFlowDetail(int rowIndex) {
        if (filteredFundPaths == null || filteredFundPaths.isEmpty() || rowIndex < 0 || rowIndex >= filteredFundPaths.size()) return;
        FundPath path = filteredFundPaths.get(rowIndex);
        List<FundFlowAnalyzer.Transaction> steps = path.getSteps();
        StringBuilder html = new StringBuilder("<html><head><style>");
        html.append("body { font-size: 11px; padding: 8px; font-family: ").append(CHINESE_FONT.getName()).append("; }");
        html.append(".section { border-bottom: 1px solid ").append(toHex(UIConstants.HTML_DIVIDER)).append("; padding: 6px 0; margin-bottom: 6px; }");
        html.append(".label { color: ").append(toHex(UIConstants.HTML_LABEL_FG)).append("; } .value { color: ").append(toHex(UIConstants.HTML_VALUE_FG)).append("; } .amount { color: ").append(toHex(UIConstants.TAG_ORANGE_FG)).append("; font-weight: bold; }");
        html.append("</style></head><body>");
        html.append("<div class='section'>资金流向概览</div><table cellpadding='2'>");
        String linkType;
        if (path.isPooled()) {
            linkType = "汇聚链路（资金池归集）";
        } else if (path.isStitched()) {
            linkType = "缝合链路（枢纽视图）";
        } else {
            linkType = escapeHtml(path.getDirection() != null ? path.getDirection() : "未知");
        }
        html.append("<tr><td class='label'>链路类型：</td><td class='value'>").append(linkType).append("</td></tr>");
        html.append("<tr><td class='label'>链路长度：</td><td class='value'>").append(path.getSteps().size()).append(" 步</td></tr>");
        html.append("<tr><td class='label'>是否循环：</td><td class='value'>").append(path.isCircular() ? "<span style='color:" + toHex(UIConstants.FLOW_LOOP_FG) + "'>是（资金回流到起始账号）</span>" : "否").append("</td></tr>");
        if (path.isSuspectedBackflow()) { html.append("<tr><td class='label'>疑似回流：</td><td class='value'><span style='color:" + toHex(UIConstants.FLOW_BACKFLOW_FG) + "'>是（资金回流到路径中间节点）</span></td></tr>"); }
        String rd = path.getRiskLevel() != null ? path.getRiskLevel().getDescription() : "低风险";
        html.append("<tr><td class='label'>风险等级：</td><td class='value'>").append(escapeHtml(rd)).append("</td></tr>");
        if (path.isStitched()) {
            html.append("<tr><td class='label'>上游金额：</td><td class='value'><span style='color:" + toHex(UIConstants.SUCCESS_COLOR) + "'>+").append(formatAmount(path.getAnchorAmount())).append("</span>（进入分析主体）</td></tr>");
            html.append("<tr><td class='label'>下游金额：</td><td class='value'><span style='color:" + toHex(UIConstants.DANGER_COLOR) + "'>-").append(formatAmount(path.getOutflowAmount())).append("</span>（分析主体转出）</td></tr>");
        }
        BigDecimal totalAmt = BigDecimal.ZERO;
        for (FundFlowAnalyzer.Transaction s : path.getSteps()) totalAmt = totalAmt.add(s.amount != null ? s.amount.abs() : BigDecimal.ZERO);
        html.append("<tr><td class='label'>流转金额：</td><td class='value'>").append(formatAmount(totalAmt)).append("</td></tr></table>");
        if (!path.getRiskReasons().isEmpty()) { html.append("<div style='background:" + toHex(UIConstants.TAG_ORANGE_BG) + ";border:1px solid " + toHex(UIConstants.FLOW_RISK_BORDER) + ";border-radius:4px;padding:6px;margin:6px 0'><b style='color:" + toHex(UIConstants.TAG_ORANGE_FG) + "'>风险原因</b>"); for (String r : path.getRiskReasons()) html.append("<div>\u2022 ").append(escapeHtml(r)).append("</div>"); html.append("</div>"); }
        if (path.isStitched()) {
            String up = path.getUpstreamTerminationReason();
            String down = path.getDownstreamTerminationReason();
            if ((up != null && !up.isEmpty()) || (down != null && !down.isEmpty())) {
                html.append("<div style='background:" + toHex(UIConstants.FLOW_BREAK_BG) + ";border:1px solid " + toHex(UIConstants.FLOW_BREAK_BORDER) + ";border-radius:4px;padding:6px;margin:6px 0'><b style='color:" + toHex(UIConstants.DANGER_COLOR) + "'>断链提示</b>");
                if (up != null && !up.isEmpty()) html.append("<div>\u2022 上游断链：").append(escapeHtml(up)).append("</div>");
                if (down != null && !down.isEmpty()) html.append("<div>\u2022 下游断链：").append(escapeHtml(down)).append("</div>");
                html.append("</div>");
            }
        }
        html.append("</body></html>");
        JEditorPane summaryPane = new JEditorPane("text/html", html.toString());
        summaryPane.setEditable(false);
        summaryPane.setBorder(null);
        summaryPane.setBackground(CARD_BG);

        // 详细信息表：每行一步，双击可在汇总流水中定位
        DateTimeFormatter dtf = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        String[] columns = {"步骤", "付款方 → 收款方", "金额", "时间", "摘要"};
        Object[][] rows = new Object[steps.size()][columns.length];
        for (int i = 0; i < steps.size(); i++) {
            FundFlowAnalyzer.Transaction s = steps.get(i);
            boolean income = "进".equals(s.debitCredit);
            String fromName = shortenNodeName(nodeName(income ? s.counterparty : s.name, s));
            String toName = shortenNodeName(nodeName(income ? s.name : s.counterparty, s));
            String crossCard = fromName.equals(toName) ? "（本主体跨卡）" : "";
            StringBuilder note = new StringBuilder();
            if (s.isMerged && s.mergedCount > 0) note.append("合并 ").append(s.mergedCount).append(" 笔");
            if (s.isPreviousAccountTransition && s.previousTransitionNewAccount != null) {
                if (note.length() > 0) note.append(" · ");
                note.append("账号变更 → ").append(s.previousTransitionNewAccount.trim());
            }
            rows[i][0] = String.valueOf(i + 1);
            rows[i][1] = fromName + " → " + toName + crossCard;
            rows[i][2] = formatAmount(s.amount);
            rows[i][3] = s.time != null ? s.time.format(dtf) : "未知";
            rows[i][4] = note.length() > 0 ? note.toString() : (s.summary != null ? s.summary : "");
        }
        DefaultTableModel model = new DefaultTableModel(rows, columns) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        JTable table = new JTable(model);
        styleDataTable(table);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        table.getColumnModel().getColumn(0).setPreferredWidth(40);
        table.getColumnModel().getColumn(1).setPreferredWidth(240);
        table.getColumnModel().getColumn(2).setPreferredWidth(90);
        table.getColumnModel().getColumn(3).setPreferredWidth(130);
        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && locateCallback != null) {
                    int row = table.convertRowIndexToModel(table.rowAtPoint(e.getPoint()));
                    if (row >= 0 && row < steps.size()) {
                        locateCallback.accept(steps.get(row));
                    }
                }
            }
        });
        JScrollPane tableScroll = new JScrollPane(table);
        tableScroll.setBorder(BorderFactory.createLineBorder(UIConstants.BORDER_LIGHT));
        tableScroll.getViewport().setBackground(CARD_BG);
        tableScroll.getVerticalScrollBar().setUnitIncrement(16);

        JPanel detailWrap = new JPanel(new BorderLayout(0, 6));
        detailWrap.setBackground(CARD_BG);
        detailWrap.setBorder(new EmptyBorder(6, 12, 8, 12));
        JLabel detailTitle = new JLabel("详细信息 · 双击某一步可在汇总流水中定位");
        detailTitle.setFont(SUBTITLE_FONT);
        detailTitle.setForeground(TEXT_PRIMARY);
        detailWrap.add(detailTitle, BorderLayout.NORTH);
        detailWrap.add(tableScroll, BorderLayout.CENTER);

        JPanel contentPanel = new JPanel(new BorderLayout());
        contentPanel.setBackground(CARD_BG);
        contentPanel.add(summaryPane, BorderLayout.NORTH);
        contentPanel.add(detailWrap, BorderLayout.CENTER);
        contentPanel.setPreferredSize(new Dimension(640, 540));
        
        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
        buttonPanel.setBackground(Color.WHITE);
        JComboBox<String> stepCombo = new JComboBox<>();
        stepCombo.setFont(LABEL_FONT);
        for (int i = 0; i < steps.size(); i++) {
            FundFlowAnalyzer.Transaction s = steps.get(i);
            boolean income = "进".equals(s.debitCredit);
            String payer = shortenNodeName(income ? s.counterparty : s.name);
            String label = (i+1) + ". " + payer + " " + formatAmount(s.amount) + " " + (s.time != null ? s.time.format(DateTimeFormatter.ofPattern("MM-dd HH:mm")) : "");
            stepCombo.addItem(label);
        }
        JButton jumpBtn = new JButton("在汇总流水中定位");
        jumpBtn.setFont(LABEL_FONT);
        final List<FundFlowAnalyzer.Transaction> finalSteps = steps;
        jumpBtn.addActionListener(e -> {
            int sel = stepCombo.getSelectedIndex();
            if (sel < 0 || sel >= finalSteps.size()) return;
            FundFlowAnalyzer.Transaction target = finalSteps.get(sel);
            if (locateCallback != null) {
                locateCallback.accept(target);
            }
        });
        buttonPanel.add(new JLabel("选择步骤："));
        buttonPanel.add(stepCombo);
        buttonPanel.add(jumpBtn);
        
        showHtmlDetailDialogWithButton(SwingUtilities.getWindowAncestor(this), "资金流向详情", contentPanel, buttonPanel, new Dimension(650, 640));
    }

    private static void showHtmlDetailDialogWithButton(Window owner, String title, JComponent content, JPanel buttonPanel, Dimension size) {
        JScrollPane sp = new JScrollPane(content);
        sp.setPreferredSize(size);
        sp.getVerticalScrollBar().setUnitIncrement(16);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(UIConstants.PAGE_BG);
        root.add(sp, BorderLayout.CENTER);
        root.add(buttonPanel, BorderLayout.SOUTH);

        // 统一弹窗风格：MODELESS 详情
        DialogStyle.detail(owner, title)
                .centerOnOwner(true)
                .customSize(size.width, size.width, size.height, size.height)
                .content(root)
                .open();
    }

    private void setupFundFlowTableSorting() {
        TableRowSorter<DefaultTableModel> sorter = new TableRowSorter<>(fundFlowTableModel);
        sorter.setComparator(1, (a, b) -> Double.compare(parseAmountString(String.valueOf(a)), parseAmountString(String.valueOf(b))));
        sorter.setComparator(2, (a, b) -> Double.compare(parseAmountString(String.valueOf(a)), parseAmountString(String.valueOf(b))));
        fundFlowTable.setRowSorter(sorter);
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

    private static String extractProductCode(String summary) {
        if (summary == null || summary.isEmpty()) return "";
        java.util.regex.Matcher m = PRODUCT_CODE_PATTERN.matcher(summary);
        String longest = "";
        while (m.find()) {
            String token = m.group();
            if (!token.matches(".*\\d.*")) continue;
            if (token.length() > longest.length()) longest = token;
        }
        return longest;
    }
}
