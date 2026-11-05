package com.bankflow.ui.visualization;

import com.bankflow.model.TransactionRecord;
import com.bankflow.ui.UIConstants;
import com.bankflow.ui.theme.RoundedLineBorder;
import com.bankflow.ui.theme.UIComponents;

import javax.swing.*;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;

import static com.bankflow.ui.visualization.TabUIHelper.CHINESE_FONT;
import static com.bankflow.ui.visualization.TabUIHelper.LABEL_FONT;
import static com.bankflow.ui.visualization.TabUIHelper.SMALL_FONT;
import static com.bankflow.ui.visualization.TabUIHelper.SMALL_BOLD_FONT;
import static com.bankflow.ui.visualization.TabUIHelper.BODY_BOLD_FONT;

/**
 * 两人资金交叉对照弹窗
 * 目标人员(A) 与 关联人(B) 的资金交叉分析：
 * 1. A↔B 直接往来（双向直转明细）
 * 2. 共同对手方（与两人均有往来的第三方）
 * 3. 同日交易（两人同一天均有交易的日期及收支）
 * 数据直接遍历全量流水按姓名匹配，不依赖单人分析结果。
 */
public class PersonCrossDialog extends JDialog {

    private static final DecimalFormat MONEY_FMT = new DecimalFormat("#,##0.00");
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final String personA;
    private final String personB;

    private final List<TransactionRecord> directRecords = new ArrayList<>();            // A↔B 直转明细
    private final Map<String, double[]> commonCounterparties = new LinkedHashMap<>();   // 对方 -> [A入,A出,B入,B出]
    private final Map<LocalDate, double[]> sameDayMap = new TreeMap<>();                // 日期 -> [A入,A出,B入,B出]
    private boolean bHasOwnRows = false;                                                 // B 在流水中是否有本方行

    public PersonCrossDialog(Window owner, String personA, String personB,
                             List<TransactionRecord> allRecords) {
        super(owner, personA + " ↔ " + personB + " 资金交叉对照", ModalityType.APPLICATION_MODAL);
        this.personA = personA;
        this.personB = personB;

        computeCross(allRecords);
        initUI();
        setSize(1100, 680);
        setLocationRelativeTo(owner);
    }

    // ==================== 数据计算 ====================

