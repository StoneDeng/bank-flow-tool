package com.bankflow.ui.visualization;

import com.bankflow.analysis.AnomalyDetector;
import com.bankflow.ui.UIConstants;
import com.bankflow.ui.theme.RoundedLineBorder;
import com.bankflow.ui.util.TableFiller;
import com.bankflow.util.TimingLogger;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;

import static com.bankflow.ui.visualization.TabUIHelper.*;

/**
 * 异常交易分析面板
 * 职责：异常交易检测结果的展示、筛选、统计、双击穿透到汇总流水
 */
public class AnomalyAnalysisPanel extends JPanel {

    /** KPI 卡点击筛选：对应 5 个异常类型（现金交易拆为取现/存现） */
    private enum StatFilter { NONE, LARGE_AMOUNT, SPLIT, UNUSUAL_TIME, CASH_WITHDRAW, CASH_DEPOSIT, FREQUENT }
    private StatFilter statFilter = StatFilter.NONE;
    /** 当前展示的 KPI 卡片与其主题色（卡片值来自统计结果，点击只切换过滤，不重算数值） */
    private final Map<StatFilter, JPanel> statCardPanels = new EnumMap<>(StatFilter.class);
    private final Map<StatFilter, Color> statCardColors = new EnumMap<>(StatFilter.class);

    private JPanel anomalyStatsPanel;
    private JCheckBox[] anomalyRiskLevelCheckBoxes;
    private JTable anomalyTable;
    private DefaultTableModel anomalyTableModel;
    private List<AnomalyDetector.AnomalyTransaction> currentAnomalyTransactions;
    private List<String> currentHeaders;

    private Consumer<List<String>> penetrateCallback;

    public AnomalyAnalysisPanel() {
        setLayout(new BorderLayout());
        add(createAnomalyAnalysisPanel(), BorderLayout.CENTER);
    }

    public void setPenetrateCallback(Consumer<List<String>> callback) {
        this.penetrateCallback = callback;
    }

    public void update(List<AnomalyDetector.AnomalyTransaction> transactions, String targetPerson,
                       Map<String, Integer> anomalyTypeCountMap,
                       BigDecimal largeAmountTotal, BigDecimal cashAnomalyTotal, BigDecimal withdrawAnomalyTotal,
                       List<String> headers) {
        this.currentAnomalyTransactions = transactions;
        this.currentHeaders = headers;
        updateAnomalyStats(anomalyTypeCountMap, largeAmountTotal, cashAnomalyTotal, withdrawAnomalyTotal);
        populateAnomalyTable();
        setupAnomalyTableSorting();
    }

    public void clearAll() {
        currentAnomalyTransactions = null;
        currentHeaders = null;
        statFilter = StatFilter.NONE;
        statCardPanels.clear();
        statCardColors.clear();
        if (anomalyTableModel != null) anomalyTableModel.setRowCount(0);
        if (anomalyStatsPanel != null) { anomalyStatsPanel.removeAll(); anomalyStatsPanel.revalidate(); anomalyStatsPanel.repaint(); }
    }

    // ==================== 以下为原文搬出的代码 ====================

