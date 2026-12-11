package com.bankflow.ui.visualization;

import com.bankflow.analysis.IncomeGapAnalyzer;
import com.bankflow.analysis.TransactionCategoryAnalyzer;
import com.bankflow.analysis.YearlyBalanceSeries;
import com.bankflow.analysis.TransactionCategoryAnalyzer.CellStat;
import com.bankflow.analysis.TransactionCategoryAnalyzer.PeriodRecord;
import com.bankflow.analysis.TransactionCategoryAnalyzer.PeriodStat;
import com.bankflow.analysis.TransactionCategoryAnalyzer.Summary;
import com.bankflow.model.PropertyRecord;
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
import org.jfree.chart.plot.PlotOrientation;
import org.jfree.chart.plot.ValueMarker;
import org.jfree.chart.renderer.category.LineAndShapeRenderer;
import org.jfree.data.category.DefaultCategoryDataset;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableColumn;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;

/**
 * 收支结余审计（人物画像分析 → 收支缺口）。
 *
 * 口径：直接读交易类型分类落库的六个大类净额；
 * 年度结余 = 收入类净额 − 消费类净支出 − 理财类净投入，正数=结余，负数=缺口。
 * 贷款类、资金往来、待核实不计入结余，作为参考列展示。本页签不再自算收支，汇总行取
 * {@link Summary#majors}，年度/月度台账取 {@link PeriodStat#majorCells}，并与 A1 共用
 * {@link com.bankflow.analysis.YearlyBalanceSeries} 的逐年结余结果。
 *
 * 穿透：双击任一大类单元格 → 该大类在期间内的子类构成（笔数/转入/转出/净额）；
 * 子类行双击 → 该子类的逐笔明细；明细行双击 → 在汇总流水中定位原始记录。
 * 双击「年度结余（负=缺口）」单元格 → 结余构成（收入类 − 消费类 − 理财类，其余三类仅参考）。
 *
 * 房产/车辆对撞仍复用分析层的收支缺口结果（{@link IncomeGapAnalyzer.Result}）。
 * 分析主体始终为左侧面板当前选中的目标人员。
 */
public class IncomeGapPanel extends JPanel {

    /** 台账列（年度/月度共用同一套列，只差首列表头） */
    private static final String[] LEDGER_COLUMNS = {
            "年度", "收入类", "消费类", "理财净投入", "年度结余（负=缺口）",
            "贷款类(参考)", "资金往来(参考)", "待核实(参考)"
    };
    private static final String[] MONTH_COLUMNS = {
            "月份", "收入类", "消费类", "理财净投入", "月度结余（负=缺口）",
            "贷款类(参考)", "资金往来(参考)", "待核实(参考)"
    };
    /** 台账里六个大类列的展示顺序（与列顺序一致） */
    private static final String[] LEDGER_MAJORS = {
            TransactionCategoryAnalyzer.MAJOR_INCOME,
            TransactionCategoryAnalyzer.MAJOR_CONSUME,
            TransactionCategoryAnalyzer.MAJOR_WEALTH,
            TransactionCategoryAnalyzer.MAJOR_LOAN,
            TransactionCategoryAnalyzer.MAJOR_TRANSFER,
            TransactionCategoryAnalyzer.MAJOR_PENDING
    };
    private static final String[] ASSET_COLUMNS = {
            "资产", "登记日期", "成交价(万)", "匹配付款笔数", "匹配付款合计(万)", "判定"
    };
    private static final String ALL_PERIOD_LABEL = "全期";
    /** 折线图唯一系列名（同时也是图例文字） */
    private static final String CHART_SERIES = "逐年收支结余";
    /** 月度台账最多展示的行数（按差额绝对值降序） */
    private static final int MONTH_ROWS = 10;

    private final JPanel statCardsPanel;
    private final JPanel chartHost;
    private final DefaultTableModel yearModel;
    private final DefaultTableModel monthModel;
    private final DefaultTableModel propertyModel;
    private final DefaultTableModel vehicleModel;
    private final JTable yearTable;
    private final JTable monthTable;
    private final JLabel coverageLabel;
    private final JLabel ledgerFootnote;

    private String currentPerson;
    /** 交易分类结果（分析层落 store，界面只读） */
    private Summary categorySummary;
    /** 收支缺口结果：只用于房产/车辆对撞与覆盖范围，不再参与台账出数 */
    private String gapPerson;
    private IncomeGapAnalyzer.Result gapResult;
    private Consumer<List<String>> penetrateCallback;
    /** 资产付款明细穿透：按原始明细行号定位汇总流水 */
    @FunctionalInterface
    public interface AssetPenetrateCallback {
        void accept(String targetPerson, String counterparty, List<Integer> sourceRowIndexes);
    }
    private AssetPenetrateCallback assetPenetrateCallback;

    private JTable propertyTable;
    private JTable vehicleTable;
    private List<IncomeGapAnalyzer.AssetHit> propertyHits = Collections.emptyList();
    private List<IncomeGapAnalyzer.AssetHit> vehicleHits = Collections.emptyList();

    private List<PropertyRecord> properties = Collections.emptyList();
    private List<VehicleRecord> vehicles = Collections.emptyList();

    private PeriodView allView;
    private List<PeriodView> yearViews = Collections.emptyList();
    private List<PeriodView> monthViews = Collections.emptyList();