    private void computeCross(List<TransactionRecord> allRecords) {
        if (allRecords == null || allRecords.isEmpty()) {
            return;
        }
        String cleanA = cleanName(personA);
        String cleanB = cleanName(personB);
        boolean hasCounterparty = true; // TransactionRecord 必有 counterparty 字段（即使为空串）

        for (TransactionRecord record : allRecords) {
            if (record == null) continue;
            String name = record.nameClean;
            boolean isA = cleanA.equals(name);
            boolean isB = cleanB.equals(name);
            if (!isA && !isB) continue;
            if (isB) bHasOwnRows = true;

            String counterparty = record.counterpartyClean;
            BigDecimal amount = record.amountAbs;
            boolean hasAmount = amount.compareTo(BigDecimal.ZERO) > 0;
            int sign = "进".equals(record.debitCreditClean) ? 1 : -1;
            LocalDate day = record.time != null ? record.time.toLocalDate() : null;

            // 1) A↔B 直接往来：A 的对方是 B，或 B 的对方是 A
            if (hasCounterparty && ((isA && cleanB.equals(counterparty)) || (isB && cleanA.equals(counterparty)))) {
                directRecords.add(record);
            }

            double[] dayStat = (day != null && hasAmount) ? sameDayMap.computeIfAbsent(day, k -> new double[4]) : null;
            if (isA) {
                if (dayStat != null) {
                    dayStat[sign > 0 ? 0 : 1] += amount.doubleValue();
                }
                // 共同对手方聚合：排除 A/B 本人
                if (hasAmount && hasCounterparty && !counterparty.isEmpty()
                        && !cleanB.equals(counterparty) && !cleanA.equals(counterparty)) {
                    double[] stat = commonCounterparties.computeIfAbsent(counterparty, k -> new double[4]);
                    stat[sign > 0 ? 0 : 1] += amount.doubleValue();
                }
            } else {
                if (dayStat != null) {
                    dayStat[sign > 0 ? 2 : 3] += amount.doubleValue();
                }
                if (hasAmount && hasCounterparty && !counterparty.isEmpty()
                        && !cleanA.equals(counterparty) && !cleanB.equals(counterparty)) {
                    double[] stat = commonCounterparties.computeIfAbsent(counterparty, k -> new double[4]);
                    stat[sign > 0 ? 2 : 3] += amount.doubleValue();
                }
            }
        }

        // B 无本方行时：从他人流水（交易对方=B）反算 B 视角的虚拟往来（方向翻转）
        if (!bHasOwnRows && hasCounterparty) {
            for (TransactionRecord record : allRecords) {
                if (record == null) continue;
                String name = record.nameClean;
                if (cleanA.equals(name) || cleanB.equals(name)) continue;
                if (!cleanB.equals(record.counterpartyClean)) continue;
                BigDecimal amount = record.amountAbs;
                if (amount.compareTo(BigDecimal.ZERO) <= 0) continue;
                boolean ownerIn = "进".equals(record.debitCreditClean); // 户主收到 → B 付出
                double[] stat = commonCounterparties.computeIfAbsent(name, k -> new double[4]);
                double v = amount.doubleValue();
                if (ownerIn) stat[3] += v; else stat[2] += v; // [2]=B收入 [3]=B支出
                LocalDate day = record.time != null ? record.time.toLocalDate() : null;
                if (day != null) {
                    double[] dayStat = sameDayMap.computeIfAbsent(day, k -> new double[4]);
                    if (ownerIn) dayStat[3] += v; else dayStat[2] += v;
                }
            }
        }

        // 过滤与排序
        commonCounterparties.values().removeIf(stat -> (stat[0] + stat[1] == 0) || (stat[2] + stat[3] == 0));
        List<Map.Entry<String, double[]>> entries = new ArrayList<>(commonCounterparties.entrySet());
        entries.sort((e1, e2) -> Double.compare(
                e2.getValue()[0] + e2.getValue()[1] + e2.getValue()[2] + e2.getValue()[3],
                e1.getValue()[0] + e1.getValue()[1] + e1.getValue()[2] + e1.getValue()[3]));
        LinkedHashMap<String, double[]> sorted = new LinkedHashMap<>();
        for (Map.Entry<String, double[]> e : entries) {
            sorted.put(e.getKey(), e.getValue());
        }
        commonCounterparties.clear();
        commonCounterparties.putAll(sorted);

        // 同日交易：两人当天都必须有非零往来
        sameDayMap.values().removeIf(stat -> (stat[0] + stat[1] == 0) || (stat[2] + stat[3] == 0));

        directRecords.sort((r1, r2) -> {
            LocalDate t1 = r1.time != null ? r1.time.toLocalDate() : LocalDate.MIN;
            LocalDate t2 = r2.time != null ? r2.time.toLocalDate() : LocalDate.MIN;
            return t2.compareTo(t1);
        });
    }

    /** 名称匹配用清洗：去掉空格/全角空格/零宽字符（与全局名称清洗口径一致），防止隐藏空白导致交集失配 */
    private String cleanName(String raw) {
        return raw == null ? "" : raw.replaceAll("[\\s　\\u200B]", "");
    }

    // ==================== UI ====================

    private void initUI() {
        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setBackground(UIConstants.APP_BACKGROUND);
        content.setBorder(new EmptyBorder(10, 10, 10, 10));
        setContentPane(content);

        // 顶部卡片：标题 + 总览（汇总流水同风格：白色圆角卡片 + 蓝竖条标题）
        JPanel topCard = new JPanel(new BorderLayout(0, 6));
        topCard.setBackground(UIConstants.CARD_BG);
        topCard.setBorder(new CompoundBorder(
                new RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_LG),
                new EmptyBorder(10, 14, 10, 14)));
        topCard.add(UIComponents.sectionHeader("资金交叉对照"), BorderLayout.NORTH);
        topCard.add(buildOverviewBar(), BorderLayout.CENTER);
        if (!bHasOwnRows) {
            topCard.add(buildNoOwnRowsWarn(), BorderLayout.SOUTH);
        }
        content.add(topCard, BorderLayout.NORTH);