    private JPanel createAnomalyAnalysisPanel() {
        JPanel panel = createPagePanel();

        anomalyStatsPanel = createStatCardsPanel(6);
        panel.add(anomalyStatsPanel, BorderLayout.NORTH);

        JPanel centerPanel = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        centerPanel.setOpaque(false);

        // 风险等级筛选（异常类型筛选已改为顶部 KPI 卡片点击）
        JPanel riskLevelFilterPanel = createFilterGroup("风险等级筛选",
                new FlowLayout(FlowLayout.LEFT, 12, 0));
        JPanel riskFilterContent = (JPanel) riskLevelFilterPanel.getClientProperty("filterContent");

        String[] riskLevels = {"极高", "高", "中", "低"};
        anomalyRiskLevelCheckBoxes = new JCheckBox[riskLevels.length];
        for (int i = 0; i < riskLevels.length; i++) {
            anomalyRiskLevelCheckBoxes[i] = new JCheckBox(riskLevels[i]);
            anomalyRiskLevelCheckBoxes[i].setSelected(true);
            anomalyRiskLevelCheckBoxes[i].setFont(SMALL_FONT);
            anomalyRiskLevelCheckBoxes[i].addActionListener(e -> filterAnomalyTable());
            riskFilterContent.add(anomalyRiskLevelCheckBoxes[i]);
        }

        JButton selectAllBtn = com.bankflow.ui.theme.UIComponents.textButton("全选");
        selectAllBtn.setFont(SMALL_FONT);
        selectAllBtn.addActionListener(e -> {
            for (JCheckBox cb : anomalyRiskLevelCheckBoxes) cb.setSelected(true);
            populateAnomalyTable();
        });
        riskFilterContent.add(selectAllBtn);

        JButton deselectAllBtn = com.bankflow.ui.theme.UIComponents.textButton("全不选");
        deselectAllBtn.setFont(SMALL_FONT);
        deselectAllBtn.addActionListener(e -> resetAnomalyFilter());
        riskFilterContent.add(deselectAllBtn);

        centerPanel.add(riskLevelFilterPanel, BorderLayout.NORTH);

        // 表格
        String[] columnNames = {"异常类型", "风险等级", "交易金额", "借贷标志", "交易时间", "关键信息", "描述"};
        anomalyTableModel = new DefaultTableModel(columnNames, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        anomalyTable = new JTable(anomalyTableModel);
        anomalyTable.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        styleDataTable(anomalyTable);
        anomalyTable.getColumnModel().getColumn(0).setPreferredWidth(130);
        anomalyTable.getColumnModel().getColumn(1).setPreferredWidth(70);
        anomalyTable.getColumnModel().getColumn(2).setPreferredWidth(120);
        anomalyTable.getColumnModel().getColumn(3).setPreferredWidth(60);
        anomalyTable.getColumnModel().getColumn(4).setPreferredWidth(140);
        anomalyTable.getColumnModel().getColumn(5).setPreferredWidth(150);
        anomalyTable.getColumnModel().getColumn(6).setPreferredWidth(200);

        // 渲染器只装一次（原在 populateAnomalyTable 填充循环里反复 new）
        anomalyTable.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                String rowRisk = (String) table.getValueAt(row, 1);
                TabUIHelper.applyRiskRowStyle(this, rowRisk, isSelected);
                // 风险等级列：加粗
                if (column == 1) {
                    if (rowRisk != null && !rowRisk.isEmpty()) setFont(BODY_BOLD_FONT);
                } else if (column == 3) {
                    // 借贷标志列：进=绿色加粗，出=红色加粗（覆盖风险行颜色）
                    String dc = (value != null) ? value.toString().trim() : "";
                    if (dc.contains("进")) { setForeground(SUCCESS_COLOR); setFont(BODY_BOLD_FONT); }
                    else if (dc.contains("出")) { setForeground(DANGER_COLOR); setFont(BODY_BOLD_FONT); }
                }
                setBorder(BorderFactory.createEmptyBorder(5, 10, 5, 10));
                return this;
            }
        });

        anomalyTable.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) {
                    int row = anomalyTable.getSelectedRow();
                    if (row >= 0) {
                        int modelRow = anomalyTable.convertRowIndexToModel(row);
                        List<AnomalyDetector.AnomalyTransaction> filteredData = filterAnomalyData();
                        if (modelRow >= 0 && modelRow < filteredData.size()) {
                            AnomalyDetector.AnomalyTransaction anomaly = filteredData.get(modelRow);
                            List<String> originalRow = anomaly.getOriginalRow();
                            if (originalRow != null && !originalRow.isEmpty()) {
                                if (penetrateCallback != null) {
                                    penetrateCallback.accept(originalRow);
                                }
                            }
                        }
                    }
                }
            }
            public void mouseEntered(java.awt.event.MouseEvent e) { anomalyTable.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)); }
            public void mouseExited(java.awt.event.MouseEvent e) { anomalyTable.setCursor(Cursor.getDefaultCursor()); }
        });

        // 右键菜单：复制单元格/复制整行
        JPopupMenu anomalyPopupMenu = new JPopupMenu();
        JMenuItem copyCellItem = new JMenuItem("复制单元格");
        copyCellItem.setFont(LABEL_FONT);
        copyCellItem.addActionListener(ev -> {
            int row = anomalyTable.getSelectedRow();
            int col = anomalyTable.getSelectedColumn();
            if (row >= 0 && col >= 0) {
                Object val = anomalyTable.getValueAt(row, col);
                if (val != null) {
                    Toolkit.getDefaultToolkit().getSystemClipboard()
                        .setContents(new StringSelection(val.toString()), null);
                }
            }
        });
        JMenuItem copyRowItem = new JMenuItem("复制整行");
        copyRowItem.setFont(LABEL_FONT);
        copyRowItem.addActionListener(ev -> {
            int row = anomalyTable.getSelectedRow();
            if (row >= 0) {
                StringBuilder sb = new StringBuilder();
                for (int c = 0; c < anomalyTable.getColumnCount(); c++) {
                    if (c > 0) sb.append("\t");
                    Object val = anomalyTable.getValueAt(row, c);
                    sb.append(val != null ? val.toString() : "");
                }
                Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(sb.toString()), null);
            }
        });
        anomalyPopupMenu.add(copyCellItem);
        anomalyPopupMenu.add(copyRowItem);
        anomalyTable.setComponentPopupMenu(anomalyPopupMenu);

        JScrollPane scrollPane = com.bankflow.ui.theme.UIComponents.cardTable(anomalyTable);
        centerPanel.add(scrollPane, BorderLayout.CENTER);
        panel.add(centerPanel, BorderLayout.CENTER);
        return panel;
    }

    /**
     * 刷新 KPI 卡片：数值全部直接取自统计数据（异常类型计数 / 大额合计 / 取现、存现合计），
     * 卡片只负责展示与点击过滤，不在此重复统计明细。
     */
    private void updateAnomalyStats(Map<String, Integer> anomalyTypeCountMap, BigDecimal largeAmountTotal,
                                    BigDecimal cashAnomalyTotal, BigDecimal withdrawAnomalyTotal) {
        statFilter = StatFilter.NONE;
        statCardPanels.clear();
        statCardColors.clear();
        anomalyStatsPanel.removeAll();

        anomalyStatsPanel.add(buildStatCard(StatFilter.LARGE_AMOUNT, "大额交易",
                countOf(anomalyTypeCountMap, "大额交易") + " 笔", WARNING_COLOR,
                "大额交易合计 " + formatAmount(largeAmountTotal) + " · 点击仅看此类"));
        anomalyStatsPanel.add(buildStatCard(StatFilter.SPLIT, "拆分交易",
                countOf(anomalyTypeCountMap, "拆分交易") + " 笔", UIConstants.TAG_PURPLE_FG,
                "点击仅看此类"));
        anomalyStatsPanel.add(buildStatCard(StatFilter.UNUSUAL_TIME, "非常规时间交易",
                countOf(anomalyTypeCountMap, "非常规时间交易") + " 笔", SUCCESS_COLOR,
                "点击仅看此类"));
        anomalyStatsPanel.add(buildStatCard(StatFilter.CASH_WITHDRAW, "取现",
                formatWan(withdrawAnomalyTotal), UIConstants.WITHDRAW_COLOR,
                "取现 " + countOf(anomalyTypeCountMap, "取现") + " 笔 · 点击仅看此类"));
        anomalyStatsPanel.add(buildStatCard(StatFilter.CASH_DEPOSIT, "存现",
                formatWan(cashAnomalyTotal), INFO_COLOR,
                "存现 " + countOf(anomalyTypeCountMap, "存现") + " 笔 · 点击仅看此类"));
        anomalyStatsPanel.add(buildStatCard(StatFilter.FREQUENT, "高频交易",
                countOf(anomalyTypeCountMap, "高频交易") + " 笔", PRIMARY_COLOR,
                "点击仅看此类"));

        anomalyStatsPanel.revalidate();
        anomalyStatsPanel.repaint();
    }

    /** 创建可点击的 KPI 卡片：点击 = 单选过滤该类明细，再点同一张取消 */
    private JPanel buildStatCard(StatFilter filter, String title, String value, Color color, String tooltip) {
        JPanel card = createAnomalyStatCard(title, value, color);
        if (tooltip != null) card.setToolTipText(tooltip);
        styleStatCard(card, statFilter == filter, color);
        card.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                applyStatFilter(statFilter == filter ? StatFilter.NONE : filter);
            }
        });
        statCardPanels.put(filter, card);
        statCardColors.put(filter, color);
        return card;
    }

    /** 切换 KPI 过滤：仅更新卡片描边与明细，不重新统计数值 */
    private void applyStatFilter(StatFilter filter) {
        statFilter = filter;
        for (Map.Entry<StatFilter, JPanel> entry : statCardPanels.entrySet()) {
            styleStatCard(entry.getValue(), entry.getKey() == filter, statCardColors.get(entry.getKey()));
        }
        populateAnomalyTable();
    }

    /** 卡片可点击化：手型光标 + 激活态主题色描边（与交集分析统计卡一致） */
    private void styleStatCard(JPanel card, boolean active, Color color) {
        card.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        javax.swing.border.Border inner = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 3, 0, 0, color),
                BorderFactory.createEmptyBorder(6, UIConstants.SPACING_MD, 6, UIConstants.SPACING_MD));
        Color outline = active ? color : BORDER_LIGHT;
        card.setBorder(BorderFactory.createCompoundBorder(new RoundedLineBorder(outline, UIConstants.RADIUS_MD), inner));
    }

    private static int countOf(Map<String, Integer> anomalyTypeCountMap, String key) {
        return anomalyTypeCountMap == null ? 0 : anomalyTypeCountMap.getOrDefault(key, 0);
    }

    private static String formatWan(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) return "0.00 万元";
        return String.format("%.2f 万元", amount.doubleValue() / 10000.0);
    }

    private void populateAnomalyTable() {
        // 取数（内存过滤 + 组装行数据）与灌入分开打点
        TimingLogger.start("anomaly.prepare");
        List<AnomalyDetector.AnomalyTransaction> filteredData = filterAnomalyData();
        List<Object[]> rows = new ArrayList<>(filteredData.size());
        for (AnomalyDetector.AnomalyTransaction anomaly : filteredData) {
            String type = anomaly.getAnomalyType() != null ? anomaly.getAnomalyType() : "其他";
            String riskLevel = anomaly.getRiskLevel() != null ? anomaly.getRiskLevel() : "";
            BigDecimal amount = anomaly.getAmount() != null ? anomaly.getAmount() : BigDecimal.ZERO;
            // 从originalRow中提取借贷标志
            String debitCredit = debitCreditOf(anomaly);
            String time = anomaly.getTime() != null ? anomaly.getTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")) : "";
            String desc = anomaly.getDescription() != null ? anomaly.getDescription() : "";
            // 关键信息：根据异常类型动态展示
            String keyInfo = "";
            if ("大额交易".equals(type)) {
                keyInfo = anomaly.getCounterparty() != null && !anomaly.getCounterparty().isEmpty() ? anomaly.getCounterparty() : "";
            } else if ("现金交易".equals(type)) {
                keyInfo = anomaly.getTradeBranch() != null && !anomaly.getTradeBranch().isEmpty() ? anomaly.getTradeBranch() : "";
            } else if ("拆分交易".equals(type)) {
                keyInfo = anomaly.getCounterparty() != null && !anomaly.getCounterparty().isEmpty() ? anomaly.getCounterparty() : "";
            }
            rows.add(new Object[]{type, riskLevel, formatAmount(amount), debitCredit, time, keyInfo, desc});
        }
        TimingLogger.stop("anomaly.prepare");

        TimingLogger.start("anomaly.fill");
        TableFiller.fill(anomalyTableModel, rows, () -> {
            TimingLogger.stop("anomaly.fill");
            // 首次绘制只能近似：紧随其后的 EDT 任务通常已过一轮重绘（拿不到真实 paint 时刻）
            TimingLogger.start("anomaly.firstPaint");
            SwingUtilities.invokeLater(() -> TimingLogger.stop("anomaly.firstPaint"));
        });
    }

    private List<AnomalyDetector.AnomalyTransaction> filterAnomalyData() {
        if (currentAnomalyTransactions == null || currentAnomalyTransactions.isEmpty()) return new ArrayList<>();
        Set<String> selectedRiskLevels = new HashSet<>();
        for (JCheckBox cb : anomalyRiskLevelCheckBoxes) if (cb.isSelected()) selectedRiskLevels.add(cb.getText());
        boolean allRisks = selectedRiskLevels.isEmpty() || selectedRiskLevels.size() == anomalyRiskLevelCheckBoxes.length;
        if (statFilter == StatFilter.NONE && allRisks) return new ArrayList<>(currentAnomalyTransactions);
        List<AnomalyDetector.AnomalyTransaction> filtered = new ArrayList<>();
        for (AnomalyDetector.AnomalyTransaction a : currentAnomalyTransactions) {
            if (!matchesStatFilter(a)) continue;
            if (!allRisks) {
                String rl = a.getRiskLevel();
                if (rl == null || !selectedRiskLevels.contains(rl)) continue;
            }
            filtered.add(a);
        }
        return filtered;
    }

    /** KPI 卡筛选口径与统计口径保持一致：现金交易按借贷标志拆为取现（出）/存现（进） */
    private boolean matchesStatFilter(AnomalyDetector.AnomalyTransaction a) {
        String type = a.getAnomalyType();
        switch (statFilter) {
            case LARGE_AMOUNT: return "大额交易".equals(type);
            case SPLIT: return "拆分交易".equals(type);
            case UNUSUAL_TIME: return "非常规时间交易".equals(type);
            case FREQUENT: return "高频交易".equals(type);
            case CASH_WITHDRAW: return "现金交易".equals(type) && debitCreditOf(a).contains("出");
            case CASH_DEPOSIT: return "现金交易".equals(type) && debitCreditOf(a).contains("进");
            default: return true;
        }
    }

    /** 从原始行按表头「借贷」列取借贷标志 */
    private String debitCreditOf(AnomalyDetector.AnomalyTransaction anomaly) {
        List<String> originalRow = anomaly.getOriginalRow();
        if (originalRow == null || currentHeaders == null) return "";
        for (int h = 0; h < currentHeaders.size(); h++) {
            if (currentHeaders.get(h) != null && currentHeaders.get(h).contains("借贷") && h < originalRow.size()) {
                return originalRow.get(h) != null ? originalRow.get(h) : "";
            }
        }
        return "";
    }

    private void filterAnomalyTable() { populateAnomalyTable(); }
    private void resetAnomalyFilter() {
        resetAnomalyFilterSilent();
        populateAnomalyTable();
    }

    private void resetAnomalyFilterSilent() {
        if (anomalyRiskLevelCheckBoxes != null) for (JCheckBox cb : anomalyRiskLevelCheckBoxes) cb.setSelected(false);
    }

    private void setupAnomalyTableSorting() {
        TableRowSorter<DefaultTableModel> sorter = new TableRowSorter<>(anomalyTableModel);
        sorter.setComparator(2, (a, b) -> Double.compare(parseAmountString(String.valueOf(a)), parseAmountString(String.valueOf(b))));
        sorter.setComparator(3, (a, b) -> String.valueOf(a).compareTo(String.valueOf(b)));
        anomalyTable.setRowSorter(sorter);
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
}