    public IncomeGapPanel() {
        setLayout(new BorderLayout(0, 8));
        setBackground(UIConstants.PAGE_BG);
        setBorder(new EmptyBorder(8, 0, 0, 0));

        // 顶部：口径说明 + 数据覆盖范围
        JPanel filterBar = new JPanel(new BorderLayout(8, 0));
        filterBar.setBackground(UIConstants.PAGE_BG);

        JLabel hintLabel = new JLabel("年度结余 = 收入类净额 − 消费类净支出 − 理财净投入；正数=结余，负数=缺口。"
                + "贷款类、资金往来、待核实不计入，仅为参考列，双击任一大类单元格可穿透子类与明细");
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
        statCardsPanel = new JPanel(new GridLayout(1, 7, 8, 8)) {
            @Override public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        statCardsPanel.setOpaque(false);

        chartHost = new JPanel(new BorderLayout());
        chartHost.setBackground(UIConstants.CARD_BG);
        chartHost.setBorder(BorderFactory.createLineBorder(UIConstants.BORDER_LIGHT));
        chartHost.setPreferredSize(new Dimension(0, 200));

        yearModel = createModel(LEDGER_COLUMNS);
        monthModel = createModel(MONTH_COLUMNS);
        propertyModel = createModel(ASSET_COLUMNS);
        vehicleModel = createModel(ASSET_COLUMNS);

        yearTable = createTable(yearModel);
        monthTable = createTable(monthModel);
        fitLedgerColumns(yearTable);
        fitLedgerColumns(monthTable);
        applyLedgerRenderers(yearTable);
        applyLedgerRenderers(monthTable);
        yearTable.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && yearTable.getSelectedRow() >= 0) {
                    drillLedgerCell(yearTable, yearModel, e);
                }
            }
        });
        monthTable.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && monthTable.getSelectedRow() >= 0) {
                    drillLedgerCell(monthTable, monthModel, e);
                }
            }
        });

        JPanel stack = new ScrollableStack();
        stack.setLayout(new BoxLayout(stack, BoxLayout.Y_AXIS));
        stack.setBackground(UIConstants.PAGE_BG);
        stack.add(statCardsPanel);
        stack.add(strut(8));
        stack.add(section("逐年收支结余（万元，负=缺口）", chartHost));
        stack.add(strut(8));
        stack.add(section("年度台账（单位：万元，双击单元格穿透子类与明细）", wrap(yearTable)));
        stack.add(strut(8));
        stack.add(section("月度台账（单位：万元，月度结余绝对值前 10，双击单元格穿透）", wrap(monthTable)));
        ledgerFootnote = new JLabel("注：全期 = 各年度行相加；结余 = 收入类 − 消费类 − 理财净投入（年度台账按年、月度台账按月分别计算），正数=结余，负数=缺口；"
                + "贷款类、资金往来、待核实仅参考，不计入。");
        ledgerFootnote.setFont(UIConstants.CAPTION_FONT);
        ledgerFootnote.setForeground(UIConstants.TEXT_PLACEHOLDER);
        stack.add(strut(4));
        stack.add(ledgerFootnote);
        stack.add(strut(8));
        propertyTable = createTable(propertyModel);
        attachAssetTableListener(propertyTable, true);
        vehicleTable = createTable(vehicleModel);
        attachAssetTableListener(vehicleTable, false);

        stack.add(section("房产购置对撞（双击资产行查看匹配付款）", wrap(propertyTable)));
        stack.add(strut(8));
        stack.add(section("车辆购置对撞（双击资产行查看匹配付款）", wrap(vehicleTable)));
        stack.add(Box.createVerticalGlue());

        JScrollPane scroll = TabUIHelper.createStyledScrollPane(stack);
        // 页签只允许纵向滚动；列宽随面板自适应，禁止左右滑动
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        // 外层滚动提速：默认 16 太慢，长台账拖拽体验差
        scroll.getVerticalScrollBar().setUnitIncrement(48);
        add(scroll, BorderLayout.CENTER);
    }

    /** 让最外层滚动视图始终跟随面板宽度，表格列宽才能 AUTO_RESIZE 铺满而不产生横向滚动 */
    private static class ScrollableStack extends JPanel implements Scrollable {
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) { return 24; }
        @Override public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) { return 240; }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    // ==================== 数据接入 ====================

    /** 仅存资产数据；若已有当前主体则立即重渲染 */
    public void setData(List<PropertyRecord> properties, List<VehicleRecord> vehicles) {
        this.properties = properties != null ? dedupeProperties(properties) : Collections.emptyList();
        this.vehicles = vehicles != null ? vehicles : Collections.emptyList();
        if (currentPerson != null) renderSelectedPerson();
    }

    /** 房产按「权利人 + 单元」去重，避免同一套被房地产权/预告登记重复计入资产 */
    private static List<PropertyRecord> dedupeProperties(List<PropertyRecord> source) {
        Map<String, PropertyRecord> unique = new LinkedHashMap<>();
        for (PropertyRecord p : source) {
            String key = p.dedupKey();
            PropertyRecord existing = unique.get(key);
            if (existing == null
                    || ("预告登记".equals(existing.getSheetType()) && "房地产权".equals(p.getSheetType()))) {
                unique.put(key, p);
            }
        }
        return new ArrayList<>(unique.values());
    }

    /** 注入分析层的交易分类结果（落 store 的那一份），界面只读 */
    public void setCategorySummary(Summary summary) {
        this.categorySummary = summary;
        if (currentPerson != null) renderSelectedPerson();
    }

    /** 注入分析层的收支缺口结果：仅用于房产/车辆对撞与覆盖范围 */
    public void setAuthoritativeResult(String person, IncomeGapAnalyzer.Result result) {
        if (result != null && result.person != null && person != null
                && !cleanName(person).equals(cleanName(result.person))) {
            result = null;
        }
        this.gapPerson = person;
        this.gapResult = result;
    }

    /** 穿透回调：双击明细行时在汇总流水中定位原始行 */
    public void setPenetrateCallback(Consumer<List<String>> callback) {
        this.penetrateCallback = callback;
    }

    /** 资产付款明细双击 → 按原始明细行号定位汇总流水 */
    public void setAssetPenetrateCallback(AssetPenetrateCallback callback) {
        this.assetPenetrateCallback = callback;
    }

    /** 跟随左侧家庭成员列表切换分析主体（多选取第一人）；null 表示清空 */
    public void showPerson(String person) {
        this.currentPerson = person;
        renderSelectedPerson();
    }

    /** 定位到指定年度的台账行（证据跳转用），找不到则保持当前视图 */
    public void focusYear(Integer year) {
        if (year == null || yearModel == null || yearTable == null) return;
        String label = String.valueOf(year);
        for (int i = 0; i < yearModel.getRowCount(); i++) {
            Object value = yearModel.getValueAt(i, 0);
            if (label.equals(String.valueOf(value))) {
                int viewRow = yearTable.convertRowIndexToView(i);
                if (viewRow >= 0) {
                    yearTable.setRowSelectionInterval(viewRow, viewRow);
                    yearTable.scrollRectToVisible(yearTable.getCellRect(viewRow, 0, true));
                }
                return;
            }
        }
    }

    public void clearAll() {
        properties = Collections.emptyList();
        vehicles = Collections.emptyList();
        currentPerson = null;
        categorySummary = null;
        gapPerson = null;
        gapResult = null;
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
        allView = null;
        yearViews = Collections.emptyList();
        monthViews = Collections.emptyList();
        if (currentPerson == null) {
            coverageLabel.setText(" ");
            revalidate();
            repaint();
            return;
        }

        // 渲染全链路异常隔离：本页签任何失败都不能沿调用链传播
        try {
            Summary summary = summaryOfCurrentPerson();
            IncomeGapAnalyzer.Result result = gapResultOfCurrentPerson();
            if (summary != null) {
                buildPeriodViews(summary, result);
                yearViews.forEach(v -> fillLedgerTable(yearModel, v));
                fillAllLedgerRow(yearModel);
                monthViews.forEach(v -> fillLedgerTable(monthModel, v));
                fitLedgerColumns(yearTable);
                fitLedgerColumns(monthTable);
                buildStatCards();
                buildChart();
                updateLedgerFootnote(result);
            }
            if (result != null) {
                propertyHits = result.propertyHits != null ? result.propertyHits : Collections.emptyList();
                vehicleHits = result.vehicleHits != null ? result.vehicleHits : Collections.emptyList();
                fillAssetTable(propertyModel, propertyHits);
                fillAssetTable(vehicleModel, vehicleHits);
            }
            updateCoverage(summary, result);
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

    /** 只认与当前主体一致的分类结果，避免串用其他人的数据 */
    private Summary summaryOfCurrentPerson() {
        if (categorySummary == null) return null;
        if (categorySummary.person == null || currentPerson == null) return null;
        return cleanName(categorySummary.person).equals(cleanName(currentPerson)) ? categorySummary : null;
    }

    private IncomeGapAnalyzer.Result gapResultOfCurrentPerson() {
        if (gapResult == null || gapPerson == null || currentPerson == null) return null;
        return cleanName(gapPerson).equals(cleanName(currentPerson)) ? gapResult : null;
    }

    // ==================== 期间视图 ====================

    /** 一个期间（全期/年/月）的六类净额、子类构成与逐笔记录，界面只读 */
    private static final class PeriodView {
        final String label;
        final Map<String, CellStat> majorCells;
        final Map<String, CellStat> subCells;
        final List<PeriodRecord> records;
        final BigDecimal netTotal;
        /** 年度结余 = 收入 − 消费 − 理财；正=结余，负=缺口 */
        final BigDecimal balance;
        final BigDecimal incomeNet;
        final BigDecimal consumeNet;
        final BigDecimal wealthNet;
        final BigDecimal loanNet;
        final BigDecimal transferNet;
        final BigDecimal pendingNet;

        /** 逐年台账统一从 YearlyBalanceSeries 取数，A1 也用同一入口 */
        PeriodView(YearlyBalanceSeries.Row row) {
            this.label = row.label;
            this.majorCells = row.stat.majorCells;
            this.subCells = row.stat.subCells;
            this.records = row.stat.records;
            this.netTotal = row.stat.netTotal();
            this.balance = row.balance;
            this.incomeNet = row.incomeNet;
            this.consumeNet = row.consumeNet;
            this.wealthNet = row.wealthNet;
            this.loanNet = row.loanNet;
            this.transferNet = row.transferNet;
            this.pendingNet = row.pendingNet;
        }

        /** 全期合并行：单元格由年度行合并，数值仍走同一个结余公式 */
        PeriodView(String label, Map<String, CellStat> majorCells, Map<String, CellStat> subCells,
                   List<PeriodRecord> records, BigDecimal netTotal, BigDecimal balance,
                   BigDecimal incomeNet, BigDecimal consumeNet, BigDecimal wealthNet,
                   BigDecimal loanNet, BigDecimal transferNet, BigDecimal pendingNet) {
            this.label = label;
            this.majorCells = majorCells;
            this.subCells = subCells;
            this.records = records;
            this.netTotal = netTotal;
            this.balance = balance;
            this.incomeNet = incomeNet;
            this.consumeNet = consumeNet;
            this.wealthNet = wealthNet;
            this.loanNet = loanNet;
            this.transferNet = transferNet;
            this.pendingNet = pendingNet;
        }

        CellStat major(String major) {
            CellStat cell = majorCells.get(major);
            return cell != null ? cell : new CellStat();
        }

        BigDecimal netOf(String major) {
            return major(major).net();
        }

        /** 收入类净额（正数=净流入） */
        BigDecimal incomeNet() {
            return incomeNet;
        }

        /** 消费类净支出（正数=净转出） */
        BigDecimal consumeNet() {
            return consumeNet;
        }

        /** 理财净投入（正数=净申购，负数=净赎回） */
        BigDecimal wealthNet() {
            return wealthNet;
        }

        /** 贷款类净支出（参考值，正数=净还本付息） */
        BigDecimal loanNet() {
            return loanNet;
        }

        /** 资金往来净额（参考值，正数=净流入） */
        BigDecimal transferNet() {
            return transferNet;
        }

        /** 待核实净额（参考值，正数=净流入） */
        BigDecimal pendingNet() {
            return pendingNet;
        }
    }

    private void buildPeriodViews(Summary summary, IncomeGapAnalyzer.Result result) {
        Map<Integer, BigDecimal> taxByYear = YearlyBalanceSeries.taxByYear(
                result != null ? result.years : null);
        List<YearlyBalanceSeries.Row> rows = YearlyBalanceSeries.from(summary, taxByYear);
        List<PeriodView> years = new ArrayList<>();
        for (YearlyBalanceSeries.Row row : rows) {
            years.add(new PeriodView(row));
        }
        yearViews = years;
        // 全期行必须等于各年度行相加：直接合并年度单元格，数值仍走同一个结余公式
        allView = mergeViews(ALL_PERIOD_LABEL, years);

        List<PeriodView> months = new ArrayList<>();
        for (PeriodStat stat : summary.monthStats) {
            months.add(new PeriodView(YearlyBalanceSeries.of(stat, BigDecimal.ZERO)));
        }
        months.sort((a, b) -> b.balance.abs().compareTo(a.balance.abs()));
        monthViews = months.size() > MONTH_ROWS ? new ArrayList<>(months.subList(0, MONTH_ROWS)) : months;
    }

    /** 年度结余 = 收入类净额 − 消费类净支出 − 理财类净投入（大类净额直接推导） */
    private static PeriodView mergeViews(String label, List<PeriodView> views) {
        Map<String, CellStat> majors = new LinkedHashMap<>();
        Map<String, CellStat> subs = new LinkedHashMap<>();
        List<PeriodRecord> records = new ArrayList<>();
        BigDecimal netTotal = BigDecimal.ZERO;
        for (PeriodView view : views) {
            mergeCells(majors, view.majorCells);
            mergeCells(subs, view.subCells);
            records.addAll(view.records);
            netTotal = netTotal.add(view.netTotal);
        }
        BigDecimal income = cellNet(majors, TransactionCategoryAnalyzer.MAJOR_INCOME);
        BigDecimal consume = cellNet(majors, TransactionCategoryAnalyzer.MAJOR_CONSUME).negate();
        BigDecimal wealth = cellNet(majors, TransactionCategoryAnalyzer.MAJOR_WEALTH).negate();
        BigDecimal loan = cellNet(majors, TransactionCategoryAnalyzer.MAJOR_LOAN).negate();
        BigDecimal transfer = cellNet(majors, TransactionCategoryAnalyzer.MAJOR_TRANSFER);
        BigDecimal pending = cellNet(majors, TransactionCategoryAnalyzer.MAJOR_PENDING);
        BigDecimal balance = YearlyBalanceSeries.balanceOf(income, consume, wealth);
        return new PeriodView(label, majors, subs, records, netTotal, balance,
                income, consume, wealth, loan, transfer, pending);
    }

    private static void mergeCells(Map<String, CellStat> target, Map<String, CellStat> source) {
        for (Map.Entry<String, CellStat> entry : source.entrySet()) {
            CellStat from = entry.getValue();
            if (from == null) continue;
            CellStat to = target.computeIfAbsent(entry.getKey(), k -> new CellStat());
            to.income = to.income.add(from.income);
            to.expense = to.expense.add(from.expense);
            to.count += from.count;
        }
    }

    private static BigDecimal cellNet(Map<String, CellStat> cells, String major) {
        CellStat cell = cells.get(major);
        return cell != null ? cell.net() : BigDecimal.ZERO;
    }

    /** 台账一行展示值：收入、消费（正数）、理财净投入、年度结余、贷款参考、资金往来参考、待核实参考 */
    private static BigDecimal[] displayValues(PeriodView view) {
        BigDecimal income = wanDecimal(view.incomeNet());
        BigDecimal consume = wanDecimal(view.consumeNet());
        BigDecimal wealth = wanDecimal(view.wealthNet());
        BigDecimal balance = YearlyBalanceSeries.balanceOf(income, consume, wealth);
        return new BigDecimal[]{
                income, consume, wealth, balance,
                wanDecimal(view.loanNet()),
                wanDecimal(view.transferNet()),
                wanDecimal(view.pendingNet())
        };
    }

    private static BigDecimal wanDecimal(BigDecimal amount) {
        return amount == null ? BigDecimal.ZERO
                : amount.movePointLeft(4).setScale(2, RoundingMode.HALF_UP);
    }

    private static String wanText(BigDecimal wan) {
        String text = wan.setScale(2, RoundingMode.HALF_UP).toPlainString();
        return "-0.00".equals(text) ? "0.00" : text;
    }

    private void fillLedgerTable(DefaultTableModel model, PeriodView view) {
        BigDecimal[] values = displayValues(view);
        Object[] row = new Object[LEDGER_COLUMNS.length];
        row[0] = view.label;
        for (int i = 0; i < values.length; i++) {
            row[i + 1] = wanText(values[i]);
        }
        model.addRow(row);
    }

    /** 全期行 = 各年度行按万元两位小数逐列相加，保证表尾与行相加一致 */
    private void fillAllLedgerRow(DefaultTableModel model) {
        BigDecimal[] sums = new BigDecimal[LEDGER_COLUMNS.length - 1];
        Arrays.fill(sums, BigDecimal.ZERO);
        for (PeriodView view : yearViews) {
            BigDecimal[] values = displayValues(view);
            for (int i = 0; i < values.length; i++) {
                sums[i] = sums[i].add(values[i]);
            }
        }
        Object[] row = new Object[LEDGER_COLUMNS.length];
        row[0] = ALL_PERIOD_LABEL;
        for (int i = 0; i < sums.length; i++) {
            row[i + 1] = wanText(sums[i]);
        }
        model.insertRow(0, row);
    }

    private void fillAssetTable(DefaultTableModel model, List<IncomeGapAnalyzer.AssetHit> hits) {
        for (IncomeGapAnalyzer.AssetHit hit : hits) {
            model.addRow(new Object[]{
                    hit.assetName,
                    hit.registerDate != null ? hit.registerDate : "—",
                    hit.price != null && hit.price.compareTo(BigDecimal.ZERO) > 0
                            ? IncomeGapAnalyzer.wan(hit.price) : "—",
                    hit.payments.size(),
                    IncomeGapAnalyzer.wan(hit.paidTotal()),
                    assetVerdict(hit)
            });
        }
    }

    /** 对撞判定文案：表格行与明细弹窗共用同一套，避免两处不一致 */
    private static String assetVerdict(IncomeGapAnalyzer.AssetHit hit) {
        if (hit.dateMissing) return "登记日期缺失，无法对撞";
        if (!hit.hasPaymentTrace()) return "未见付款痕迹（现金或他人代付，需核实）";
        return "已匹配付款";
    }

    /** 资产行双击：列出该资产匹配到的每一笔付款，逐笔可定位原始流水 */
    private void attachAssetTableListener(JTable table, boolean property) {
        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && table.getSelectedRow() >= 0) {
                    int modelRow = table.convertRowIndexToModel(table.getSelectedRow());
                    List<IncomeGapAnalyzer.AssetHit> hits = property ? propertyHits : vehicleHits;
                    if (modelRow >= 0 && modelRow < hits.size()) {
                        showAssetPaymentDialog(hits.get(modelRow));
                    }
                }
            }

            @Override public void mouseEntered(MouseEvent e) {
                table.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            }

            @Override public void mouseExited(MouseEvent e) {
                table.setCursor(Cursor.getDefaultCursor());
            }
        });
    }

    private void showAssetPaymentDialog(IncomeGapAnalyzer.AssetHit hit) {
        if (hit == null) return;
        String assetName = hit.assetName != null ? hit.assetName : "—";
        if (!hit.hasPaymentTrace()) {
            JOptionPane.showMessageDialog(this,
                    assetName + "\n\n没有匹配到付款记录。\n判定：" + assetVerdict(hit),
                    "无匹配记录", JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        String[] columns = {"时间", "对手方", "摘要", "金额(万)", "银行", "账号"};
        DefaultTableModel model = createModel(columns);
        for (IncomeGapAnalyzer.AssetPayment pay : hit.payments) {
            String timeText = pay.time != null ? pay.time.toString().replace('T', ' ') : "";
            model.addRow(new Object[]{
                    timeText,
                    pay.counterparty != null ? pay.counterparty : "",
                    pay.summary != null ? pay.summary : "",
                    IncomeGapAnalyzer.wan(pay.amount),
                    pay.bank != null ? pay.bank : "",
                    pay.account != null ? pay.account : ""
            });
        }

        JTable table = new JTable(model);
        TabUIHelper.styleDataTable(table);
        table.getColumnModel().getColumn(3).setCellRenderer(new AmountRenderer());
        applyContentColumnWidths(table, model, 3);

        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(this),
                hit.assetType + "付款对撞明细 - " + hit.assetName, Dialog.ModalityType.MODELESS);
        dialog.setLayout(new BorderLayout(0, 6));

        BigDecimal paid = hit.paidTotal();
        String priceText = hit.price != null && hit.price.compareTo(BigDecimal.ZERO) > 0
                ? IncomeGapAnalyzer.wan(hit.price) + " 万" : "—";
        String ratioText = "—";
        if (hit.price != null && hit.price.compareTo(BigDecimal.ZERO) > 0) {
            ratioText = paid.multiply(new BigDecimal("100"))
                    .divide(hit.price, 2, java.math.RoundingMode.HALF_UP) + "%";
        }
        JLabel summaryLabel = new JLabel("<html><b>匹配 " + hit.payments.size() + " 笔 · 合计 "
                + IncomeGapAnalyzer.wan(paid) + " 万 · 成交价 " + priceText
                + " · 占比 " + ratioText + " · " + assetVerdict(hit) + "</b><br>"
                + "<span style='color:#666666'>登记日前后窗口内，对手方或摘要命中房产/车辆关键词、金额达到门槛的付款；"
                + "双击明细行可在汇总流水中定位原始记录</span></html>");
        summaryLabel.setFont(UIConstants.CAPTION_FONT);
        summaryLabel.setBorder(new EmptyBorder(8, 10, 2, 10));
        dialog.add(summaryLabel, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(new EmptyBorder(0, 8, 8, 8));
        dialog.add(scroll, BorderLayout.CENTER);

        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() != 2 || table.getSelectedRow() < 0) return;
                int row = table.convertRowIndexToModel(table.getSelectedRow());
                IncomeGapAnalyzer.AssetPayment pay = hit.payments.get(row);
                if (pay.sourceRowIndex < 0 || assetPenetrateCallback == null) {
                    JOptionPane.showMessageDialog(dialog,
                            "该笔付款缺少原始行号，无法在汇总流水中定位。",
                            "无法定位", JOptionPane.INFORMATION_MESSAGE);
                    return;
                }
                assetPenetrateCallback.accept(currentPerson, pay.counterparty,
                        Collections.singletonList(pay.sourceRowIndex));
                dialog.dispose();
            }
        });

        dialog.setSize(1040, 460);
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    private void buildStatCards() {
        statCardsPanel.add(statCard("收入类净流入",
                IncomeGapAnalyzer.wan(allView.incomeNet()) + " 万",
                UIConstants.MONEY_IN_FG));
        statCardsPanel.add(statCard("理财净投入",
                IncomeGapAnalyzer.wan(allView.wealthNet()) + " 万",
                UIConstants.INFO_COLOR));
        statCardsPanel.add(statCard("贷款类净支出（参考）",
                IncomeGapAnalyzer.wan(allView.loanNet()) + " 万",
                UIConstants.RELATION_ORANGE));
        statCardsPanel.add(statCard("资金往来净额（参考）",
                IncomeGapAnalyzer.wan(allView.transferNet()) + " 万",
                UIConstants.PRIMARY_COLOR));
        statCardsPanel.add(statCard("消费类净支出",
                IncomeGapAnalyzer.wan(allView.consumeNet()) + " 万",
                UIConstants.MONEY_OUT_FG));
        statCardsPanel.add(statCard("待核实净额（参考）",
                IncomeGapAnalyzer.wan(allView.pendingNet()) + " 万",
                UIConstants.WARNING_COLOR));
        BigDecimal balance = allDisplayBalance();
        statCardsPanel.add(statCard("年度结余（全期）",
                wanText(balance) + " 万",
                balance.signum() >= 0 ? UIConstants.MONEY_IN_FG : UIConstants.MONEY_OUT_FG));
    }

    /** 全期结余 = 各年度行结余（万元两位小数）相加，与表尾保持一致 */
    private BigDecimal allDisplayBalance() {
        BigDecimal sum = BigDecimal.ZERO;
        for (PeriodView view : yearViews) {
            sum = sum.add(displayValues(view)[3]);
        }
        return sum;
    }

    /** 脚注写清全期与申报覆盖期的差额来源，金额按表内万元两位小数口径 */
    private void updateLedgerFootnote(IncomeGapAnalyzer.Result result) {
        StringBuilder sb = new StringBuilder("注：全期 = 各年度行按万元两位小数逐列相加；"
                + "结余 = 收入类 − 消费类 − 理财净投入（年度台账按年、月度台账按月分别计算），正数=结余，负数=缺口；"
                + "贷款类、资金往来、待核实仅参考，不计入。表内为万元两位小数，与原始元口径可能有 ±0.01 万舍入差。");
        if (result != null && result.coverageStartYear != null && result.coverageEndYear != null) {
            BigDecimal inside = BigDecimal.ZERO;
            BigDecimal outside = BigDecimal.ZERO;
            int outsideYears = 0;
            for (PeriodView view : yearViews) {
                int year;
                try {
                    year = Integer.parseInt(view.label);
                } catch (NumberFormatException ignored) {
                    continue;
                }
                BigDecimal balance = displayValues(view)[3];
                if (year >= result.coverageStartYear && year <= result.coverageEndYear) {
                    inside = inside.add(balance);
                } else {
                    outside = outside.add(balance);
                    outsideYears++;
                }
            }
            sb.append(" 申报覆盖期 ").append(result.coverageStartYear).append("–")
                    .append(result.coverageEndYear).append(" 结余合计 ").append(wanText(inside))
                    .append(" 万；覆盖期外 ").append(outsideYears).append(" 个年度结余合计 ")
                    .append(wanText(outside)).append(" 万，未纳入覆盖期统计。");
        }
        ledgerFootnote.setText(sb.toString());
    }

    /** 逐年收支结余：每年一个点的折线，0 处保留分隔线 */
    private void buildChart() {
        if (yearViews.isEmpty()) {
            chartHost.add(emptyHint("暂无可绘制的年度数据"), BorderLayout.CENTER);
            return;
        }
        DefaultCategoryDataset dataset = new DefaultCategoryDataset();
        for (PeriodView view : yearViews) {
            dataset.addValue(wanValue(view.balance), CHART_SERIES, view.label);
        }
        JFreeChart chart = ChartFactory.createLineChart(null, null, "万元", dataset,
                PlotOrientation.VERTICAL, true, false, false);
        chart.setBackgroundPaint(UIConstants.CARD_BG);
        chart.setBorderVisible(false);

        CategoryPlot plot = chart.getCategoryPlot();
        plot.setBackgroundPaint(UIConstants.CARD_BG);
        plot.setOutlineVisible(false);
        plot.setRangeGridlinePaint(UIConstants.BORDER_LIGHT);
        plot.setDomainGridlinePaint(UIConstants.BORDER_LIGHT);
        // 零轴：区分「净流入 / 净流出」
        plot.addRangeMarker(new ValueMarker(0, UIConstants.BORDER_LIGHT, new BasicStroke(1.2f)));

        CategoryAxis domain = plot.getDomainAxis();
        domain.setTickLabelFont(UIConstants.CAPTION_FONT);
        domain.setLabelFont(UIConstants.CAPTION_FONT);
        NumberAxis range = (NumberAxis) plot.getRangeAxis();
        range.setTickLabelFont(UIConstants.CAPTION_FONT);
        range.setLabelFont(UIConstants.CAPTION_FONT);

        // 单系列统一一种颜色，不按正负着色
        plot.setRenderer(new LineAndShapeRenderer(true, true));
        LineAndShapeRenderer renderer = (LineAndShapeRenderer) plot.getRenderer();
        renderer.setSeriesPaint(0, UIConstants.PRIMARY_COLOR);
        renderer.setSeriesStroke(0, new BasicStroke(2f));
        chart.getLegend().setItemFont(UIConstants.CAPTION_FONT);

        ChartPanel chartPanel = new ChartPanel(chart);
        chartPanel.setMouseWheelEnabled(false);
        chartPanel.setPreferredSize(new Dimension(0, 190));
        chartPanel.setBackground(UIConstants.CARD_BG);
        chartHost.add(chartPanel, BorderLayout.CENTER);
    }

    private void updateCoverage(Summary summary, IncomeGapAnalyzer.Result result) {
        StringBuilder sb = new StringBuilder();
        if (summary != null) {
            sb.append("交易分类：").append(summary.periodRecords.size()).append(" 笔流水");
        }
        if (result != null) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(result.accountCount).append(" 个账户 · ").append(result.transactionCount).append(" 笔流水");
            if (result.earliest != null && result.latest != null) {
                sb.append(" · ").append(result.earliest.toLocalDate()).append(" ~ ").append(result.latest.toLocalDate());
            }
            if (!result.hasTaxData) sb.append(" · 未找到个税申报数据");
        }
        coverageLabel.setText(sb.length() == 0 ? "暂无该主体的交易分类结果" : sb.toString());
    }

    // ==================== 两级穿透 ====================

    /** 双击台账单元格：大类列穿透子类构成，年度结余列穿透六个大类构成 */
    private void drillLedgerCell(JTable table, DefaultTableModel model, MouseEvent e) {
        int col = table.columnAtPoint(e.getPoint());
        if (col < 0) return;
        String header = model.getColumnName(table.convertColumnIndexToModel(col));
        String label = String.valueOf(model.getValueAt(table.getSelectedRow(), 0));
        PeriodView view = findView(label);
        if (view == null) return;
        if (header.contains("年度结余") || header.contains("结余")) {
            showTotalComposition(view);
            return;
        }
        String major = majorOfHeader(header);
        if (major != null) showMajorComposition(view, major);
    }

    private static String majorOfHeader(String header) {
        if (header.contains("收入类")) return TransactionCategoryAnalyzer.MAJOR_INCOME;
        if (header.contains("消费类")) return TransactionCategoryAnalyzer.MAJOR_CONSUME;
        if (header.contains("理财")) return TransactionCategoryAnalyzer.MAJOR_WEALTH;
        if (header.contains("贷款类")) return TransactionCategoryAnalyzer.MAJOR_LOAN;
        if (header.contains("资金往来")) return TransactionCategoryAnalyzer.MAJOR_TRANSFER;
        if (header.contains("待核实")) return TransactionCategoryAnalyzer.MAJOR_PENDING;
        return null;
    }

    private PeriodView findView(String label) {
        if (allView != null && allView.label.equals(label)) return allView;
        for (PeriodView view : yearViews) {
            if (view.label.equals(label)) return view;
        }
        for (PeriodView view : monthViews) {
            if (view.label.equals(label)) return view;
        }
        return null;
    }

    /** 第一层：该大类在期间内的子类构成（子类、笔数、转入、转出、净额） */
    private void showMajorComposition(PeriodView view, String major) {
        String[] columns = {"子类", "笔数", "转入(万)", "转出(万)", "净额(万)"};
        DefaultTableModel model = createModel(columns);
        List<String> subs = new ArrayList<>();
        for (String sub : TransactionCategoryAnalyzer.SUB_ORDER) {
            if (!TransactionCategoryAnalyzer.majorOf(sub).equals(major)) continue;
            CellStat cell = view.subCells.get(sub);
            if (cell == null) continue;
            subs.add(sub);
            model.addRow(new Object[]{sub, cell.count,
                    wan(cell.income), wan(cell.expense), wan(cell.net())});
        }
        if (subs.isEmpty()) {
            JOptionPane.showMessageDialog(this, view.label + " 的「" + major + "」没有流水记录。",
                    "子类构成", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        CellStat majorCell = view.major(major);
        model.addRow(new Object[]{"合计", majorCell.count,
                wan(majorCell.income), wan(majorCell.expense), wan(majorCell.net())});

        showTableDialog(view.label + " " + major + " 子类构成", model, 2, 4,
                row -> {
                    if (row < 0 || row >= subs.size()) return;
                    List<PeriodRecord> matched = recordsOf(view, subs.get(row));
                    showRecordDialog(view.label + " " + subs.get(row) + " 明细", matched);
                });
    }

    /** 年度结余列：收入类 − 消费类 − 理财类构成，其余三类仅参考 */
    private void showTotalComposition(PeriodView view) {
        String[] columns = {"大类", "笔数", "转入(万)", "转出(万)", "净额(万)"};
        DefaultTableModel model = createModel(columns);
        for (String major : LEDGER_MAJORS) {
            CellStat cell = view.major(major);
            model.addRow(new Object[]{major, cell.count,
                    wan(cell.income), wan(cell.expense), wan(cell.net())});
        }
        model.addRow(new Object[]{"结余（收入−消费−理财）", "", "", "", wan(view.balance)});

        showTableDialog(view.label + " 结余构成（贷款/资金往来/待核实仅参考）", model, 2, 4, row -> {
            if (row < 0 || row >= LEDGER_MAJORS.length) return;
            showMajorComposition(view, LEDGER_MAJORS[row]);
        });
    }

    private static List<PeriodRecord> recordsOf(PeriodView view, String sub) {
        List<PeriodRecord> matched = new ArrayList<>();
        for (PeriodRecord record : view.records) {
            if (sub.equals(record.sub)) matched.add(record);
        }
        matched.sort((a, b) -> b.amount.compareTo(a.amount));
        return matched;
    }

    /** 第二层：该子类在期间内的逐笔明细，双击定位原始流水 */
    private void showRecordDialog(String title, List<PeriodRecord> records) {
        if (records.isEmpty()) {
            JOptionPane.showMessageDialog(this, title + "：没有记录。", "明细", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        BigDecimal net = BigDecimal.ZERO;
        String[] columns = {"时间", "方向", "对手方", "金额(万)", "摘要"};
        DefaultTableModel model = createModel(columns);
        for (PeriodRecord record : records) {
            String timeText = record.record != null && record.record.time != null
                    ? record.record.time.toString().replace('T', ' ') : "";
            model.addRow(new Object[]{
                    timeText,
                    record.income ? "进账" : "出账",
                    record.counterparty,
                    IncomeGapAnalyzer.wan(record.amount),
                    record.record != null ? record.record.summary : ""
            });
            net = net.add(record.income ? record.amount : record.amount.negate());
        }

        JTable table = new JTable(model);
        TabUIHelper.styleDataTable(table);
        table.getColumnModel().getColumn(3).setCellRenderer(new AmountRenderer());
        applyContentColumnWidths(table, model, 3);

        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(this),
                title + "（" + records.size() + " 笔 · 净额 " + IncomeGapAnalyzer.wan(net) + " 万）",
                Dialog.ModalityType.MODELESS);
        dialog.setLayout(new BorderLayout(0, 6));

        JLabel tip = new JLabel("  双击明细行 → 在汇总流水中定位原始记录");
        tip.setFont(UIConstants.CAPTION_FONT);
        tip.setForeground(UIConstants.TEXT_SECONDARY);
        tip.setBorder(new EmptyBorder(8, 8, 0, 8));
        dialog.add(tip, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(new EmptyBorder(0, 8, 8, 8));
        dialog.add(scroll, BorderLayout.CENTER);

        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() != 2 || table.getSelectedRow() < 0 || penetrateCallback == null) return;
                TransactionRecord record = records.get(table.getSelectedRow()).record;
                List<String> originalRow = record != null ? record.originalRow : null;
                if (originalRow != null) {
                    penetrateCallback.accept(originalRow);
                    dialog.dispose();
                }
            }
        });

        dialog.setSize(880, 440);
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    /**
     * 构成弹窗通用骨架：金额列右对齐，双击行回调行号。
     * @param firstMoneyCol / lastMoneyCol 金额列区间（含）
     */
    private void showTableDialog(String title, DefaultTableModel model,
                                 int firstMoneyCol, int lastMoneyCol, java.util.function.IntConsumer onRowDoubleClick) {
        JTable table = new JTable(model);
        TabUIHelper.styleDataTable(table);
        for (int c = firstMoneyCol; c <= lastMoneyCol && c < model.getColumnCount(); c++) {
            table.getColumnModel().getColumn(c).setCellRenderer(new AmountRenderer());
        }
        applyContentColumnWidths(table, model, lastMoneyCol);

        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(this), title,
                Dialog.ModalityType.MODELESS);
        dialog.setLayout(new BorderLayout());
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(new EmptyBorder(8, 8, 8, 8));
        dialog.add(scroll, BorderLayout.CENTER);

        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && table.getSelectedRow() >= 0) {
                    onRowDoubleClick.accept(table.getSelectedRow());
                }
            }
        });

        dialog.setSize(640, 300);
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    /**
     * 明细弹窗列宽：逐列按「表头文字 / 该列最宽内容」实测，左右各 12px 内边距 + 8px 余量；
     * 金额列额外留 8px 防数字截断；最后一列随窗口吃掉剩余宽度。
     */
    private static void applyContentColumnWidths(JTable table, DefaultTableModel model, int moneyCol) {
        JTableHeader header = table.getTableHeader();
        FontMetrics bodyFm = table.getFontMetrics(UIConstants.TABLE_BODY_FONT);
        FontMetrics headFm = header.getFontMetrics(UIConstants.TABLE_HEADER_FONT);
        int last = model.getColumnCount() - 1;
        for (int c = 0; c < model.getColumnCount(); c++) {
            int need = headFm.stringWidth(model.getColumnName(c)) + 24 + 8;
            for (int r = 0; r < model.getRowCount(); r++) {
                Object value = model.getValueAt(r, c);
                if (value != null) {
                    need = Math.max(need, bodyFm.stringWidth(value.toString()) + 24 + 8);
                }
            }
            if (c == moneyCol) need += 8;
            if (c == last) need = Math.max(need, 120);
            TableColumn column = table.getColumnModel().getColumn(c);
            column.setPreferredWidth(need);
            // 非末列锁死实测最小宽度（时间/数字列不被挤压）；最后一列吸收窗口剩余或不足
            column.setMinWidth(c == last ? 120 : need);
        }
        table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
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

    private JTable createTable(DefaultTableModel model) {
        JTable table = new JTable(model);
        table.setRowHeight(UIConstants.computeRowHeight(UIConstants.SMALL_FONT, 10));
        table.setFillsViewportHeight(false);
        // 列宽随容器自适应铺满，不再留右侧空白
        table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        TabUIHelper.styleDataTable(table);
        lockLeadingColumnWidths(table);
        return table;
    }

    /**
     * 台账列配色：
     * 收入类、年度结余、资金往来、待核实=正绿负红；
     * 消费类、理财净投入、贷款类=正红负绿（正数代表资金流出/占用）。
     */
    private static void applyLedgerRenderers(JTable table) {
        boolean[] positiveGood = {true, false, false, true, false, true, true};
        for (int c = 1; c < table.getColumnCount() && c - 1 < positiveGood.length; c++) {
            table.getColumnModel().getColumn(c).setCellRenderer(new LedgerRenderer(positiveGood[c - 1]));
        }
    }

    /** 台账数字列：斑马纹 + 左对齐 + 按“正数是否有利”着色 */
    private static class LedgerRenderer extends com.bankflow.ui.theme.UIComponents.ZebraCellRenderer {
        private final boolean positiveGood;

        LedgerRenderer(boolean positiveGood) {
            this.positiveGood = positiveGood;
            setHorizontalAlignment(SwingConstants.LEFT);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            if (!isSelected) {
                try {
                    BigDecimal amount = new BigDecimal(String.valueOf(value).replace(",", "").trim());
                    boolean positive = amount.signum() >= 0;
                    c.setForeground(positive == positiveGood
                            ? UIConstants.MONEY_IN_FG : UIConstants.MONEY_OUT_FG);
                } catch (Exception e) {
                    c.setForeground(table.getForeground());
                }
            }
            return c;
        }
    }

    /** 弹窗金额列：斑马纹 + 左对齐 */
    private static class AmountRenderer extends com.bankflow.ui.theme.UIComponents.ZebraCellRenderer {
        AmountRenderer() {
            setHorizontalAlignment(SwingConstants.LEFT);
        }
    }

    /** 台账列宽：按内容收紧、最小宽度可压缩，整体 AUTO_RESIZE 铺满面板，8 列不出现横向滚动 */
    private static void fitLedgerColumns(JTable table) {
        table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        FontMetrics headFm = table.getTableHeader().getFontMetrics(UIConstants.TABLE_HEADER_FONT);
        FontMetrics bodyFm = table.getFontMetrics(UIConstants.TABLE_BODY_FONT);
        for (int c = 0; c < table.getColumnCount(); c++) {
            String header = table.getColumnName(c);
            int need = headFm.stringWidth(header) + 14;
            for (int r = 0; r < table.getRowCount(); r++) {
                Object value = table.getValueAt(r, c);
                if (value != null) {
                    need = Math.max(need, bodyFm.stringWidth(value.toString()) + 14);
                }
            }
            TableColumn column = table.getColumnModel().getColumn(c);
            column.setMinWidth(c == 0 ? 44 : 40);
            column.setPreferredWidth(Math.max(need, c == 0 ? 52 : 56));
        }
    }

    /** 非末列按表头实测锁最小宽度，最后一列吸收窗口剩余宽度 */
    private static void lockLeadingColumnWidths(JTable table) {
        FontMetrics fm = table.getTableHeader().getFontMetrics(UIConstants.TABLE_HEADER_FONT);
        int last = table.getColumnCount() - 1;
        for (int c = 0; c < table.getColumnCount(); c++) {
            TableColumn column = table.getColumnModel().getColumn(c);
            int min = fm.stringWidth(table.getColumnName(c)) + 24;
            if (c == last) min = Math.max(min, 80);
            column.setMinWidth(min);
            column.setPreferredWidth(Math.max(column.getPreferredWidth(), min));
        }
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
        propertyHits = Collections.emptyList();
        vehicleHits = Collections.emptyList();
    }

    /** 万元两位小数；四舍五入后为 0 的负数统一显示为 0.00，避免出现「-0.00」 */
    private static String wan(BigDecimal amount) {
        String text = IncomeGapAnalyzer.wan(amount);
        return "-0.00".equals(text) ? "0.00" : text;
    }

    private static double wanValue(BigDecimal amount) {
        return amount == null ? 0d : amount.doubleValue() / 10000d;
    }

    /** 与 TransactionRecord 的 nameClean 口径一致：去普通空格、全角空格、零宽字符 */
    private static String cleanName(String raw) {
        return raw == null ? "" : raw.replaceAll("[\\s\\u3000\\u200B]", "");
    }
}
