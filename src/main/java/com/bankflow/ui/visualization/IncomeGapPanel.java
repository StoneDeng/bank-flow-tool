package com.bankflow.ui.visualization;

import com.bankflow.analysis.IncomeGapAnalyzer;
import com.bankflow.model.PropertyRecord;
import com.bankflow.model.TaxIncomeRecord;
import com.bankflow.model.TransactionRecord;
import com.bankflow.model.VehicleRecord;
import com.bankflow.ui.UIConstants;
import com.bankflow.util.BankFlowLogger;

import org.jfree.chart.ChartFactory;
import org.jfree.chart.ChartPanel;
import org.jfree.chart.JFreeChart;
import org.jfree.chart.axis.CategoryAxis;
import org.jfree.chart.axis.NumberAxis;
import org.jfree.chart.plot.CategoryPlot;
import org.jfree.chart.renderer.category.LineAndShapeRenderer;
import org.jfree.data.category.DefaultCategoryDataset;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;

/**
 * 收支缺口审计（人物画像分析 → 收支缺口审计）。
 *
 * 回答"买的这些钱从哪来"：按年/月计算合法收入（工资流水与个税申报取大，二者通常
 * 指向同一笔收入）与消费性支出、现金支取、理财净投入、资产购置付款的差额，并把
 * 房产/车辆登记时间与付款流水对撞，输出首付/全款来源。
 *
 * 口径：未解释差额 = 支出侧 − max(工资流水, 个税申报)。
 * 非工资、非理财赎回的进账一律视为"不明流入"：不计入合法收入、不冲淡缺口，
 * 单独汇总，双击年度/月度台账行可穿透查看明细，再双击明细行定位到汇总流水原始记录。
 *
 * 分析主体跟随左侧「家庭成员」列表选择（多选取第一人），本页签不再单独提供下拉。
 */
public class IncomeGapPanel extends JPanel {

    private static final String[] YEAR_COLUMNS = {
            "年份", "工资流水(万)", "个税申报(万)", "消费性支出(万)", "现金支取(万)",
            "理财净投入(万)", "资产购置(万)", "不明流入(万)", "未解释差额(万)", "结论"
    };
    private static final int YEAR_GAP_COL = 8;

    private static final String[] MONTH_COLUMNS = {
            "月份", "工资流水(万)", "个税申报(万)", "消费性支出(万)", "现金支取(万)",
            "理财净投入(万)", "资产购置(万)", "不明流入(万)", "未解释差额(万)"
    };
    private static final int MONTH_GAP_COL = 8;

    private static final String[] ASSET_COLUMNS = {
            "资产", "登记日期", "成交价(万)", "匹配付款笔数", "匹配付款合计(万)", "判定"
    };

    private static final String[] PAYMENT_COLUMNS = {
            "资产", "付款时间", "对手方", "金额(万)", "银行", "摘要"
    };

    private final JPanel statCardsPanel;
    private final JPanel chartHost;
    private final DefaultTableModel yearModel;
    private final DefaultTableModel monthModel;
    private final DefaultTableModel propertyModel;
    private final DefaultTableModel vehicleModel;
    private final DefaultTableModel paymentModel;
    private final JTable yearTable;
    private final JTable monthTable;
    private final JLabel coverageLabel;

    private String currentPerson;
    private IncomeGapAnalyzer.Result lastResult;
    private Consumer<List<String>> penetrateCallback;

    private Map<String, List<TransactionRecord>> recordsByPerson = Collections.emptyMap();
    private Map<String, Set<String>> salaryCpsByPerson = Collections.emptyMap();
    private List<TaxIncomeRecord> taxIncomes = Collections.emptyList();
    private List<PropertyRecord> properties = Collections.emptyList();
    private List<VehicleRecord> vehicles = Collections.emptyList();

