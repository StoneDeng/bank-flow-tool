package com.bankflow.ui.visualization;

import com.bankflow.analysis.FundBurstAnalyzer;
import com.bankflow.analysis.FundFlowAnalyzer;
import com.bankflow.analysis.FundFlowAnalyzer.FundPath;
import com.bankflow.config.AppConfig;
import com.bankflow.model.BurstPeriod;
import com.bankflow.model.TransactionRecord;
import com.bankflow.ui.UIConstants;
import com.bankflow.ui.theme.RoundedLineBorder;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * 企业「资金爆发期」子页签。
 * <p>
 * 不按月平摊，而是以事件驱动：把相邻大额进账聚成若干段爆发期，
 * 每段给出进账额、笔数、净额、主要对手方，以及进账后当日/3 日内转出占比（过账特征）；
 * 选中某段后下钻该段大额进账追出的上下游资金链路。
 */
public class FundBurstPanel extends JPanel {

    private static final java.time.format.DateTimeFormatter DAY =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private static final String[] THRESHOLD_LABELS = {"自适应", "20 万", "50 万", "100 万"};
    private static final BigDecimal[] THRESHOLDS = {
            null, new BigDecimal("200000"), new BigDecimal("500000"), new BigDecimal("1000000")
    };
    /** 默认口径档位（50 万）：该档计算结果同时复用给「时间碰撞」页签 */
    private static final int DEFAULT_THRESHOLD_INDEX = 2;

    /** 链路锚点按最低口径计算，保证切换任意大额口径后事件内都能下钻到链路 */
    private static final BigDecimal FLOW_ANCHOR = new BigDecimal("200000");
    private static final int FLOW_DEPTH = 3;
    /** 企业跨月结算常见，追踪窗口比人员（30天）放宽 */
    private static final int FLOW_WINDOW_DAYS = 90;
    /** 超过该步数多为资金池反复堆叠的噪音链 */
    private static final int FLOW_MAX_STEPS = 10;

    private String subjectName;
    private List<TransactionRecord> transactions = new ArrayList<>();

    private final JLabel countLabel;
    private final JTextArea captionArea;
    private final JComboBox<String> thresholdBox;
    private final JLabel emptyLabel;
    private final JLabel detailTitleLabel;
    private final JPanel content = new JPanel(new CardLayout());
    private final PeriodTableModel periodModel = new PeriodTableModel();
    private final JTable periodTable = new JTable(periodModel);
    private final FundFlowTrackingPanel flowPanel = new FundFlowTrackingPanel(true);

    // 资金链路：全量流水用于跨主体追踪，按企业主体异步计算
    private List<FundPath> allPaths = new ArrayList<>();
    private List<TransactionRecord> globalRecords;
    private String flowSubject;
    private String computedSubject;
    private List<TransactionRecord> computedRecords;
    /** 正在后台计算的主体与流水，用于拦住重复启动 */
    private String computingSubject;
    private List<TransactionRecord> computingRecords;
    private SwingWorker<List<FundPath>, Void> flowWorker;
    /** 主体切换防抖定时器：等 250ms 无新点选后再启动后台链路分析 */
    private javax.swing.Timer flowStartTimer;
    private boolean flowComputing;
    /** 爆发期后台计算任务（连续推送流水/切换口径时取消上一次） */
    private SwingWorker<List<BurstPeriod>, Void> burstWorker;
    /** 默认 50 万口径的爆发期计算结果监听（「时间碰撞」页签复用，避免同一批流水算两遍） */
    private Consumer<List<BurstPeriod>> burstShareListener;

