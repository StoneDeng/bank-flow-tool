package com.bankflow.ui.visualization;

import com.bankflow.analysis.IncomeGapAnalyzer;
import com.bankflow.analysis.InternalTransferAnalyzer;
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
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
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
 * 分析主体始终为左侧面板当前选中的目标人员，不随家庭资产页签里的家庭成员列表选择变化。
 */
public class IncomeGapPanel extends JPanel {

    private static final String[] YEAR_COLUMNS = {
            "年份", "工资流水(万)", "个税申报(万)", "消费性支出(万)", "现金支取(万)",
            "理财投入(万)", "理财赎回(万)", "保险支出(万)", "保险收入(万)",
            "资产购置(万)", "不明流入(万)", "未解释差额(万)", "结论"
    };
    private static final int YEAR_GAP_COL = 11;
    /** 年度/月度台账「不明流入」列（两张表同号），tooltip 只加在这一列 */
    private static final int OTHER_INFLOW_COL = 10;
    /** 台账行 → 元级剔除说明（不新增列，只挂 tooltip） */
    private static final String DEDUCTION_TIPS_KEY = "incomeGap.deductionTips";

    private static final String[] MONTH_COLUMNS = {
            "月份", "工资流水(万)", "个税申报(万)", "消费性支出(万)", "现金支取(万)",
            "理财投入(万)", "理财赎回(万)", "保险支出(万)", "保险收入(万)",
            "资产购置(万)", "不明流入(万)", "未解释差额(万)"
    };
    private static final int MONTH_GAP_COL = 11;

    private static final String[] ASSET_COLUMNS = {
            "资产", "登记日期", "成交价(万)", "匹配付款笔数", "匹配付款合计(万)", "判定"
    };

    private final JPanel statCardsPanel;
    private final JPanel chartHost;
    private final DefaultTableModel yearModel;
    private final DefaultTableModel monthModel;
    private final DefaultTableModel propertyModel;
    private final DefaultTableModel vehicleModel;
    private final JTable yearTable;
    private final JTable monthTable;
    private final JLabel coverageLabel;
    /** 顶部一行：剔除口径交代（单行优先，窄窗口折行），不再叙述为资金活动 */
    private final WrapNote deductNote;
    private final JLabel weakPairLink;

    private String currentPerson;
    private IncomeGapAnalyzer.Result lastResult;
    /** 分析层唯一结果（store），分析主体直接复用，不在界面重算 */
    private String authoritativePerson;
    private IncomeGapAnalyzer.Result authoritativeResult;
    /** 当前主体的内部划转结果（纯内存，与收支缺口共用同一份流水） */
    private InternalTransferAnalyzer.Result lastTransfer;
    private Consumer<List<String>> penetrateCallback;

    private Map<String, List<TransactionRecord>> recordsByPerson = Collections.emptyMap();
    /** 每人的薪资对手方归桶明细：人名 → (对手方 → [进账, 出账])。与家庭资产工资同源，保证口径一致 */
    private Map<String, Map<String, BigDecimal[]>> salaryFlowsByPerson = Collections.emptyMap();
    /** 每人的理财对手方归桶明细：人名 → (对手方 → [赎回进账, 申购出账])。与家庭资产理财同源 */
    private Map<String, Map<String, BigDecimal[]>> investFlowsByPerson = Collections.emptyMap();
    private List<TaxIncomeRecord> taxIncomes = Collections.emptyList();
    private List<PropertyRecord> properties = Collections.emptyList();
    private List<VehicleRecord> vehicles = Collections.emptyList();

    public IncomeGapPanel() {
        setLayout(new BorderLayout(0, 8));
        setBackground(UIConstants.PAGE_BG);
        setBorder(new EmptyBorder(8, 0, 0, 0));

        // 顶部：口径说明 + 数据覆盖范围（分析主体跟随左侧家庭成员列表，不再重复展示）
        JPanel filterBar = new JPanel(new BorderLayout(8, 0));
        filterBar.setBackground(UIConstants.PAGE_BG);

        JLabel hintLabel = new JLabel("未解释差额 = 消费性支出 + 现金支取 + 理财净投入 + 资产购置付款 − max(工资流水, 个税申报)；双击年度/月度行穿透不明流入明细");
        hintLabel.setFont(UIConstants.CAPTION_FONT);
        hintLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);
        filterBar.add(hintLabel, BorderLayout.CENTER);