    public IncomeGapPanel() {
        setLayout(new BorderLayout(0, 8));
        setBackground(UIConstants.SECTION_BG);
        setBorder(new EmptyBorder(8, 8, 8, 8));

        // 顶部：口径说明 + 数据覆盖范围（分析主体跟随左侧家庭成员列表，不再重复展示）
        JPanel filterBar = new JPanel(new BorderLayout(8, 0));
        filterBar.setBackground(UIConstants.SECTION_BG);

        JLabel hintLabel = new JLabel("未解释差额 = 消费性支出 + 现金支取 + 理财净投入 + 资产购置付款 − max(工资流水, 个税申报)；双击年度/月度行穿透不明流入明细");
        hintLabel.setFont(UIConstants.CAPTION_FONT);
        hintLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);
        filterBar.add(hintLabel, BorderLayout.CENTER);

        coverageLabel = new JLabel(" ");
        coverageLabel.setFont(UIConstants.CAPTION_FONT);
        coverageLabel.setForeground(UIConstants.TEXT_SECONDARY);
        filterBar.add(coverageLabel, BorderLayout.EAST);

        add(filterBar, BorderLayout.NORTH);

        // 内容：KPI + 曲线 + 台账 + 对撞
        // 高度锁定首选值，防止 BoxLayout 把多余纵向空间分给卡片导致被拉高
        statCardsPanel = new JPanel(new GridLayout(1, 5, 8, 8)) {
            @Override public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        statCardsPanel.setOpaque(false);

        chartHost = new JPanel(new BorderLayout());
        chartHost.setBackground(UIConstants.CARD_BG);
        chartHost.setBorder(BorderFactory.createLineBorder(UIConstants.BORDER_LIGHT));
        chartHost.setPreferredSize(new Dimension(0, 200));

        yearModel = createModel(YEAR_COLUMNS);
        monthModel = createModel(MONTH_COLUMNS);
        propertyModel = createModel(ASSET_COLUMNS);
        vehicleModel = createModel(ASSET_COLUMNS);
        paymentModel = createModel(PAYMENT_COLUMNS);

        yearTable = createTable(yearModel, YEAR_GAP_COL);
        monthTable = createTable(monthModel, MONTH_GAP_COL);
        // 办案穿透：双击台账行 → 该年/月的"不明流入"明细
        yearTable.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && yearTable.getSelectedRow() >= 0) {
                    showOtherInflowDetail(String.valueOf(yearModel.getValueAt(yearTable.getSelectedRow(), 0)));
                }
            }
        });
        monthTable.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && monthTable.getSelectedRow() >= 0) {
                    showOtherInflowDetail(String.valueOf(monthModel.getValueAt(monthTable.getSelectedRow(), 0)));
                }
            }
        });

        JPanel stack = new JPanel();
        stack.setLayout(new BoxLayout(stack, BoxLayout.Y_AXIS));
        stack.setBackground(UIConstants.SECTION_BG);
        stack.add(statCardsPanel);
        stack.add(strut(8));
        stack.add(section("年度缺口时序（万元）", chartHost));
        stack.add(strut(8));
        stack.add(section("年度收支缺口台账（双击行查看不明流入明细）", wrap(yearTable)));
        stack.add(strut(8));
        stack.add(section("缺口最大的月份（双击行查看不明流入明细）", wrap(monthTable)));
        stack.add(strut(8));
        stack.add(section("房产购置对撞（登记日前后付款流水）", wrap(createTable(propertyModel, -1))));
        stack.add(strut(8));
        stack.add(section("车辆购置对撞（登记日前后付款流水）", wrap(createTable(vehicleModel, -1))));
        stack.add(strut(8));
        stack.add(section("对撞命中的付款明细", wrap(createTable(paymentModel, -1))));
        stack.add(Box.createVerticalGlue());

        JScrollPane scroll = TabUIHelper.createStyledScrollPane(stack);
        // 外层滚动提速：默认 16 太慢，长台账拖拽体验差
        scroll.getVerticalScrollBar().setUnitIncrement(48);
        add(scroll, BorderLayout.CENTER);
    }

    // ==================== 数据接入 ====================

    /** 仅存数据；若已有当前主体则立即重渲染（家庭成员列表的选中事件可能先于本方法触发） */
    public void setData(Map<String, List<TransactionRecord>> recordsByPerson,
                        Map<String, Set<String>> salaryCpsByPerson,
                        List<TaxIncomeRecord> taxIncomes,
                        List<PropertyRecord> properties,
                        List<VehicleRecord> vehicles) {
        this.recordsByPerson = recordsByPerson != null ? recordsByPerson : Collections.emptyMap();
        this.salaryCpsByPerson = salaryCpsByPerson != null ? salaryCpsByPerson : Collections.emptyMap();
        this.taxIncomes = taxIncomes != null ? taxIncomes : Collections.emptyList();
        this.properties = properties != null ? properties : Collections.emptyList();
        this.vehicles = vehicles != null ? vehicles : Collections.emptyList();
        if (currentPerson != null) renderSelectedPerson();
    }

    /** 跟随左侧家庭成员列表切换分析主体（多选取第一人）；null 表示清空 */
    public void showPerson(String person) {
        this.currentPerson = person;
        renderSelectedPerson();
    }

    /** 穿透回调：双击不明流入明细行时在汇总流水中定位原始行 */
    public void setPenetrateCallback(Consumer<List<String>> callback) {
        this.penetrateCallback = callback;
    }

    public void clearAll() {
        recordsByPerson = Collections.emptyMap();
        salaryCpsByPerson = Collections.emptyMap();
        taxIncomes = Collections.emptyList();
        properties = Collections.emptyList();
        vehicles = Collections.emptyList();
        currentPerson = null;
        lastResult = null;
        clearTables();
        statCardsPanel.removeAll();
        chartHost.removeAll();
        coverageLabel.setText(" ");
        statCardsPanel.revalidate();
        chartHost.revalidate();
        repaint();
    }

    // ==================== 渲染 ====================

    private void renderSelectedPerson() {
        clearTables();
        statCardsPanel.removeAll();
        chartHost.removeAll();
        lastResult = null;
        if (currentPerson == null) {
            coverageLabel.setText(" ");
            revalidate();
            repaint();
            return;
        }

        // 渲染全链路异常隔离：本页签任何失败都不能沿调用链传播，
        // 否则会中断上层 BankFlowUI 后续的地址碰撞/关联企业数据设置
        try {
            IncomeGapAnalyzer.Result result = IncomeGapAnalyzer.analyze(
                    currentPerson,
                    lookupRecords(currentPerson),
                    lookupSalaryCps(currentPerson),
                    taxIncomes, properties, vehicles);
            this.lastResult = result;

            fillYearTable(result);
            fillMonthTable(result);
            fillAssetTable(propertyModel, result.propertyHits);
            fillAssetTable(vehicleModel, result.vehicleHits);
            fillPaymentTable(result);
            buildChart(result);
            buildStatCards(result);
            updateCoverage(result);
        } catch (Throwable t) {
            BankFlowLogger.error(IncomeGapPanel.class, "收支缺口审计渲染失败: " + currentPerson, t);
            coverageLabel.setText("渲染失败：" + t.getClass().getSimpleName()
                    + (t.getMessage() != null ? " - " + t.getMessage() : ""));
        }

        statCardsPanel.revalidate();
        chartHost.revalidate();
        revalidate();
        repaint();
    }

    /**
     * 名称兜底查找：索引 key 为流水里的 nameClean（只去 \s+），与查询方姓名可能存在
     * 全角空格/零宽字符差异。先精确命中，未命中再按统一清洗口径遍历比对。
     */
    private List<TransactionRecord> lookupRecords(String person) {
        String key = cleanName(person);
        List<TransactionRecord> exact = recordsByPerson.get(key);
        if (exact != null) return exact;
        for (Map.Entry<String, List<TransactionRecord>> e : recordsByPerson.entrySet()) {
            if (cleanName(e.getKey()).equals(key)) return e.getValue();
        }
        return Collections.emptyList();
    }

    private Set<String> lookupSalaryCps(String person) {
        Set<String> exact = salaryCpsByPerson.get(person);
        if (exact != null) return exact;
        String key = cleanName(person);
        for (Map.Entry<String, Set<String>> e : salaryCpsByPerson.entrySet()) {
            if (e.getKey().equals(person) || cleanName(e.getKey()).equals(key)) return e.getValue();
        }
        return Collections.emptySet();
    }

    private void fillYearTable(IncomeGapAnalyzer.Result result) {
        for (IncomeGapAnalyzer.GapRow row : result.years) {
            yearModel.addRow(new Object[]{
                    row.label(),
                    IncomeGapAnalyzer.wan(row.salaryFlow),
                    IncomeGapAnalyzer.wan(row.taxIncome),
                    IncomeGapAnalyzer.wan(row.consumption),
                    IncomeGapAnalyzer.wan(row.cashWithdraw),
                    IncomeGapAnalyzer.wan(row.investNet()),
                    IncomeGapAnalyzer.wan(row.assetPurchase),
                    IncomeGapAnalyzer.wan(row.otherInflow),
                    IncomeGapAnalyzer.wan(row.gap()),
                    row.gap().compareTo(BigDecimal.ZERO) > 0 ? "存在缺口" : "可解释"
            });
        }
    }

    private void fillMonthTable(IncomeGapAnalyzer.Result result) {
        List<IncomeGapAnalyzer.GapRow> rows = new ArrayList<>(result.months);
        rows.sort((a, b) -> b.gap().compareTo(a.gap()));
        int limit = Math.min(rows.size(), 10);
        for (int i = 0; i < limit; i++) {
            IncomeGapAnalyzer.GapRow row = rows.get(i);
            monthModel.addRow(new Object[]{
                    row.label(),
                    IncomeGapAnalyzer.wan(row.salaryFlow),
                    IncomeGapAnalyzer.wan(row.taxIncome),
                    IncomeGapAnalyzer.wan(row.consumption),
                    IncomeGapAnalyzer.wan(row.cashWithdraw),
                    IncomeGapAnalyzer.wan(row.investNet()),
                    IncomeGapAnalyzer.wan(row.assetPurchase),
                    IncomeGapAnalyzer.wan(row.otherInflow),
                    IncomeGapAnalyzer.wan(row.gap())
            });
        }
    }

    private void fillAssetTable(DefaultTableModel model, List<IncomeGapAnalyzer.AssetHit> hits) {
        for (IncomeGapAnalyzer.AssetHit hit : hits) {
            String verdict;
            if (hit.dateMissing) {
                verdict = "登记日期缺失，无法对撞";
            } else if (!hit.hasPaymentTrace()) {
                verdict = "未见付款痕迹（现金或他人代付，需核实）";
            } else {
                verdict = "已匹配付款";
            }
            model.addRow(new Object[]{
                    hit.assetName,
                    hit.registerDate != null ? hit.registerDate : "—",
                    hit.price != null && hit.price.compareTo(BigDecimal.ZERO) > 0
                            ? IncomeGapAnalyzer.wan(hit.price) : "—",
                    hit.payments.size(),
                    IncomeGapAnalyzer.wan(hit.paidTotal()),
                    verdict
            });
        }
    }

    private void fillPaymentTable(IncomeGapAnalyzer.Result result) {
        for (IncomeGapAnalyzer.AssetHit hit : result.propertyHits) addPayments(hit);
        for (IncomeGapAnalyzer.AssetHit hit : result.vehicleHits) addPayments(hit);
    }

    private void addPayments(IncomeGapAnalyzer.AssetHit hit) {
        for (IncomeGapAnalyzer.AssetPayment pay : hit.payments) {
            paymentModel.addRow(new Object[]{
                    hit.assetType + "：" + hit.assetName,
                    pay.time != null ? pay.time.toString().replace('T', ' ') : "—",
                    pay.counterparty,
                    IncomeGapAnalyzer.wan(pay.amount),
                    pay.bank,
                    pay.summary
            });
        }
    }

    private void buildStatCards(IncomeGapAnalyzer.Result result) {
        BigDecimal gap = result.totalGap();
        statCardsPanel.add(statCard("未解释差额合计",
                IncomeGapAnalyzer.wan(gap) + " 万",
                gap.compareTo(BigDecimal.ZERO) > 0 ? UIConstants.DANGER_COLOR : UIConstants.SUCCESS_COLOR));
        statCardsPanel.add(statCard("工资流水合计", IncomeGapAnalyzer.wan(result.totalSalary()) + " 万",
                UIConstants.SALARY_FG));
        statCardsPanel.add(statCard("个税申报合计",
                result.hasTaxData ? IncomeGapAnalyzer.wan(result.totalTax()) + " 万" : "未检出",
                result.hasTaxData ? UIConstants.PRIMARY_COLOR : UIConstants.TEXT_PLACEHOLDER));
        // 办案视角：不明流入是"谁在给目标送钱"的入口，比消费合计更有侦查价值
        // 标题保持简短避免大字号下截断，穿透提示放 tooltip（顶部口径栏也有说明）
        JPanel otherInflowCard = statCard("不明流入合计",
                IncomeGapAnalyzer.wan(result.totalOtherInflow()) + " 万",
                UIConstants.WARNING_COLOR);
        otherInflowCard.setToolTipText("双击下方年度/月度台账行穿透不明流入明细");
        statCardsPanel.add(otherInflowCard);
        String maxMonth = result.maxGapMonth == null ? "无"
                : result.maxGapMonth.label() + "（" + IncomeGapAnalyzer.wan(result.maxGapMonth.gap()) + " 万）";
        statCardsPanel.add(statCard("最大缺口月份", maxMonth, UIConstants.TAG_PURPLE_FG));
    }

    private void buildChart(IncomeGapAnalyzer.Result result) {
        if (result.years.isEmpty()) {
            chartHost.add(emptyHint("暂无可绘制的年度数据"), BorderLayout.CENTER);
            return;
        }
        DefaultCategoryDataset dataset = new DefaultCategoryDataset();
        for (IncomeGapAnalyzer.GapRow row : result.years) {
            dataset.addValue(row.gap().doubleValue() / 10000.0, "未解释差额", row.label());
        }
        JFreeChart chart = ChartFactory.createLineChart(null, null, "万元", dataset);
        chart.setBackgroundPaint(UIConstants.CARD_BG);
        chart.setBorderVisible(false);

        CategoryPlot plot = chart.getCategoryPlot();
        plot.setBackgroundPaint(UIConstants.CARD_BG);
        plot.setOutlineVisible(false);
        plot.setRangeGridlinePaint(UIConstants.BORDER_LIGHT);
        plot.setDomainGridlinePaint(UIConstants.BORDER_LIGHT);

        CategoryAxis domain = plot.getDomainAxis();
        domain.setTickLabelFont(UIConstants.CAPTION_FONT);
        domain.setLabelFont(UIConstants.CAPTION_FONT);
        NumberAxis range = (NumberAxis) plot.getRangeAxis();
        range.setTickLabelFont(UIConstants.CAPTION_FONT);
        range.setLabelFont(UIConstants.CAPTION_FONT);

        LineAndShapeRenderer renderer = (LineAndShapeRenderer) plot.getRenderer();
        renderer.setSeriesPaint(0, UIConstants.DANGER_COLOR);
        renderer.setSeriesShapesVisible(0, true);
        renderer.setSeriesStroke(0, new BasicStroke(2f));

        ChartPanel chartPanel = new ChartPanel(chart);
        chartPanel.setMouseWheelEnabled(false);
        chartPanel.setPreferredSize(new Dimension(0, 190));
        chartPanel.setBackground(UIConstants.CARD_BG);
        chartHost.add(chartPanel, BorderLayout.CENTER);
    }

    private void updateCoverage(IncomeGapAnalyzer.Result result) {
        StringBuilder sb = new StringBuilder();
        sb.append(result.accountCount).append(" 个账户 · ").append(result.transactionCount).append(" 笔流水");
        if (result.earliest != null && result.latest != null) {
            sb.append(" · ").append(result.earliest.toLocalDate()).append(" ~ ").append(result.latest.toLocalDate());
        }
        if (!result.hasTaxData) sb.append(" · 未找到个税申报数据");
        coverageLabel.setText(sb.toString());
    }

    // ==================== 不明流入穿透 ====================

    /**
     * 双击年度/月度台账行：弹出该期间"不明流入"明细（金额降序）。
     * label 形如 "2023" 或 "2023-05"。
     */
    private void showOtherInflowDetail(String label) {
        if (lastResult == null || lastResult.otherInflows.isEmpty()) {
            JOptionPane.showMessageDialog(this, "当前主体在该口径下没有不明流入记录。",
                    "不明流入明细", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        int year, month = 0;
        try {
            if (label.contains("-")) {
                String[] parts = label.split("-");
                year = Integer.parseInt(parts[0]);
                month = Integer.parseInt(parts[1]);
            } else {
                year = Integer.parseInt(label.trim());
            }
        } catch (NumberFormatException e) {
            return;
        }

        List<IncomeGapAnalyzer.OtherInflowEntry> matched = new ArrayList<>();
        for (IncomeGapAnalyzer.OtherInflowEntry entry : lastResult.otherInflows) {
            if (entry.time == null) continue;
            if (entry.time.getYear() != year) continue;
            if (month > 0 && entry.time.getMonthValue() != month) continue;
            matched.add(entry);
        }
        if (matched.isEmpty()) {
            JOptionPane.showMessageDialog(this, label + " 没有不明流入记录。",
                    "不明流入明细", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        matched.sort((a, b) -> b.amount.compareTo(a.amount));

        String[] cols = {"时间", "对手方", "金额(万)", "银行", "摘要"};
        DefaultTableModel model = new DefaultTableModel(cols, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        BigDecimal total = BigDecimal.ZERO;
        for (IncomeGapAnalyzer.OtherInflowEntry entry : matched) {
            total = total.add(entry.amount);
            model.addRow(new Object[]{
                    entry.time.toString().replace('T', ' '),
                    entry.counterparty,
                    IncomeGapAnalyzer.wan(entry.amount),
                    entry.bank,
                    entry.summary
            });
        }

        JTable table = new JTable(model);
        TabUIHelper.styleDataTable(table);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        table.getColumnModel().getColumn(2).setCellRenderer(new MoneyRenderer());

        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(this),
                label + " 不明流入明细（" + matched.size() + " 笔 · 合计 " + IncomeGapAnalyzer.wan(total) + " 万）",
                Dialog.ModalityType.MODELESS);
        dialog.setLayout(new BorderLayout(0, 6));

        JLabel tip = new JLabel("  双击明细行 → 在汇总流水中定位原始记录（谁给目标转的账，一目了然）");
        tip.setFont(UIConstants.CAPTION_FONT);
        tip.setForeground(UIConstants.TEXT_SECONDARY);
        tip.setBorder(new EmptyBorder(8, 8, 0, 8));
        dialog.add(tip, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(new EmptyBorder(0, 8, 8, 8));
        dialog.add(scroll, BorderLayout.CENTER);

        List<IncomeGapAnalyzer.OtherInflowEntry> entries = matched;
        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && table.getSelectedRow() >= 0 && penetrateCallback != null) {
                    int row = table.convertRowIndexToModel(table.getSelectedRow());
                    List<String> originalRow = entries.get(row).originalRow;
                    if (originalRow != null) {
                        penetrateCallback.accept(originalRow);
                        dialog.dispose();
                    }
                }
            }
        });

        dialog.setSize(860, 420);
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    // ==================== 组件工厂 ====================

    private static DefaultTableModel createModel(String[] columns) {
        return new DefaultTableModel(columns, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
    }

    private JPanel section(String title, JComponent body) {
        // 表格无内层滚动、行数随数据动态增长：最大高度必须实时跟随首选高度，
        // 否则 BoxLayout 按构造时的空表高度裁剪，数据填充后表格被压扁看不见
        JPanel panel = new JPanel(new BorderLayout(0, 6)) {
            @Override public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        panel.setBackground(UIConstants.CARD_BG);
        panel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(UIConstants.BORDER_LIGHT),
                new EmptyBorder(10, 12, 10, 12)));
        // 注意：绝不能 setAlignmentX(LEFT_ALIGNMENT)。BoxLayout 宽度分配走
        // SizeRequirements.calculateAlignedPositions，它按各子组件 alignmentX 把需求拆成
        // 对齐点两侧再聚合；统计卡行/分隔条都是默认的 0.5，若 section 用 0.0，
        // 聚合对齐点偏移会把 section 挤到右侧并压缩宽度（表现为"右半侧半宽"）。
        // 保持默认 0.5 且 maxWidth=MAX_VALUE 时，所有子组件统一铺满全宽。

        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(UIConstants.SUBTITLE_FONT);
        titleLabel.setForeground(UIConstants.TEXT_PRIMARY);
        panel.add(titleLabel, BorderLayout.NORTH);
        panel.add(body, BorderLayout.CENTER);
        return panel;
    }

    private JTable createTable(DefaultTableModel model, int gapColumn) {
        JTable table = new JTable(model);
        table.setRowHeight(UIConstants.computeRowHeight(UIConstants.SMALL_FONT, 10));
        table.setFillsViewportHeight(false);
        // 列宽随容器自适应铺满，不再留右侧空白
        table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        TabUIHelper.styleDataTable(table);
        if (gapColumn >= 0 && gapColumn < table.getColumnCount()) {
            table.getColumnModel().getColumn(gapColumn).setCellRenderer(new GapRenderer());
        }
        return table;
    }

    /**
     * 表格不加内层 JScrollPane：表头 + 表格直接展开铺满，行数多时由最外层滚动条承载。
     * 内层滚动面板会截获滚轮事件（禁用滚轮也不冒泡），导致"里侧表格滚轴滚动不动"。
     */
    private JComponent wrap(JTable table) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(UIConstants.CARD_BG);
        panel.setBorder(BorderFactory.createLineBorder(UIConstants.BORDER_LIGHT));
        panel.add(table.getTableHeader(), BorderLayout.NORTH);
        panel.add(table, BorderLayout.CENTER);
        return panel;
    }

    /** 与异常交易检测页签统计卡同款：白色圆角卡 + 左侧 3px 主题色竖条 + 灰小标题 + 彩色大数字 */
    private JPanel statCard(String title, String value, Color valueColor) {
        return TabUIHelper.createAnomalyStatCard(title, value, valueColor);
    }

    private JPanel emptyHint(String text) {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBackground(UIConstants.CARD_BG);
        JLabel label = new JLabel(text);
        label.setFont(UIConstants.LABEL_FONT);
        label.setForeground(UIConstants.TEXT_PLACEHOLDER);
        panel.add(label);
        return panel;
    }

    private static Component strut(int height) {
        return Box.createVerticalStrut(height);
    }

    private void clearTables() {
        yearModel.setRowCount(0);
        monthModel.setRowCount(0);
        propertyModel.setRowCount(0);
        vehicleModel.setRowCount(0);
        paymentModel.setRowCount(0);
    }

    /** 与 TransactionRecord 的 nameClean / FamilyAssetTab 的索引口径一致：去普通空格、全角空格、零宽字符 */
    private static String cleanName(String raw) {
        return raw == null ? "" : raw.replaceAll("[\\s\\u3000\\u200B]", "");
    }

    /** 差额列着色：缺口红、可解释绿 */
    private static class GapRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            if (!isSelected) {
                try {
                    BigDecimal amount = new BigDecimal(String.valueOf(value).replace(",", "").trim());
                    c.setForeground(amount.compareTo(BigDecimal.ZERO) > 0
                            ? UIConstants.MONEY_OUT_FG : UIConstants.MONEY_IN_FG);
                } catch (Exception e) {
                    c.setForeground(table.getForeground());
                }
            }
            return c;
        }
    }

    /** 不明流入明细金额列：流入色 + 右对齐 */
    private static class MoneyRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            setHorizontalAlignment(SwingConstants.RIGHT);
            if (!isSelected) c.setForeground(UIConstants.MONEY_IN_FG);
            return c;
        }
    }
}