    public FundBurstPanel() {
        setLayout(new BorderLayout(0, UIConstants.SPACING_SM));
        setBackground(UIConstants.PAGE_BG);
        setBorder(BorderFactory.createEmptyBorder(UIConstants.SPACING_MD, UIConstants.SPACING_MD,
                UIConstants.SPACING_MD, UIConstants.SPACING_MD));

        // ---------- 顶部标题条 ----------
        thresholdBox = new JComboBox<>(THRESHOLD_LABELS);
        thresholdBox.setSelectedIndex(DEFAULT_THRESHOLD_INDEX);
        thresholdBox.setFont(UIConstants.SMALL_FONT);
        thresholdBox.addActionListener(e -> {
            updateCaption();
            recompute();
        });

        countLabel = new JLabel("0 段");
        countLabel.setFont(UIConstants.SMALL_FONT);
        countLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);

        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(UIConstants.SECTION_BG);
        header.setBorder(BorderFactory.createCompoundBorder(
                new RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_SM),
                BorderFactory.createEmptyBorder(6, 14, 6, 14)));

        JLabel title = new JLabel("资金爆发期");
        title.setFont(UIConstants.SUBTITLE_FONT);
        title.setForeground(UIConstants.TEXT_PRIMARY);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setOpaque(false);
        JLabel thresholdLabel = new JLabel("大额口径");
        thresholdLabel.setFont(UIConstants.SMALL_FONT);
        thresholdLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);
        right.add(thresholdLabel);
        right.add(thresholdBox);
        right.add(countLabel);

        header.add(title, BorderLayout.WEST);
        header.add(right, BorderLayout.EAST);
        // BoxLayout 混合对齐方向（0.5/0.0）会把靠左组件往右推，必须统一为 LEFT
        header.setAlignmentX(Component.LEFT_ALIGNMENT);

        captionArea = new JTextArea();
        captionArea.setFont(UIConstants.CAPTION_FONT);
        captionArea.setForeground(UIConstants.TEXT_PLACEHOLDER);
        captionArea.setLineWrap(true);
        captionArea.setWrapStyleWord(true);
        captionArea.setEditable(false);
        captionArea.setOpaque(false);
        captionArea.setFocusable(false);
        captionArea.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel north = new JPanel();
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        north.setBackground(UIConstants.PAGE_BG);
        north.add(header);
        north.add(Box.createVerticalStrut(6));
        // JTextArea 直接放 BoxLayout 宽度计算不可靠，用 BorderLayout 撑满整行保证靠左
        JPanel captionWrap = new JPanel(new BorderLayout());
        captionWrap.setOpaque(false);
        captionWrap.setAlignmentX(Component.LEFT_ALIGNMENT);
        captionWrap.add(captionArea, BorderLayout.CENTER);
        north.add(captionWrap);
        add(north, BorderLayout.NORTH);

        // ---------- 上方爆发期表 + 下方资金链路 ----------
        styleTable(periodTable, new PeriodRenderer());
        periodTable.getColumnModel().getColumn(0).setPreferredWidth(170);
        periodTable.getColumnModel().getColumn(1).setPreferredWidth(110);
        periodTable.getColumnModel().getColumn(2).setPreferredWidth(60);
        periodTable.getColumnModel().getColumn(3).setPreferredWidth(110);
        periodTable.getColumnModel().getColumn(4).setPreferredWidth(80);
        periodTable.getColumnModel().getColumn(5).setPreferredWidth(90);
        periodTable.getColumnModel().getColumn(6).setPreferredWidth(80);
        periodTable.getColumnModel().getColumn(7).setPreferredWidth(100);
        periodTable.getColumnModel().getColumn(8).setPreferredWidth(80);
        periodTable.getColumnModel().getColumn(9).setPreferredWidth(240);
        periodTable.getColumnModel().getColumn(10).setPreferredWidth(80);
        periodTable.getColumnModel().getColumn(11).setPreferredWidth(70);
        periodTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) refreshChain();
        });

        // 事件已限定范围，链路表按全部风险等级展示
        detailTitleLabel = new JLabel("所选区间 · 上下游资金链路");
        detailTitleLabel.setFont(UIConstants.SUBTITLE_FONT);
        detailTitleLabel.setForeground(UIConstants.TEXT_PRIMARY);

        JPanel topCard = buildCard("爆发期一览", null, wrap(periodTable));
        JPanel bottomCard = buildCard(null, detailTitleLabel, flowPanel);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, topCard, bottomCard);
        split.setResizeWeight(0.38);
        split.setDividerSize(6);
        split.setBorder(null);
        split.setBackground(UIConstants.PAGE_BG);

        emptyLabel = new JLabel("", SwingConstants.CENTER);
        emptyLabel.setFont(UIConstants.LABEL_FONT);
        emptyLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);

        content.setBackground(UIConstants.PAGE_BG);
        content.add(split, "table");
        content.add(emptyLabel, "empty");
        add(content, BorderLayout.CENTER);

        updateCaption();
        clearAll();
    }

    /** 由 VisualizationPanel 在切换主体时推送主体名（仅用于空态文案） */
    public void setSubject(String subjectName) {
        this.subjectName = subjectName;
        emptyLabel.setText(emptyText());
    }

    /** 由 VisualizationPanel 推送当前主体的本方流水 */
    public void setTransactions(List<TransactionRecord> list) {
        this.transactions = list != null ? list : new ArrayList<>();
        recompute();
    }

    /** 默认 50 万口径的爆发期结果监听：「时间碰撞」页签复用同一次计算，避免同一批流水算两遍 */
    public void setBurstShareListener(Consumer<List<BurstPeriod>> listener) {
        this.burstShareListener = listener;
    }

    /** 资金链路明细双击 → 定位到汇总流水 */
    public void setLocateCallback(Consumer<FundFlowAnalyzer.Transaction> callback) {
        flowPanel.setLocateCallback(callback);
    }

    /**
     * 推送资金链路计算所需的全局流水与当前企业主体。
     * 仅当主体变化（或流水被重新分析）时后台重算一次，切换大额口径不重算链路。
     */
    public void setFundFlowSource(List<TransactionRecord> globalRecords, String subject) {
        this.globalRecords = globalRecords;
        this.flowSubject = subject;
        if (subject == null || subject.trim().isEmpty()
                || globalRecords == null || globalRecords.isEmpty()) {
            cancelFlowWorker();
            computedSubject = null;
            computedRecords = null;
            computingSubject = null;
            computingRecords = null;
            allPaths = new ArrayList<>();
            flowComputing = false;
            flowPanel.clearAll();
            refreshChain();
            return;
        }
        if (subject.equals(computedSubject) && globalRecords == computedRecords) return;
        // 正在算同一主体同一批流水时不重启，避免把已跑一半的后台任务取消重来
        if (flowComputing && subject.equals(computingSubject) && globalRecords == computingRecords) return;
        scheduleFlowAnalysis(subject);
    }

    /**
     * 防抖启动：连续快速切换主体时，只对最后一次点选启动后台全链分析。
     * 原实现每点一次就起一个 SwingWorker，而被取消的任务（走得是 94 万行索引构建）
     * 不会立刻停下，多个任务叠加会把 CPU 占满，反过来拖慢 EDT，表现为越点越卡。
     */
    private void scheduleFlowAnalysis(final String subject) {
        if (flowStartTimer != null) flowStartTimer.stop();
        flowStartTimer = new javax.swing.Timer(250, e -> {
            flowStartTimer = null;
            startFlowAnalysis(subject);
        });
        flowStartTimer.setRepeats(false);
        flowStartTimer.start();
    }

    public void clearAll() {
        cancelFlowWorker();
        if (burstWorker != null && !burstWorker.isDone()) burstWorker.cancel(true);
        subjectName = null;
        transactions = new ArrayList<>();
        globalRecords = null;
        flowSubject = null;
        computedSubject = null;
        computedRecords = null;
        computingSubject = null;
        computingRecords = null;
        allPaths = new ArrayList<>();
        flowComputing = false;
        periodModel.setRows(null);
        countLabel.setText("0 段");
        detailTitleLabel.setText("所选区间 · 上下游资金链路");
        emptyLabel.setText(emptyText());
        flowPanel.clearAll();
        showCards(false);
    }

    // ==================== 内部逻辑 ====================

    /** 按选中爆发期下钻：只展示该区间内大额进账锚点追出的链路 */
    private void refreshChain() {
        int row = periodTable.getSelectedRow();
        if (row < 0 || row >= periodModel.getRowCount() || periodModel.getRow(row) == null) {
            flowPanel.update(new ArrayList<>(), flowSubject != null ? flowSubject : subjectName);
            detailTitleLabel.setText("所选区间 · 上下游资金链路");
            return;
        }
        BurstPeriod period = periodModel.getRow(row);
        List<FundPath> matched = new ArrayList<>();
        for (FundPath path : allPaths) {
            if (anchoredInEvent(path, period)) matched.add(path);
        }
        matched.sort((a, b) -> Double.compare(b.getPathScore(), a.getPathScore()));
        flowPanel.update(matched, flowSubject != null ? flowSubject : subjectName);
        detailTitleLabel.setText("所选区间 · 上下游资金链路"
                + (flowComputing ? "（链路计算中…）" : "（" + matched.size() + " 条）"));
    }

    /** 判断链路锚点（目标企业的进账步）是否落在爆发期区间内 */
    private boolean anchoredInEvent(FundPath path, BurstPeriod period) {
        if (path == null || path.getSteps() == null || period == null) return false;
        String subject = flowSubject != null ? flowSubject : subjectName;
        if (subject == null) return false;
        LocalDateTime start = period.getStart().atStartOfDay();
        LocalDateTime end = period.getEnd().atTime(23, 59, 59);
        for (FundFlowAnalyzer.Transaction t : path.getSteps()) {
            if (t == null || t.time == null) continue;
            boolean inflow = t.debitCredit != null && t.debitCredit.contains("进");
            if (inflow && sameName(t.name, subject)
                    && !t.time.isBefore(start) && !t.time.isAfter(end)) {
                return true;
            }
        }
        return false;
    }

    private void startFlowAnalysis(final String subject) {
        cancelFlowWorker();
        allPaths = new ArrayList<>();
        flowComputing = true;
        final List<TransactionRecord> source = globalRecords;
        computingSubject = subject;
        computingRecords = source;
        detailTitleLabel.setText("所选区间 · 上下游资金链路（计算中…）");
        flowPanel.clearAll();

        SwingWorker<List<FundPath>, Void> worker = new SwingWorker<List<FundPath>, Void>() {
            @Override
            protected List<FundPath> doInBackground() {
                // 空对手方无法定位，计入链路只会产生大量伪断链，先剔除
                List<TransactionRecord> usable = new ArrayList<>(source.size());
                for (TransactionRecord r : source) {
                    if (r == null) continue;
                    String cp = r.getCounterparty();
                    if (cp == null || cp.trim().isEmpty()) continue;
                    usable.add(r);
                }
                FundFlowAnalyzer analyzer = new FundFlowAnalyzer();
                analyzer.setTrackWindowDays(FLOW_WINDOW_DAYS);
                List<FundPath> raw = analyzer.analyzeFullChainFromRecords(
                        usable, subject, FLOW_DEPTH, FLOW_ANCHOR);
                List<FundPath> kept = new ArrayList<>();
                if (raw != null) {
                    for (FundPath p : raw) {
                        int steps = p.getSteps() == null ? 0 : p.getSteps().size();
                        // 1 步是无链路的孤立锚点；超长链多为资金池反复堆叠
                        if (steps < 2 || steps > FLOW_MAX_STEPS) continue;
                        kept.add(p);
                    }
                }
                kept.sort((a, b) -> Double.compare(b.getPathScore(), a.getPathScore()));
                return kept;
            }

            @Override
            protected void done() {
                if (isCancelled()) return;
                try {
                    List<FundPath> result = get();
                    if (!subject.equals(flowSubject)) return;
                    allPaths = result;
                    computedSubject = subject;
                    computedRecords = source;
                    computingSubject = null;
                    computingRecords = null;
                    flowComputing = false;
                    refreshChain();
                } catch (Exception e) {
                    flowComputing = false;
                    computingSubject = null;
                    computingRecords = null;
                    if (subject.equals(flowSubject)) {
                        allPaths = new ArrayList<>();
                        detailTitleLabel.setText("所选区间 · 上下游资金链路（计算失败）");
                        flowPanel.clearAll();
                    }
                }
            }
        };
        flowWorker = worker;
        worker.execute();
    }

    private void cancelFlowWorker() {
        if (flowStartTimer != null) {
            flowStartTimer.stop();
            flowStartTimer = null;
        }
        if (flowWorker != null && !flowWorker.isDone()) flowWorker.cancel(true);
        flowWorker = null;
    }

    private static boolean sameName(String a, String b) {
        if (a == null || b == null) return false;
        return normalizeName(a).equals(normalizeName(b));
    }

    private static String normalizeName(String s) {
        return s.replace('\u3000', ' ').replaceAll("\\s+", "").trim();
    }

    /**
     * 爆发期计算放后台线程：94 万行流水全量扫描在 EDT 上会卡住界面，
     * done() 回到 EDT 更新表格；默认 50 万口径的结果同时推给「时间碰撞」页签复用。
     */
    private void recompute() {
        final List<TransactionRecord> source = transactions;
        final BigDecimal threshold = currentThreshold();
        final boolean shareable = thresholdBox.getSelectedIndex() == DEFAULT_THRESHOLD_INDEX;
        if (burstWorker != null && !burstWorker.isDone()) burstWorker.cancel(true);
        burstWorker = new SwingWorker<List<BurstPeriod>, Void>() {
            @Override
            protected List<BurstPeriod> doInBackground() {
                List<BurstPeriod> periods = FundBurstAnalyzer.analyze(source, threshold);
                // 办案视角：默认把最该先看的段排在最前（风险分降序，同分保持时间先后）
                periods.sort((a, b) -> Double.compare(b.getRiskScore(), a.getRiskScore()));
                return periods;
            }

            @Override
            protected void done() {
                if (isCancelled()) return;
                try {
                    List<BurstPeriod> periods = get();
                    applyPeriods(periods);
                    if (shareable && burstShareListener != null) {
                        burstShareListener.accept(periods);
                    }
                } catch (Exception e) {
                    com.bankflow.util.BankFlowLogger.error(FundBurstPanel.class, "资金爆发期计算失败", e);
                }
            }
        };
        burstWorker.execute();
    }

    /** 回到 EDT 应用爆发期计算结果（recompute 的 UI 部分） */
    private void applyPeriods(List<BurstPeriod> periods) {
        periodModel.setRows(periods);
        countLabel.setText(periods.size() + " 段");
        if (periods.isEmpty()) {
            detailTitleLabel.setText("所选区间 · 上下游资金链路");
            emptyLabel.setText(emptyText());
            flowPanel.update(new ArrayList<>(), flowSubject != null ? flowSubject : subjectName);
            showCards(false);
            return;
        }
        showCards(true);
        periodTable.setRowSelectionInterval(0, 0);
        refreshChain();
    }

    private void showCards(boolean hasData) {
        ((CardLayout) content.getLayout()).show(content, hasData ? "table" : "empty");
    }

    private BigDecimal currentThreshold() {
        int idx = thresholdBox.getSelectedIndex();
        return idx >= 0 && idx < THRESHOLDS.length ? THRESHOLDS[idx] : FundBurstAnalyzer.DEFAULT_LARGE_THRESHOLD;
    }

    private void updateCaption() {
        BigDecimal threshold = currentThreshold();
        boolean auto = threshold == null;
        if (auto) threshold = FundBurstAnalyzer.resolveThreshold(transactions);
        String thresholdText = formatWan(threshold) + (auto ? "（自适应：进账 P95×20%，下限 50 万）" : "");
        captionArea.setText("口径：单笔进账 ≥ " + thresholdText
                + "，相邻间隔 ≤ 30 天聚为一段（单段跨度 ≤ 1 个季度，段尾并入 7 天内转出）；单段 ≥ 3 笔或 ≥ 150 万才列出。"
                + "已剔除同名账户互转与保证金/退款冲正/结息等流水；理财申购赎回保留（常被用作资金过桥）。"
                + "净流出率 ≥95% 行标红；3日配对转出 = 进账后 3 日内按时间扣减后的转出累计 ≥90% 的大额进账金额占比；整数占比 = 整万笔数占比。"
                + "回流率 = (转出又回到本段进账对手方 + 理财同产品申购→赎回) 金额 ÷ 段内转出，越高越像对倒/理财洗澡（赎回可跨期，最长 1 年）；风险分 0-100 = 25%金额规模 + 25%净流出率 + 20%3日配对率 + 10%整数占比 + 10%进账集中度 + 10%回流率，仅用于排序。"
                + "默认按风险分降序排列。"
                + "选中区间后，下方按全量流水跨主体追踪该段进账的上下游链路（锚点 ≥20 万、90 天窗口）。");
    }

    private static String formatWan(BigDecimal amount) {
        if (amount == null) return "—";
        if (amount.compareTo(new BigDecimal("10000")) >= 0) {
            return amount.divide(new BigDecimal("10000"), 2, java.math.RoundingMode.HALF_UP)
                    .stripTrailingZeros().toPlainString() + " 万";
        }
        return amount.stripTrailingZeros().toPlainString() + " 元";
    }

    private String emptyText() {
        String who = subjectName == null || subjectName.trim().isEmpty()
                ? "当前主体" : "「" + subjectName.trim() + "」";
        return who + "暂未识别出符合条件的资金爆发期（可调低大额口径后重试）";
    }

    // ==================== 视觉构件 ====================

    private JScrollPane wrap(JTable table) {
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(new RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_SM));
        scroll.getViewport().setBackground(UIConstants.CARD_BG);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        return scroll;
    }

    private JPanel buildCard(String titleText, JLabel titleLabel, JComponent body) {
        JPanel card = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        card.setBackground(UIConstants.CARD_BG);
        card.setBorder(BorderFactory.createCompoundBorder(
                new RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_MD),
                BorderFactory.createEmptyBorder(10, 12, 12, 12)));

        JLabel textLabel = titleLabel != null ? titleLabel : new JLabel(titleText);
        textLabel.setFont(UIConstants.SUBTITLE_FONT);
        textLabel.setForeground(UIConstants.TEXT_PRIMARY);
        textLabel.setBorder(BorderFactory.createEmptyBorder(0, UIConstants.SPACING_SM, 0, 0));

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        left.setOpaque(false);
        JLabel bar = new JLabel("  ");
        bar.setOpaque(true);
        bar.setBackground(UIConstants.PRIMARY_COLOR);
        bar.setPreferredSize(new Dimension(3, 14));
        left.add(bar);
        left.add(textLabel);

        card.add(left, BorderLayout.NORTH);
        card.add(body, BorderLayout.CENTER);
        return card;
    }

    private void styleTable(JTable table, DefaultTableCellRenderer renderer) {
        table.setFont(UIConstants.SMALL_FONT);
        table.setRowHeight(UIConstants.TABLE_ROW_HEIGHT);
        table.setShowVerticalLines(false);
        table.setGridColor(UIConstants.BORDER_LIGHT);
        table.setSelectionBackground(UIConstants.PRIMARY_LIGHT);
        table.setSelectionForeground(UIConstants.TEXT_PRIMARY);
        table.setFillsViewportHeight(true);
        // 表头与下方资金链路表保持一致：加粗 + 统一表头底色
        javax.swing.table.JTableHeader header = table.getTableHeader();
        header.setFont(UIConstants.SMALL_FONT.deriveFont(java.awt.Font.BOLD));
        header.setBackground(UIConstants.TABLE_HEADER_BG);
        header.setForeground(UIConstants.TABLE_HEADER_FG);
        header.setReorderingAllowed(false);
        header.setPreferredSize(new Dimension(header.getPreferredSize().width, UIConstants.TABLE_HEADER_HEIGHT));
        table.setDefaultRenderer(Object.class, renderer);
    }

    /** 爆发期表格渲染：金额右对齐，转出占比按阈值着色，净流出率 ≥95% 整行标红 */
    private class PeriodRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focus, int row, int column) {
            super.getTableCellRendererComponent(table, value, selected, focus, row, column);
            setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
            setHorizontalAlignment(PeriodTableModel.isNumeric(column) ? RIGHT : LEFT);
            if (!selected) {
                setBackground(periodModel.isHighNetOut(row) ? UIConstants.MONEY_OUT_BG
                        : (row % 2 == 0 ? UIConstants.CARD_BG : UIConstants.SECTION_BG));
                setForeground(periodModel.colorAt(row, column));
            } else {
                setBackground(UIConstants.PRIMARY_LIGHT);
                setForeground(UIConstants.TEXT_PRIMARY);
            }
            return this;
        }
    }

    // ==================== 表格模型 ====================

    private static class PeriodTableModel extends AbstractTableModel {
        private static final String[] COLS =
                {"时间区间", "大额进账", "笔数", "当期净额", "当日转出", "3日内转出",
                 "净流出率", "3日配对转出", "整数占比", "主要对手方", "回流率", "风险分"};
        private List<BurstPeriod> rows = new ArrayList<>();

        void setRows(List<BurstPeriod> list) {
            rows = list != null ? list : new ArrayList<>();
            fireTableDataChanged();
        }

        BurstPeriod getRow(int row) { return rows.get(row); }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return COLS.length; }
        @Override public String getColumnName(int column) { return COLS[column]; }

        @Override
        public Object getValueAt(int row, int column) {
            BurstPeriod p = rows.get(row);
            switch (column) {
                case 0: return range(p);
                case 1: return wan(p.getLargeInflowTotal());
                case 2: return p.getLargeCount() + " 笔";
                case 3: return signedWan(p.getNet());
                case 4: return percent(p.getFastOutSameDayRatio());
                case 5: return percent(p.getFastOut3DayRatio());
                case 6: return percent(p.getNetOutflowRatio());
                case 7: return percent(p.getMatchedFastOutRatio());
                case 8: return percent(p.getRoundAmountRatio());
                case 9: return counterparties(p);
                case 10: return percent(p.getBackflowRatio());
                case 11: return String.format(Locale.CHINA, "%.0f", p.getRiskScore());
                default: return "";
            }
        }

        /** 金额/比例/分值列右对齐（主要对手方 9 列除外） */
        static boolean isNumeric(int column) {
            return (column >= 1 && column <= 8) || column == 10 || column == 11;
        }

        /** 净流出率 ≥95%：该段转入资金几乎全额转出，行标红 */
        boolean isHighNetOut(int row) {
            return row >= 0 && row < rows.size()
                    && rows.get(row).getNetOutflowRatio() >= AppConfig.BURST_DRAIN_ALERT_RATIO;
        }

        Color colorAt(int row, int column) {
            if (row < 0 || row >= rows.size()) return UIConstants.TEXT_PRIMARY;
            BurstPeriod p = rows.get(row);
            switch (column) {
                case 1:
                    return UIConstants.MONEY_IN_FG;
                case 3:
                    return p.getNet().signum() < 0 ? UIConstants.MONEY_OUT_FG : UIConstants.MONEY_IN_FG;
                case 4:
                    return ratioColor(p.getFastOutSameDayRatio());
                case 5:
                    return ratioColor(p.getFastOut3DayRatio());
                case 6:
                    if (p.getNetOutflowRatio() >= AppConfig.BURST_DRAIN_ALERT_RATIO) return UIConstants.MONEY_OUT_FG;
                    return p.getNetOutflowRatio() >= AppConfig.BURST_DRAIN_WARN_RATIO
                            ? UIConstants.WARNING_COLOR : UIConstants.TEXT_SECONDARY;
                case 7:
                    return ratioColor(p.getMatchedFastOutRatio());
                case 8:
                    return ratioColor(p.getRoundAmountRatio());
                case 9:
                    return UIConstants.TEXT_SECONDARY;
                case 10:
                    return ratioColor(p.getBackflowRatio());
                case 11:
                    return riskColor(p.getRiskScore());
                default:
                    return UIConstants.TEXT_PRIMARY;
            }
        }

        private static Color riskColor(double score) {
            if (score >= AppConfig.BURST_RISK_SCORE_HIGH) return UIConstants.DANGER_COLOR;
            if (score >= AppConfig.BURST_RISK_SCORE_MID) return UIConstants.WARNING_COLOR;
            return UIConstants.TEXT_SECONDARY;
        }

        private static Color ratioColor(double ratio) {
            if (ratio >= AppConfig.BURST_RATIO_DANGER) return UIConstants.DANGER_COLOR;
            if (ratio >= AppConfig.BURST_RATIO_WARN) return UIConstants.WARNING_COLOR;
            return UIConstants.TEXT_SECONDARY;
        }

        private static String range(BurstPeriod p) {
            if (p.getStart() == null || p.getEnd() == null) return "";
            if (p.getStart().equals(p.getEnd())) return p.getStart().format(DAY);
            return p.getStart().format(DAY) + " ~ " + p.getEnd().format(DAY);
        }

        private static String counterparties(BurstPeriod p) {
            List<BurstPeriod.CounterpartyAmount> list = p.getTopCounterparties();
            if (list == null || list.isEmpty()) return "—";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append("、");
                sb.append(list.get(i).getName());
            }
            return sb.toString();
        }
    }

    // ==================== 格式化 ====================

    private static String wan(BigDecimal value) {
        BigDecimal v = value != null ? value : BigDecimal.ZERO;
        return String.format(Locale.CHINA, "%,.2f 万", v.doubleValue() / 10000d);
    }

    private static String signedWan(BigDecimal value) {
        BigDecimal v = value != null ? value : BigDecimal.ZERO;
        return (v.signum() < 0 ? "-" : "+") + wan(v.abs());
    }

    private static String percent(double ratio) {
        return Math.round(ratio * 100) + "%";
    }
}