        // 中部卡片：三个页签
        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(LABEL_FONT);
        tabs.addTab("两人直接往来 (" + directRecords.size() + "笔)", buildDirectPanel());
        tabs.addTab("共同对手方 (" + commonCounterparties.size() + "个)", buildCounterpartyPanel());
        tabs.addTab("同日交易 (" + sameDayMap.size() + "天)", buildSameDayPanel());
        JPanel tableCard = new JPanel(new BorderLayout());
        tableCard.setBackground(UIConstants.CARD_BG);
        tableCard.setBorder(new CompoundBorder(
                new RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_LG),
                new EmptyBorder(8, 8, 8, 8)));
        tableCard.add(tabs, BorderLayout.CENTER);
        content.add(tableCard, BorderLayout.CENTER);
    }

    /** 顶部总览条：直转合计、共同对手数、重叠天数、无流水行提示（文案用人名） */
    private JPanel buildOverviewBar() {
        BigDecimal directIn = BigDecimal.ZERO, directOut = BigDecimal.ZERO;
        String cleanA = cleanName(personA);
        for (TransactionRecord r : directRecords) {
            BigDecimal amount = r.amountAbs;
            boolean fromA = cleanA.equals(r.nameClean);
            boolean isIn = "进".equals(r.debitCreditClean);
            if (fromA) {
                if (isIn) directIn = directIn.add(amount);
                else directOut = directOut.add(amount);
            } else {
                if (isIn) directOut = directOut.add(amount);
                else directIn = directIn.add(amount);
            }
        }

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 16, 6));
        bar.setBackground(UIConstants.CARD_BG);
        bar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(UIConstants.BORDER_LIGHT),
                BorderFactory.createEmptyBorder(4, 10, 4, 10)));

        JLabel title = new JLabel("总览");
        title.setFont(BODY_BOLD_FONT);
        title.setForeground(UIConstants.PRIMARY_COLOR);
        bar.add(title);
        bar.add(overviewItem(personA + " 从 " + personB + " 收到", MONEY_FMT.format(directIn)));
        bar.add(overviewItem(personA + " 转给 " + personB, MONEY_FMT.format(directOut)));
        bar.add(overviewItem("共同对手方", commonCounterparties.size() + " 个"));
        bar.add(overviewItem("同日均有交易", sameDayMap.size() + " 天"));
        return bar;
    }

    /** B 无本方流水时的反算口径提示：独立整行 + HTML 自动换行（挤在总览行尾会被裁剪成模糊窄条） */
    private JLabel buildNoOwnRowsWarn() {
        JLabel warn = new JLabel("<html><body style='width:100%'>提示：" + personB
                + " 在流水中无本方账户记录，共同对手方与同日交易基于数据内他人流水中的对方记录反算，可能不完整</body></html>");
        warn.setFont(SMALL_BOLD_FONT);
        warn.setForeground(UIConstants.WARNING_DARK);
        return warn;
    }

    private JLabel overviewItem(String label, String value) {
        JLabel l = new JLabel(label + "：" + value);
        l.setFont(LABEL_FONT);
        l.setForeground(UIConstants.TEXT_PRIMARY);
        return l;
    }

    /** 页签1：A↔B 直接往来明细 */
    private JScrollPane buildDirectPanel() {
        String[] headers = {"交易时间", "本方", "对方", "借贷标志", "交易金额", "交易摘要", "本方账号"};
        DefaultTableModel model = new DefaultTableModel(headers, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        for (TransactionRecord r : directRecords) {
            model.addRow(new Object[]{
                r.time != null ? r.time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")) : "",
                r.name != null ? r.name : "",
                r.counterparty != null ? r.counterparty : "",
                r.debitCredit != null ? r.debitCredit : "",
                MONEY_FMT.format(r.amountAbs),
                r.summary != null ? r.summary : "",
                r.account != null ? r.account : ""
            });
        }
        JTable table = createStyledTable(model);
        JTable debitCol = table;
        // 借贷标志列染色
        debitCol.getColumnModel().getColumn(3).setCellRenderer(new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean foc, int r, int c) {
                Component comp = super.getTableCellRendererComponent(t, v, sel, foc, r, c);
                if (!sel) comp.setForeground("进".equals(String.valueOf(v))
                        ? UIConstants.SUCCESS_COLOR : UIConstants.DANGER_COLOR);
                return comp;
            }
        });
        attachCopyPopup(table);
        return wrapTable(table);
    }

    /** 页签2：共同对手方 */
    private JScrollPane buildCounterpartyPanel() {
        String[] headers = {"对方名称", personA + " 收入", personA + " 支出", personB + " 收入", personB + " 支出", "合计"};
        DefaultTableModel model = new DefaultTableModel(headers, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        for (Map.Entry<String, double[]> e : commonCounterparties.entrySet()) {
            double[] s = e.getValue();
            model.addRow(new Object[]{
                e.getKey(),
                MONEY_FMT.format(s[0]), MONEY_FMT.format(s[1]),
                MONEY_FMT.format(s[2]), MONEY_FMT.format(s[3]),
                MONEY_FMT.format(s[0] + s[1] + s[2] + s[3])
            });
        }
        JTable table = createStyledTable(model);
        attachCopyPopup(table);
        return wrapTable(table);
    }

    /** 页签3：同日交易 */
    private JScrollPane buildSameDayPanel() {
        String[] headers = {"日期", personA + " 收入", personA + " 支出", personB + " 收入", personB + " 支出"};
        DefaultTableModel model = new DefaultTableModel(headers, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        for (Map.Entry<LocalDate, double[]> e : sameDayMap.entrySet()) {
            double[] s = e.getValue();
            model.addRow(new Object[]{
                e.getKey().format(DAY_FMT),
                MONEY_FMT.format(s[0]), MONEY_FMT.format(s[1]),
                MONEY_FMT.format(s[2]), MONEY_FMT.format(s[3])
            });
        }
        JTable table = createStyledTable(model);
        attachCopyPopup(table);
        return wrapTable(table);
    }

    private JTable createStyledTable(DefaultTableModel model) {
        JTable table = new JTable(model);
        // 对齐汇总流水表样式：同字体（13pt）、同行高、同表头规格、横线网格
        table.setFont(UIConstants.TABLE_BODY_FONT);
        table.setRowHeight(UIConstants.TABLE_ROW_HEIGHT);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setGridColor(UIConstants.BORDER_LIGHT);
        table.setAutoCreateRowSorter(true);
        javax.swing.table.JTableHeader header = table.getTableHeader();
        header.setFont(UIConstants.TABLE_HEADER_FONT);
        header.setBackground(UIConstants.TABLE_HEADER_BG);
        header.setForeground(UIConstants.TABLE_HEADER_FG);
        header.setReorderingAllowed(false);
        header.setPreferredSize(new Dimension(header.getPreferredSize().width, UIConstants.TABLE_HEADER_HEIGHT));
        table.setShowVerticalLines(false);
        table.setShowHorizontalLines(true);
        table.setIntercellSpacing(new Dimension(0, 1));
        table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean foc, int r, int c) {
                Component comp = super.getTableCellRendererComponent(t, v, sel, foc, r, c);
                if (!sel) comp.setForeground(UIConstants.TEXT_PRIMARY);
                return comp;
            }
        });
        return table;
    }

    /** 右键复制第一列（名称/日期），可到汇总流水按列筛选粘贴 */
    private void attachCopyPopup(JTable table) {
        table.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mousePressed(java.awt.event.MouseEvent e) { handle(e); }
            @Override public void mouseReleased(java.awt.event.MouseEvent e) { handle(e); }
            private void handle(java.awt.event.MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int viewRow = table.rowAtPoint(e.getPoint());
                if (viewRow < 0) return;
                table.setRowSelectionInterval(viewRow, viewRow);
                int modelRow = table.convertRowIndexToModel(viewRow);
                Object value = table.getModel().getValueAt(modelRow, 0);
                JPopupMenu popup = new JPopupMenu();
                JMenuItem copyItem = new JMenuItem("复制名称");
                copyItem.setFont(LABEL_FONT);
                copyItem.addActionListener(ev -> {
                    if (value != null) {
                        java.awt.datatransfer.StringSelection sel =
                                new java.awt.datatransfer.StringSelection(String.valueOf(value));
                        java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().setContents(sel, null);
                    }
                });
                popup.add(copyItem);
                popup.show(table, e.getX(), e.getY());
            }
        });
    }

    private JScrollPane wrapTable(JTable table) {
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(Color.WHITE);
        return scroll;
    }
}