        coverageLabel = new JLabel(" ");
        coverageLabel.setFont(UIConstants.CAPTION_FONT);
        coverageLabel.setForeground(UIConstants.TEXT_SECONDARY);
        filterBar.add(coverageLabel, BorderLayout.EAST);

        // 第二行：剔除口径说明（受影响的"不明流入"在卡片/台账里以"剔前 → 剔后"并列展示）
        deductNote = new WrapNote();
        deductNote.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) {
                deductNote.applyWidth(deductNote.getWidth());
            }
        });

        JPanel internalBar = new JPanel(new BorderLayout(8, 0));
        internalBar.setBackground(UIConstants.PAGE_BG);
        internalBar.add(deductNote, BorderLayout.CENTER);

        JPanel internalLinks = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 0));
        internalLinks.setBackground(UIConstants.PAGE_BG);
        internalLinks.add(linkLabel("剔除构成", () -> showTransferDetail(false)));
        weakPairLink = linkLabel("弱证据明细", () -> showTransferDetail(true));
        internalLinks.add(weakPairLink);
        internalBar.add(internalLinks, BorderLayout.EAST);

        // filterBar 原为页面 NORTH；再套一层竖直容器放第二行，避免挤压 KPI 卡片
        JPanel headerPanel = new JPanel(new BorderLayout(0, 2));
        headerPanel.setBackground(UIConstants.PAGE_BG);
        headerPanel.add(filterBar, BorderLayout.NORTH);
        headerPanel.add(internalBar, BorderLayout.CENTER);
        add(headerPanel, BorderLayout.NORTH);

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

        yearTable = createTable(yearModel, YEAR_GAP_COL);
        monthTable = createTable(monthModel, MONTH_GAP_COL);
        // 列敏感穿透：双击单元格 → 弹出该列对应类别的明细（行=年/月做时间过滤）
        yearTable.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && yearTable.getSelectedRow() >= 0) {
                    drillGapCell(yearTable, yearModel, e);
                }
            }
        });
        monthTable.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && monthTable.getSelectedRow() >= 0) {
                    drillGapCell(monthTable, monthModel, e);
                }
            }
        });
        installDeductionTipRenderer(yearTable);
        installDeductionTipRenderer(monthTable);

        JPanel stack = new JPanel();
        stack.setLayout(new BoxLayout(stack, BoxLayout.Y_AXIS));
        stack.setBackground(UIConstants.PAGE_BG);
        stack.add(statCardsPanel);
        stack.add(strut(8));
        stack.add(section("年度缺口时序（万元）", chartHost));
        stack.add(strut(8));
        stack.add(section("年度收支缺口台账（双击单元格穿透对应类别明细）", wrap(yearTable)));
        stack.add(strut(8));
        stack.add(section("缺口最大的月份（双击单元格穿透对应类别明细）", wrap(monthTable)));
        stack.add(strut(8));
        stack.add(section("房产购置对撞（登记日前后付款流水）", wrap(createTable(propertyModel, -1))));
        stack.add(strut(8));
        stack.add(section("车辆购置对撞（登记日前后付款流水）", wrap(createTable(vehicleModel, -1))));
        stack.add(Box.createVerticalGlue());

        JScrollPane scroll = TabUIHelper.createStyledScrollPane(stack);
        // 外层滚动提速：默认 16 太慢，长台账拖拽体验差
        scroll.getVerticalScrollBar().setUnitIncrement(48);
        add(scroll, BorderLayout.CENTER);
    }

    // ==================== 数据接入 ====================

    /** 仅存数据；若已有当前主体则立即重渲染（家庭成员列表的选中事件可能先于本方法触发） */
    public void setData(Map<String, List<TransactionRecord>> recordsByPerson,
                        Map<String, Map<String, BigDecimal[]>> salaryFlowsByPerson,
                        Map<String, Map<String, BigDecimal[]>> investFlowsByPerson,
                        List<TaxIncomeRecord> taxIncomes,
                        List<PropertyRecord> properties,
                        List<VehicleRecord> vehicles) {
        this.recordsByPerson = recordsByPerson != null ? recordsByPerson : Collections.emptyMap();
        this.salaryFlowsByPerson = salaryFlowsByPerson != null ? salaryFlowsByPerson : Collections.emptyMap();
        this.investFlowsByPerson = investFlowsByPerson != null ? investFlowsByPerson : Collections.emptyMap();
        this.taxIncomes = taxIncomes != null ? taxIncomes : Collections.emptyList();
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

    /** 跟随左侧家庭成员列表切换分析主体（多选取第一人）；null 表示清空 */
    public void showPerson(String person) {
        this.currentPerson = person;
        renderSelectedPerson();
    }

    /** 当前分析主体的审计结果，供概览「查看依据」直接取同源数据 */
    public IncomeGapAnalyzer.Result getLastResult() {
        return lastResult;
    }

    /** 穿透回调：双击不明流入明细行时在汇总流水中定位原始行 */
    public void setPenetrateCallback(Consumer<List<String>> callback) {
        this.penetrateCallback = callback;
    }

    public void clearAll() {
        recordsByPerson = Collections.emptyMap();
        salaryFlowsByPerson = Collections.emptyMap();
        investFlowsByPerson = Collections.emptyMap();
        taxIncomes = Collections.emptyList();
        properties = Collections.emptyList();
        vehicles = Collections.emptyList();
        currentPerson = null;
        lastResult = null;
        resetInternalTransferBar();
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
            resetInternalTransferBar();
            revalidate();
            repaint();
            return;
        }

        // 渲染全链路异常隔离：本页签任何失败都不能沿调用链传播，
        // 否则会中断上层 BankFlowUI 后续的地址碰撞/关联企业数据设置
        try {
            // 只读分析层结果：本页签不再自凑记录集、不再重跑 analyze
            boolean useAuthoritative = authoritativeResult != null && authoritativePerson != null
                    && cleanName(currentPerson).equals(cleanName(authoritativePerson));
            if (!useAuthoritative) {
                coverageLabel.setText("暂无该主体的分析层收支缺口结果");
                statCardsPanel.revalidate();
                chartHost.revalidate();
                revalidate();
                repaint();
                return;
            }
            IncomeGapAnalyzer.Result result = authoritativeResult;
            this.lastResult = result;

            // 内部划转由分析层一并产出，面板不再自行扣减
            this.lastTransfer = result.transfers;
            updateInternalTransferBar();

            fillYearTable(result);
            fillMonthTable(result);
            fillAssetTable(propertyModel, result.propertyHits);
            fillAssetTable(vehicleModel, result.vehicleHits);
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

    /** 注入分析层唯一结果；主体与结果不一致时丢弃，避免串用其他人的数据 */
    public void setAuthoritativeResult(String person, IncomeGapAnalyzer.Result result) {
        if (result != null && result.person != null && person != null
                && !cleanName(person).equals(cleanName(result.person))) {
            result = null;
        }
        this.authoritativePerson = person;
        this.authoritativeResult = result;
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

    private Map<String, BigDecimal[]> lookupSalaryFlows(String person) {
        return lookupCpFlows(salaryFlowsByPerson, person);
    }

    private Map<String, BigDecimal[]> lookupInvestFlows(String person) {
        return lookupCpFlows(investFlowsByPerson, person);
    }

    /** 对手方归桶明细查找：精确命中优先，再按统一清洗口径兜底 */
    private static Map<String, BigDecimal[]> lookupCpFlows(Map<String, Map<String, BigDecimal[]>> source,
                                                           String person) {
        Map<String, BigDecimal[]> exact = source.get(person);
        if (exact != null) return exact;
        String key = cleanName(person);
        for (Map.Entry<String, Map<String, BigDecimal[]>> e : source.entrySet()) {
            if (e.getKey().equals(person) || cleanName(e.getKey()).equals(key)) return e.getValue();
        }
        return Collections.emptyMap();
    }

    private void fillYearTable(IncomeGapAnalyzer.Result result) {
        Map<Integer, String> tips = new HashMap<>();
        for (IncomeGapAnalyzer.GapRow row : result.years) {
            yearModel.addRow(new Object[]{
                    row.label(),
                    IncomeGapAnalyzer.wan(row.salaryFlow),
                    IncomeGapAnalyzer.wan(row.taxIncome),
                    IncomeGapAnalyzer.wan(row.consumption),
                    IncomeGapAnalyzer.wan(row.cashWithdraw),
                    IncomeGapAnalyzer.wan(row.investBuy),
                    IncomeGapAnalyzer.wan(row.investRedeem),
                    IncomeGapAnalyzer.wan(row.insuranceBuy),
                    IncomeGapAnalyzer.wan(row.insuranceRedeem),
                    IncomeGapAnalyzer.wan(row.assetPurchase),
                    otherInflowText(row.otherInflow, row.internalInflow),
                    IncomeGapAnalyzer.wan(row.gap()),
                    row.gap().compareTo(BigDecimal.ZERO) > 0 ? "存在缺口" : "可解释"
            });
            String tip = deductionTooltip(row.otherInflow, row.internalInflow, row.internalCount);
            if (tip != null) tips.put(yearModel.getRowCount() - 1, tip);
        }
        yearTable.putClientProperty(DEDUCTION_TIPS_KEY, tips);
    }

    private void fillMonthTable(IncomeGapAnalyzer.Result result) {
        List<IncomeGapAnalyzer.GapRow> rows = new ArrayList<>(result.months);
        rows.sort((a, b) -> b.gap().compareTo(a.gap()));
        int limit = Math.min(rows.size(), 10);
        Map<Integer, String> tips = new HashMap<>();
        for (int i = 0; i < limit; i++) {
            IncomeGapAnalyzer.GapRow row = rows.get(i);
            monthModel.addRow(new Object[]{
                    row.label(),
                    IncomeGapAnalyzer.wan(row.salaryFlow),
                    IncomeGapAnalyzer.wan(row.taxIncome),
                    IncomeGapAnalyzer.wan(row.consumption),
                    IncomeGapAnalyzer.wan(row.cashWithdraw),
                    IncomeGapAnalyzer.wan(row.investBuy),
                    IncomeGapAnalyzer.wan(row.investRedeem),
                    IncomeGapAnalyzer.wan(row.insuranceBuy),
                    IncomeGapAnalyzer.wan(row.insuranceRedeem),
                    IncomeGapAnalyzer.wan(row.assetPurchase),
                    otherInflowText(row.otherInflow, row.internalInflow),
                    IncomeGapAnalyzer.wan(row.gap())
            });
            String tip = deductionTooltip(row.otherInflow, row.internalInflow, row.internalCount);
            if (tip != null) tips.put(monthModel.getRowCount() - 1, tip);
        }
        monthTable.putClientProperty(DEDUCTION_TIPS_KEY, tips);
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
        // 剔除 = 对划 + 理财流入（保险不扣）：旧值（剔前）与新值（剔后）并列，不静默改数
        BigDecimal otherInflow = result.totalOtherInflow();
        BigDecimal deductedInflow = result.totalInternalInflow();
        BigDecimal otherInflowAfter = result.totalOtherInflowNet();
        JPanel otherInflowCard = statCard("不明流入合计（剔前→剔后）",
                IncomeGapAnalyzer.wan(otherInflow) + " → " + IncomeGapAnalyzer.wan(otherInflowAfter) + " 万",
                UIConstants.WARNING_COLOR);
        otherInflowCard.setToolTipText("剔前含对划/理财流入；剔后已扣内部划转流入 "
                + InternalTransferAnalyzer.formatAmount(deductedInflow) + " 元"
                + (lastTransfer != null
                        ? "（对划 " + lastTransfer.pairCount() + " 笔 / "
                          + InternalTransferAnalyzer.formatAmount(lastTransfer.pairInflowTotal(0)) + " 元）。保险 "
                          + lastTransfer.insuranceInflowCount(0) + " 笔 / "
                          + InternalTransferAnalyzer.formatAmount(lastTransfer.insuranceInflowTotal(0))
                          + " 元单列待复核、未扣。" : "。")
                + "双击台账单元格可穿透对应类别明细");
        statCardsPanel.add(otherInflowCard);
        String maxMonth = result.maxGapMonth == null ? "无"
                : result.maxGapMonth.label() + "（" + IncomeGapAnalyzer.wan(result.maxGapMonth.gap()) + " 万）";
        statCardsPanel.add(statCard("最大缺口月份", maxMonth, UIConstants.TAG_PURPLE_FG));
    }

    // ==================== 内部划转展示 ====================

    /** 台账"不明流入"单元格：有剔除时显示"剔前 → 剔后"，否则保持原值（不静默改数） */
    private static String otherInflowText(BigDecimal before, BigDecimal deducted) {
        if (deducted == null || deducted.compareTo(BigDecimal.ZERO) == 0) {
            return IncomeGapAnalyzer.wan(before);
        }
        return IncomeGapAnalyzer.wan(before) + " → " + IncomeGapAnalyzer.wan(before.subtract(deducted));
    }

    /**
     * 元级 tooltip：万元两位小数下剔前/剔后显示相同时，用元级数字证明"确实扣了钱"。
     * 只在剔除额非 0 时生成；台账不新增列。
     */
    private static String deductionTooltip(BigDecimal before, BigDecimal deducted, Integer count) {
        if (deducted == null || deducted.signum() == 0) return null;
        int n = count != null ? count : 0;
        return "剔前 " + InternalTransferAnalyzer.formatAmount(before) + " 元；剔后 "
                + InternalTransferAnalyzer.formatAmount(before.subtract(deducted)) + " 元；剔除 "
                + InternalTransferAnalyzer.formatAmount(deducted) + " 元（" + n
                + " 笔，本人对划/理财申赎已从不明流入扣除）";
    }

    private void resetInternalTransferBar() {
        lastTransfer = null;
        deductNote.setText(" ");
        weakPairLink.setText(" ");
    }

    private void updateInternalTransferBar() {
        if (lastTransfer == null) {
            resetInternalTransferBar();
            return;
        }
        int sinceYear = InternalTransferAnalyzer.ALIGN_START_YEAR;
        deductNote.setText("已剔除：本人账户对划 "
                + lastTransfer.pairCount() + " 笔 / "
                + InternalTransferAnalyzer.formatAmount(lastTransfer.pairInflowTotal(0)) + " 元"
                + "（含同卡对倒 " + lastTransfer.sameAccountPairCount() + " 笔 / "
                + InternalTransferAnalyzer.formatAmount(lastTransfer.sameAccountPairInflowTotal(0)) + " 元；"
                + sinceYear + " 年起 " + lastTransfer.pairCount(sinceYear) + " 笔 / "
                + InternalTransferAnalyzer.formatAmount(lastTransfer.pairInflowTotal(sinceYear)) + " 元；"
                + "弱证据 " + lastTransfer.weakPairCount() + " 对 / "
                + InternalTransferAnalyzer.formatAmount(lastTransfer.weakInflowTotal()) + " 元）"
                + "、理财申赎 " + lastTransfer.wealthInflowCount(0) + " 笔 / "
                + InternalTransferAnalyzer.formatAmount(lastTransfer.wealthInflowTotal(0)) + " 元"
                + "（" + sinceYear + " 年起 " + lastTransfer.wealthInflowCount(sinceYear) + " 笔 / "
                + InternalTransferAnalyzer.formatAmount(lastTransfer.wealthInflowTotal(sinceYear)) + " 元）"
                + "；保险 " + lastTransfer.insuranceInflowCount(0) + " 笔 / "
                + InternalTransferAnalyzer.formatAmount(lastTransfer.insuranceInflowTotal(0))
                + " 元单列待复核、未计入剔除。");
        weakPairLink.setText("弱证据明细");
    }

    /** 内部划转/弱证据明细：同一弹窗，弱证据只是加了过滤，不新开页签 */
    private void showTransferDetail(boolean weakOnly) {
        if (lastTransfer == null || lastTransfer.getPairs().isEmpty()) {
            JOptionPane.showMessageDialog(this, "当前主体没有内部划转记录。",
                    weakOnly ? "弱证据对划" : "内部划转明细", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        List<InternalTransferAnalyzer.TransferPair> pairs = new ArrayList<>();
        for (InternalTransferAnalyzer.TransferPair pair : lastTransfer.getPairs()) {
            if (!weakOnly || pair.weak) pairs.add(pair);
        }
        if (pairs.isEmpty()) {
            JOptionPane.showMessageDialog(this, "当前主体没有弱证据对划。",
                    "弱证据对划", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        pairs.sort((a, b) -> b.amount().compareTo(a.amount()));

        BigDecimal total = BigDecimal.ZERO;
        for (InternalTransferAnalyzer.TransferPair pair : pairs) total = total.add(pair.amount());

        String[] cols = {"入账时间", "金额(元)", "出账账号", "入账账号", "证据", "同额候选", "行号(出/入)"};
        DefaultTableModel model = new DefaultTableModel(cols, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        for (InternalTransferAnalyzer.TransferPair pair : pairs) {
            model.addRow(new Object[]{
                    pair.in.time != null ? pair.in.time.toString().replace('T', ' ') : "—",
                    InternalTransferAnalyzer.formatAmount(pair.amount()),
                    maskAccount(pair.out.account),
                    maskAccount(pair.in.account),
                    pair.weak ? "弱（双方对手账号均空）" : "强",
                    pair.candidateCount > 1 ? pair.candidateCount + "（择优）" : "唯一",
                    pair.outRow() + 1 + " / " + (pair.inRow() + 1)
            });
        }

        JTable table = new JTable(model);
        TabUIHelper.styleDataTable(table);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);

        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(this),
                (weakOnly ? "弱证据对划" : "内部划转明细") + "（" + pairs.size() + " 对 · "
                        + InternalTransferAnalyzer.formatAmount(total) + " 元）",
                Dialog.ModalityType.MODELESS);
        dialog.setLayout(new BorderLayout(0, 6));

        JLabel tip = new JLabel("  双击明细行 → 在汇总流水中定位出账原始记录；账号仅显示后四位；行号按数据行（不含表头）");
        tip.setFont(UIConstants.CAPTION_FONT);
        tip.setForeground(UIConstants.TEXT_SECONDARY);
        tip.setBorder(new EmptyBorder(8, 8, 0, 8));
        dialog.add(tip, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(new EmptyBorder(0, 8, 8, 8));
        dialog.add(scroll, BorderLayout.CENTER);

        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && table.getSelectedRow() >= 0 && penetrateCallback != null) {
                    InternalTransferAnalyzer.TransferPair pair = pairs.get(table.getSelectedRow());
                    if (pair.out.originalRow != null) {
                        penetrateCallback.accept(pair.out.originalRow);
                        dialog.dispose();
                    }
                }
            }
        });

        dialog.setSize(900, 440);
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    /** 账号脱敏：只保留后四位（界面不出现完整账号） */
    private static String maskAccount(String account) {
        if (account == null || account.trim().isEmpty()) return "—";
        String s = account.trim();
        return s.length() <= 4 ? s : "****" + s.substring(s.length() - 4);
    }

    private JLabel linkLabel(String text, Runnable action) {
        JLabel label = new JLabel(text);
        label.setFont(UIConstants.CAPTION_FONT);
        label.setForeground(UIConstants.PRIMARY_COLOR);
        label.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        label.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                action.run();
            }
        });
        return label;
    }

    /**
     * 顶部口径说明：宽窗口一行、窄窗口自动折行；
     * 高度按当前宽度实算，避免 BorderLayout 下文字被裁切。
     */
    private static class WrapNote extends JTextArea {
        private int appliedWidth = -1;

        WrapNote() {
            super(" ");
            setEditable(false);
            setLineWrap(true);
            setWrapStyleWord(true);
            setOpaque(false);
            setFocusable(false);
            setBorder(null);
            setFont(UIConstants.CAPTION_FONT);
            setForeground(UIConstants.TEXT_SECONDARY);
        }

        void applyWidth(int width) {
            int w = Math.max(120, width);
            if (w == appliedWidth) return;
            appliedWidth = w;
            setSize(w, Short.MAX_VALUE);
            revalidate();
            repaint();
        }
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

    // ==================== 列敏感穿透 ====================

    /** 双击缺口台账单元格：按列名路由到对应类别的明细弹窗 */
    private void drillGapCell(JTable table, DefaultTableModel model, MouseEvent e) {
        int col = table.columnAtPoint(e.getPoint());
        if (col < 0) return;
        String header = model.getColumnName(table.convertColumnIndexToModel(col));
        String label = String.valueOf(model.getValueAt(table.getSelectedRow(), 0));
        if (header.contains("工资流水")) showCategoryDetail(label, IncomeGapAnalyzer.CAT_SALARY, "工资流水明细（含冲减出账）");
        else if (header.contains("消费性支出")) showCategoryDetail(label, IncomeGapAnalyzer.CAT_CONSUMPTION, "消费性支出明细");
        else if (header.contains("现金支取")) showCategoryDetail(label, IncomeGapAnalyzer.CAT_CASH, "现金支取明细");
        else if (header.contains("理财投入")) showCategoryDetail(label, IncomeGapAnalyzer.CAT_INVEST_BUY, "理财申购明细");
        else if (header.contains("理财赎回")) showCategoryDetail(label, IncomeGapAnalyzer.CAT_INVEST_REDEEM, "理财赎回明细");
        else if (header.contains("保险")) showCategoryDetail(label, IncomeGapAnalyzer.CAT_INSURANCE, "保险明细（保费支出 / 理赔退保流入）");
        else if (header.contains("不明流入")) showCategoryDetail(label, IncomeGapAnalyzer.CAT_OTHER_IN, "不明流入明细");
        else if (header.contains("资产购置")) showAssetPaymentDetail(label);
        else if (header.contains("个税申报")) {
            JOptionPane.showMessageDialog(this, "个税为申报静态数据，无对应流水可穿透。",
                    "个税申报", JOptionPane.INFORMATION_MESSAGE);
        }
        // 未解释差额/结论/年份列为复合汇总，不做穿透
    }

    /** 解析行标签（"2023" / "2023-05"）为年月；解析失败返回 false */
    private static boolean parseLabel(String label, int[] out) {
        try {
            if (label.contains("-")) {
                String[] parts = label.split("-");
                out[0] = Integer.parseInt(parts[0]);
                out[1] = Integer.parseInt(parts[1]);
            } else {
                out[0] = Integer.parseInt(label.trim());
                out[1] = 0;
            }
            return true;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    /**
     * 双击单元格：弹出该期间指定类别的交易明细（金额降序），双击明细行可在汇总流水中定位。
     * @param category IncomeGapAnalyzer.CAT_*
     */
    private void showCategoryDetail(String label, int category, String title) {
        if (lastResult == null) return;
        int[] ym = new int[2];
        if (!parseLabel(label, ym)) return;

        List<IncomeGapAnalyzer.CategoryEntry> matched = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (IncomeGapAnalyzer.CategoryEntry entry : lastResult.entries) {
            if (entry.category != category || entry.time == null) continue;
            if (entry.time.getYear() != ym[0]) continue;
            if (ym[1] > 0 && entry.time.getMonthValue() != ym[1]) continue;
            matched.add(entry);
            total = total.add(entry.income ? entry.amount : entry.amount.negate());
        }
        if (matched.isEmpty()) {
            JOptionPane.showMessageDialog(this, label + " 没有该类别记录。", title, JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        matched.sort((a, b) -> b.amount.compareTo(a.amount));

        String[] cols = {"时间", "方向", "对手方", "金额(万)", "银行", "摘要"};
        DefaultTableModel model = new DefaultTableModel(cols, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        for (IncomeGapAnalyzer.CategoryEntry entry : matched) {
            model.addRow(new Object[]{
                    entry.time.toString().replace('T', ' '),
                    entry.income ? "进账" : "出账",
                    entry.counterparty,
                    IncomeGapAnalyzer.wan(entry.amount),
                    entry.bank,
                    entry.summary
            });
        }
        showEntryDialog(label, title, model, matched.size(), total, 3, matched, e -> e.originalRow);
    }

    /** 资产购置列穿透：该期间对撞命中的付款流水 */
    private void showAssetPaymentDetail(String label) {
        if (lastResult == null) return;
        int[] ym = new int[2];
        if (!parseLabel(label, ym)) return;

        List<Object[]> matched = new ArrayList<>();    // [0]=AssetPayment, [1]=资产标签
        BigDecimal total = BigDecimal.ZERO;
        List<IncomeGapAnalyzer.AssetHit> allHits = new ArrayList<>();
        allHits.addAll(lastResult.propertyHits);
        allHits.addAll(lastResult.vehicleHits);
        for (IncomeGapAnalyzer.AssetHit hit : allHits) {
            for (IncomeGapAnalyzer.AssetPayment pay : hit.payments) {
                if (pay.time == null) continue;
                if (pay.time.getYear() != ym[0]) continue;
                if (ym[1] > 0 && pay.time.getMonthValue() != ym[1]) continue;
                matched.add(new Object[]{pay, hit.assetType + "：" + hit.assetName});
                total = total.add(pay.amount);
            }
        }
        if (matched.isEmpty()) {
            JOptionPane.showMessageDialog(this, label + " 没有对撞命中的资产付款。", "资产购置付款明细",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        matched.sort((a, b) -> ((IncomeGapAnalyzer.AssetPayment) b[0]).amount
                .compareTo(((IncomeGapAnalyzer.AssetPayment) a[0]).amount));

        String[] cols = {"资产", "时间", "对手方", "金额(万)", "银行", "摘要"};
        DefaultTableModel model = new DefaultTableModel(cols, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        for (Object[] m : matched) {
            IncomeGapAnalyzer.AssetPayment pay = (IncomeGapAnalyzer.AssetPayment) m[0];
            model.addRow(new Object[]{
                    m[1],
                    pay.time.toString().replace('T', ' '),
                    pay.counterparty,
                    IncomeGapAnalyzer.wan(pay.amount),
                    pay.bank,
                    pay.summary
            });
        }
        showEntryDialog(label, "资产购置付款明细（对撞命中）", model, matched.size(), total, 3, matched,
                m -> ((IncomeGapAnalyzer.AssetPayment) m[0]).originalRow);
    }

    /**
     * 明细弹窗通用骨架。
     * @param moneyCol 金额列（套金额渲染器）
     * @param rowOf    行 → 汇总流水原始记录（用于双击穿透定位）
     */
    private <T> void showEntryDialog(String label, String title, DefaultTableModel model,
                                     int count, BigDecimal total, int moneyCol, List<T> entries,
                                     java.util.function.Function<T, List<String>> rowOf) {
        JTable table = new JTable(model);
        TabUIHelper.styleDataTable(table);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        table.getColumnModel().getColumn(moneyCol).setCellRenderer(new MoneyRenderer());

        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(this),
                label + " " + title + "（" + count + " 笔 · 净额 " + IncomeGapAnalyzer.wan(total) + " 万）",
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
                if (e.getClickCount() == 2 && table.getSelectedRow() >= 0 && penetrateCallback != null) {
                    T entry = entries.get(table.getSelectedRow());
                    List<String> originalRow = entry != null ? rowOf.apply(entry) : null;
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
     * 「不明流入」列的 tooltip：万元两位小数下箭头两侧显示相同时，
     * 仍可在浮层里看到元级的剔前/剔后/剔除额与剔除笔数。不新增列、不改列宽。
     */
    private static void installDeductionTipRenderer(JTable table) {
        if (table.getColumnCount() <= OTHER_INFLOW_COL) return;
        DefaultTableCellRenderer renderer = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                           boolean hasFocus, int row, int column) {
                Component c = super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
                String tip = null;
                Object tips = table.getClientProperty(DEDUCTION_TIPS_KEY);
                if (tips instanceof Map) {
                    Object text = ((Map<?, ?>) tips).get(table.convertRowIndexToModel(row));
                    if (text != null) tip = text.toString();
                }
                setToolTipText(tip);
                return c;
            }
        };
        table.getColumnModel().getColumn(OTHER_INFLOW_COL).setCellRenderer(renderer);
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
        yearTable.putClientProperty(DEDUCTION_TIPS_KEY, Collections.emptyMap());
        monthTable.putClientProperty(DEDUCTION_TIPS_KEY, Collections.emptyMap());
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
