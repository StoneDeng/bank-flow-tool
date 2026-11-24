package com.bankflow.ui.visualization;

import com.bankflow.analysis.ShellIndexCalculator;
import com.bankflow.model.CompanyRegistration;
import com.bankflow.model.TransactionRecord;
import com.bankflow.ui.UIConstants;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * 企业经营特征子页：全部指标由本主体流水直接计算，无需外部数据。
 * 用于识别"有流水、无经营"的空壳/过账特征。
 * <p>
 * 版式（参照综合概览的卡片网格）：
 * 1) 首屏：左侧壳指数评分卡（分数 + 进度条 + 可展开的构成明细），右侧 2×2 流水规模 KPI；
 * 2) 刚性支出：全宽卡片，6 类支出并列成小方块，缺失项直接标红；
 * 3) 经营指纹：对手方集中度 / 资金留存率 / 当日等额进出 三卡并排，
 * 每卡标题 + 状态徽标 + 主数值 + 圆点明细（长文本自动换行）。
 */
public class CompanyOperationPanel extends JPanel {

    /** 刚性支出类别：企业正常经营几乎必然出现的支出 */
    private static final String[][] RIGID_CATEGORIES = {
            {"工资", "工资", "薪资", "代发"},
            {"社保", "社保", "社会保险"},
            {"公积金", "公积金"},
            {"房租", "房租", "租金"},
            {"水电", "水费", "电费", "水电"},
            {"税费", "税", "缴税", "税务"},
    };

    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private String subjectName;
    private List<TransactionRecord> transactions = new ArrayList<>();
    private CompanyRegistration registration;
    /** 刚性支出方块双击穿透：(主体名, 匹配关键词) → 打开汇总流水并按关键词筛选 */
    private java.util.function.BiConsumer<String, String> rigidPenetrateCallback;
    /** 经营特征后台计算任务（连续推送流水时取消上一次） */
    private SwingWorker<ComputedStats, Void> refreshWorker;

    private final JPanel content = new JPanel(new GridBagLayout()) {
        // 宽度跟随视口：行内卡片自适应收窄，明细文字（WrapText）自动换行，消除横向滚动条
        @Override public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            if (getParent() instanceof JViewport) d.width = getParent().getWidth();
            return d;
        }
    };
    private final JLabel hintLabel;

    public CompanyOperationPanel() {
        setLayout(new BorderLayout());
        setBorder(new EmptyBorder(8, 0, 0, 0)); // 与综合概览等其他页签统一：上8/左右0/下0
        setBackground(UIConstants.PAGE_BG);

        content.setBackground(UIConstants.PAGE_BG);

        hintLabel = new JLabel();
        hintLabel.setFont(UIConstants.CAPTION_FONT);
        hintLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);

        // 包一层滚动，明细展开后超出可视高度时可滚动
        JScrollPane scroll = new JScrollPane(content);
        scroll.setBorder(null);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        scroll.getViewport().setBackground(UIConstants.PAGE_BG);
        add(scroll, BorderLayout.CENTER);
        showEmpty();
    }

    public void setSubject(String subjectName) {
        this.subjectName = subjectName;
    }

    /** 推送当前主体的企业登记信息；须在 setTransactions 之前调用（refresh 一次性使用） */
    public void setRegistration(CompanyRegistration registration) {
        this.registration = registration;
    }

    /** 刚性支出方块双击穿透回调 */
    public void setRigidPenetrateCallback(java.util.function.BiConsumer<String, String> callback) {
        this.rigidPenetrateCallback = callback;
    }

    public void setTransactions(List<TransactionRecord> txs) {
        this.transactions = txs != null ? txs : new ArrayList<>();
        refresh();
    }

    public void clearAll() {
        this.transactions = new ArrayList<>();
        this.subjectName = null;
        this.registration = null;
        showEmpty();
    }

    private void showEmpty() {
        content.removeAll();
        hintLabel.setText("加载数据并完成分析后自动计算");
        content.add(hintLabel, row(0));
        content.revalidate();
        content.repaint();
    }

    /**
     * 全量扫描放后台线程：94 万行流水逐行统计在 EDT 上会卡住界面，
     * done() 回到 EDT 拼版；连续推送时取消上一次计算。
     */
    private void refresh() {
        if (transactions.isEmpty()) {
            if (refreshWorker != null && !refreshWorker.isDone()) refreshWorker.cancel(true);
            showEmpty();
            return;
        }
        final List<TransactionRecord> source = transactions;
        final CompanyRegistration reg = registration;
        if (refreshWorker != null && !refreshWorker.isDone()) refreshWorker.cancel(true);
        refreshWorker = new SwingWorker<ComputedStats, Void>() {
            @Override
            protected ComputedStats doInBackground() {
                return computeStats(source, reg);
            }

            @Override
            protected void done() {
                if (isCancelled()) return;
                try {
                    applyStats(get());
                } catch (Exception e) {
                    com.bankflow.util.BankFlowLogger.error(CompanyOperationPanel.class, "经营特征计算失败", e);
                }
            }
        };
        refreshWorker.execute();
    }

    /** 后台线程：逐行统计 + 壳指数（纯计算，不碰 UI） */
    private static ComputedStats computeStats(List<TransactionRecord> transactions, CompanyRegistration registration) {
        ComputedStats stats = new ComputedStats();
        stats.count = transactions.size();
        for (TransactionRecord t : transactions) {
            BigDecimal amt = t.getAbsoluteAmount();
            if (amt == null) amt = BigDecimal.ZERO;
            boolean isIn = "进".equals(t.getDebitCredit());
            if (isIn) stats.inSum = stats.inSum.add(amt); else stats.outSum = stats.outSum.add(amt);

            String cp = t.getCounterparty();
            if (cp != null && !cp.trim().isEmpty()) {
                BigDecimal[] pair = stats.cpInOut.computeIfAbsent(cp.trim(), k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
                pair[isIn ? 0 : 1] = pair[isIn ? 0 : 1].add(amt);
            }
            if (t.getTime() != null) {
                LocalDate day = t.getTime().toLocalDate();
                BigDecimal[] pair = stats.dayInOut.computeIfAbsent(day, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
                pair[isIn ? 0 : 1] = pair[isIn ? 0 : 1].add(amt);
            }
            // 只看摘要：对手方名称命中（如「财税咨询公司」）会造成税费误判
            String text = (t.getSummary() != null ? t.getSummary() : "").toLowerCase();
            for (int i = 0; i < RIGID_CATEGORIES.length; i++) {
                for (int k = 1; k < RIGID_CATEGORIES[i].length; k++) {
                    if (text.contains(RIGID_CATEGORIES[i][k])) {
                        stats.rigidHits[i]++;
                        stats.rigidAmount[i] = stats.rigidAmount[i].add(amt);
                        break;
                    }
                }
            }
        }
        for (int h : stats.rigidHits) if (h > 0) stats.rigidHitCount++;
        stats.shellResult = ShellIndexCalculator.calculate(transactions, registration, stats.rigidHitCount);
        return stats;
    }

    /** 回到 EDT：按计算结果逐行拼版 */
    private void applyStats(ComputedStats stats) {
        content.removeAll();

        addRow(buildHero(stats.shellResult, stats.count, stats.inSum, stats.outSum, stats.net()), 10);

        addRow(buildRigidCard(stats.rigidHits, stats.rigidAmount, stats.rigidHitCount), 10);
        // 末行（指标卡）纵向拉伸：吸收不足一屏的空余空间，卡片区铺满整屏、底部贴页签边缘
        GridBagConstraints lastGc = row(0);
        lastGc.weighty = 1;
        lastGc.fill = GridBagConstraints.BOTH;
        content.add(buildMetricCards(stats.cpInOut, stats.inSum, stats.outSum, stats.dayInOut), lastGc);

        content.revalidate();
        content.repaint();
    }

    /** 经营特征一次全量扫描的计算结果（后台计算 → EDT 拼版的传递载体） */
    private static final class ComputedStats {
        BigDecimal inSum = BigDecimal.ZERO, outSum = BigDecimal.ZERO;
        int count;
        final Map<String, BigDecimal[]> cpInOut = new HashMap<>(); // [0]=进 [1]=出
        final Map<LocalDate, BigDecimal[]> dayInOut = new HashMap<>();
        final int[] rigidHits = new int[RIGID_CATEGORIES.length];
        final BigDecimal[] rigidAmount;
        int rigidHitCount;
        ShellIndexCalculator.Result shellResult;

        ComputedStats() {
            rigidAmount = new BigDecimal[RIGID_CATEGORIES.length];
            for (int i = 0; i < rigidAmount.length; i++) rigidAmount[i] = BigDecimal.ZERO;
        }

        BigDecimal net() {
            return inSum.subtract(outSum);
        }
    }

    // ==================== 首屏：壳指数 + KPI ====================

    private JPanel buildHero(ShellIndexCalculator.Result r, int count,
                             BigDecimal inSum, BigDecimal outSum, BigDecimal net) {
        JPanel hero = new JPanel(new GridBagLayout());
        hero.setOpaque(false);

        GridBagConstraints gc = new GridBagConstraints();
        gc.gridy = 0;
        gc.fill = GridBagConstraints.BOTH;
        gc.weighty = 1;

        gc.gridx = 0;
        gc.weightx = 0.38;
        gc.insets = new Insets(0, 0, 0, 10);
        hero.add(createShellCard(r), gc);

        gc.gridx = 1;
        gc.weightx = 0.62;
        gc.insets = new Insets(0, 0, 0, 0);
        hero.add(buildKpiGrid(count, inSum, outSum, net), gc);
        return hero;
    }

    /** 壳指数评分卡：分数、分档徽标、进度条，点击标题行展开评分构成 */
    private JPanel createShellCard(ShellIndexCalculator.Result r) {
        Color levelFg = UIConstants.RISK_LOW_FG, levelBg = UIConstants.RISK_LOW_BG;
        if ("高度疑似壳".equals(r.getLevel())) {
            levelFg = UIConstants.RISK_SEVERE_FG;
            levelBg = UIConstants.RISK_SEVERE_BG;
        } else if ("关注".equals(r.getLevel())) {
            levelFg = UIConstants.RISK_MID_FG;
            levelBg = UIConstants.RISK_MID_BG;
        }

        JPanel card = new JPanel(new BorderLayout(0, 8));
        card.setBackground(UIConstants.CARD_BG);
        card.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_LG),
                new EmptyBorder(12, 16, 12, 16)));

        // 标题行：左侧装饰条 + 标题，右侧展开开关
        JLabel toggle = new JLabel("评分构成 ▾");
        toggle.setFont(UIConstants.CAPTION_FONT);
        toggle.setForeground(UIConstants.TEXT_PLACEHOLDER);

        JPanel head = createCardTitle("壳指数", toggle);
        head.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        // 分数行：大号分数 + /100 + 分档徽标
        JPanel scoreRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        scoreRow.setOpaque(false);
        JLabel score = new JLabel(String.valueOf(r.getScore()));
        score.setFont(UIConstants.CHINESE_FONT.deriveFont(Font.BOLD, 30f));
        score.setForeground(levelFg);
        JLabel max = new JLabel("/ 100");
        max.setFont(UIConstants.CAPTION_FONT);
        max.setForeground(UIConstants.TEXT_PLACEHOLDER);
        max.setBorder(new EmptyBorder(0, 4, 6, 10));
        scoreRow.add(score);
        scoreRow.add(max);
        scoreRow.add(createChip(r.getLevel() + (r.isRegistrationMissing() ? " · 缺登记" : ""), levelFg, levelBg));

        // 进度条
        JProgressBar bar = new JProgressBar(0, 100);
        bar.setValue(r.getScore());
        bar.setBorderPainted(false);
        bar.setBackground(UIConstants.BORDER_LIGHT);
        bar.setForeground(levelFg);
        bar.setPreferredSize(new Dimension(0, 6));
        bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 6));

        // 评分构成明细（默认收起）
        JPanel detail = new JPanel();
        detail.setLayout(new BoxLayout(detail, BoxLayout.Y_AXIS));
        detail.setOpaque(false);
        for (String line : r.getDetailLines()) {
            JLabel d = new JLabel(line);
            d.setFont(UIConstants.CAPTION_FONT);
            d.setForeground(UIConstants.TEXT_SECONDARY);
            d.setAlignmentX(Component.LEFT_ALIGNMENT);
            detail.add(d);
            detail.add(Box.createVerticalStrut(3));
        }
        detail.setVisible(false);

        head.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                boolean show = !detail.isVisible();
                detail.setVisible(show);
                toggle.setText(show ? "评分构成 ▴" : "评分构成 ▾");
                card.revalidate();
                card.repaint();
            }
        });

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setOpaque(false);
        scoreRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        bar.setAlignmentX(Component.LEFT_ALIGNMENT);
        detail.setAlignmentX(Component.LEFT_ALIGNMENT);
        body.add(scoreRow);
        body.add(Box.createVerticalStrut(2));
        body.add(bar);
        body.add(Box.createVerticalStrut(6));
        body.add(detail);

        card.add(head, BorderLayout.NORTH);
        card.add(body, BorderLayout.CENTER);
        return card;
    }

    private JPanel buildKpiGrid(int count, BigDecimal inSum, BigDecimal outSum, BigDecimal net) {
        JPanel grid = new JPanel(new GridLayout(2, 2, 10, 10));
        grid.setOpaque(false);
        grid.add(createKpiCard("交易笔数", count + " 笔", UIConstants.TEXT_PRIMARY));
        grid.add(createKpiCard("流入合计", fmt(inSum), UIConstants.MONEY_IN_FG));
        grid.add(createKpiCard("流出合计", fmt(outSum), UIConstants.MONEY_OUT_FG));
        grid.add(createKpiCard("净流入", (net.signum() >= 0 ? "+" : "") + fmt(net),
                net.signum() >= 0 ? UIConstants.MONEY_IN_FG : UIConstants.MONEY_OUT_FG));
        return grid;
    }

    // ==================== 刚性支出 ====================

    private JPanel buildRigidCard(int[] rigidHits, BigDecimal[] rigidAmount, int rigidHitCount) {
        int missing = RIGID_CATEGORIES.length - rigidHitCount;
        Color chipFg = missing == 0 ? UIConstants.RISK_LOW_FG
                : missing <= 2 ? UIConstants.RISK_MID_FG : UIConstants.RISK_SEVERE_FG;
        Color chipBg = missing == 0 ? UIConstants.RISK_LOW_BG
                : missing <= 2 ? UIConstants.RISK_MID_BG : UIConstants.RISK_SEVERE_BG;

        JPanel card = new JPanel(new BorderLayout(0, 10));
        card.setBackground(UIConstants.CARD_BG);
        card.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_LG),
                new EmptyBorder(12, 16, 12, 16)));

        JPanel head = createCardTitle("刚性支出覆盖",
                createChip("命中 " + rigidHitCount + " / " + RIGID_CATEGORIES.length + " 类",
                        chipFg, chipBg));

        // 6 类支出并列成方块：命中一色、缺失一色
        JPanel tiles = new JPanel(new GridLayout(1, RIGID_CATEGORIES.length, 8, 0));
        tiles.setOpaque(false);
        List<String> missingNames = new ArrayList<>();
        for (int i = 0; i < RIGID_CATEGORIES.length; i++) {
            boolean hit = rigidHits[i] > 0;
            if (!hit) missingNames.add(RIGID_CATEGORIES[i][0]);
            tiles.add(createRigidTile(i, RIGID_CATEGORIES[i][0], rigidHits[i], rigidAmount[i], hit));
        }

        JLabel foot = new JLabel(missing == 0
                ? "工资、社保、公积金、房租、水电、税费均有对应流水，具备正常经营的用工与场地成本"
                : "缺失项：" + String.join("、", missingNames) + "（正常经营企业通常至少覆盖其中 5 类）");
        foot.setFont(UIConstants.CAPTION_FONT);
        foot.setForeground(missing == 0 ? UIConstants.TEXT_PLACEHOLDER : UIConstants.TEXT_SECONDARY);

        card.add(head, BorderLayout.NORTH);
        card.add(tiles, BorderLayout.CENTER);
        card.add(foot, BorderLayout.SOUTH);
        return card;
    }

    private JPanel createRigidTile(int index, String name, int hits, BigDecimal amount, boolean hit) {
        JPanel tile = new JPanel();
        tile.setLayout(new BoxLayout(tile, BoxLayout.Y_AXIS));
        tile.setBackground(hit ? UIConstants.SECTION_BG : UIConstants.MONEY_OUT_BG);
        tile.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(
                        hit ? UIConstants.BORDER_LIGHT : UIConstants.COLLISION_HIT_BORDER, UIConstants.RADIUS_MD),
                new EmptyBorder(8, 10, 8, 10)));

        // 命中项可双击穿透到汇总流水（按该类支出的关键词筛选）
        if (hit && rigidPenetrateCallback != null) {
            tile.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            tile.setToolTipText("双击查看「" + name + "」相关汇总流水");
            tile.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2) {
                        rigidPenetrateCallback.accept(subjectName, RIGID_CATEGORIES[index][1]);
                    }
                }
            });
        }

        JLabel n = new JLabel(name);
        n.setFont(UIConstants.LABEL_FONT);
        n.setForeground(hit ? UIConstants.TEXT_PRIMARY : UIConstants.MONEY_OUT_FG);
        n.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel c = new JLabel(hit ? hits + " 笔" : "缺失");
        c.setFont(UIConstants.CAPTION_FONT);
        c.setForeground(hit ? UIConstants.TEXT_SECONDARY : UIConstants.MONEY_OUT_FG);
        c.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel a = new JLabel(hit ? fmt(amount) : "—");
        a.setFont(UIConstants.CHINESE_FONT.deriveFont(Font.BOLD, 12f));
        a.setForeground(hit ? UIConstants.TEXT_PRIMARY : UIConstants.MONEY_OUT_FG);
        a.setAlignmentX(Component.LEFT_ALIGNMENT);

        tile.add(n);
        tile.add(Box.createVerticalStrut(2));
        tile.add(c);
        tile.add(Box.createVerticalStrut(2));
        tile.add(a);
        return tile;
    }

    // ==================== 经营指纹 ====================

    private JPanel buildMetricCards(Map<String, BigDecimal[]> cpInOut,
                                    BigDecimal inSum, BigDecimal outSum,
                                    Map<LocalDate, BigDecimal[]> dayInOut) {
        BigDecimal totalAll = BigDecimal.ZERO;
        for (BigDecimal[] p : cpInOut.values()) totalAll = totalAll.add(p[0]).add(p[1]);

        // 三卡等高并排（与之前版式一致）
        JPanel row = new JPanel(new GridLayout(1, 3, 10, 0));
        row.setOpaque(false);

        // ===== 1. 对手方集中度（前 3 名占比 + 首位占比，任一超阈值即提示） =====
        List<String> cpLines = new ArrayList<>();
        String concentValue = "—";
        boolean concentHigh = false;
        if (totalAll.signum() > 0 && !cpInOut.isEmpty()) {
            List<Map.Entry<String, BigDecimal[]>> sorted = new ArrayList<>(cpInOut.entrySet());
            sorted.sort((a, b) -> {
                BigDecimal ta = a.getValue()[0].add(a.getValue()[1]);
                BigDecimal tb = b.getValue()[0].add(b.getValue()[1]);
                return tb.compareTo(ta);
            });
            BigDecimal top3 = BigDecimal.ZERO;
            for (int i = 0; i < Math.min(3, sorted.size()); i++) {
                BigDecimal[] p = sorted.get(i).getValue();
                top3 = top3.add(p[0]).add(p[1]);
            }
            BigDecimal ratio = top3.multiply(new BigDecimal("100")).divide(totalAll, 1, RoundingMode.HALF_UP);
            Map.Entry<String, BigDecimal[]> first = sorted.get(0);
            BigDecimal top1Ratio = first.getValue()[0].add(first.getValue()[1])
                    .multiply(new BigDecimal("100")).divide(totalAll, 1, RoundingMode.HALF_UP);
            concentValue = ratio + "%";
            // 前 3 名 ≥80%，或单一对手方独占 ≥40%，都视为高度集中
            concentHigh = ratio.compareTo(new BigDecimal("80")) >= 0
                    || top1Ratio.compareTo(new BigDecimal("40")) >= 0;
            cpLines.add(sorted.size() + " 个对手方，前 3 名占往来额 " + ratio + "%");
            int shown = 0;
            for (Map.Entry<String, BigDecimal[]> e : sorted) {
                if (shown >= 5) break;
                BigDecimal sum = e.getValue()[0].add(e.getValue()[1]);
                BigDecimal r = sum.multiply(new BigDecimal("100")).divide(totalAll, 1, RoundingMode.HALF_UP);
                cpLines.add(e.getKey() + "　流入 " + fmt(e.getValue()[0])
                        + "　流出 " + fmt(e.getValue()[1]) + "　占比 " + r + "%");
                shown++;
            }
        } else {
            cpLines.add("无对手方数据");
        }
        JPanel cpCard = createMetricCard("对手方集中度", concentHigh ? "集中度高" : "正常",
                concentValue, cpLines, concentHigh);
        row.add(cpCard);

        // ===== 2. 资金留存率：(流入 - 流出) ÷ 流入，越低越过账 =====
        List<String> keepLines = new ArrayList<>();
        String keepValue = "—";
        boolean keepLow = false;
        if (inSum.signum() > 0) {
            BigDecimal keep = inSum.subtract(outSum)
                    .multiply(new BigDecimal("100")).divide(inSum, 1, RoundingMode.HALF_UP);
            keepValue = keep + "%";
            keepLow = keep.compareTo(new BigDecimal("5")) <= 0;
            keepLines.add("流入 " + fmt(inSum) + "，流出 " + fmt(outSum));
            keepLines.add("净额 " + (inSum.subtract(outSum).signum() >= 0 ? "+" : "")
                    + fmt(inSum.subtract(outSum)));
            keepLines.add(keepLow ? "留存 ≤5%，资金未在账上沉淀" : "存在资金沉淀，留存正常");
        } else {
            keepLines.add("无流入流水");
        }
        row.add(createMetricCard("资金留存率", keepLow ? "留存偏低" : "正常",
                keepValue, keepLines, keepLow));

        // ===== 3. 当日等额进出（金额偏差 ≤1% 视为等额配对） =====
        TreeSet<LocalDate> equalDaySet = new TreeSet<>();
        BigDecimal equalAmount = BigDecimal.ZERO;
        BigDecimal tolerance = new BigDecimal("0.01");
        for (Map.Entry<LocalDate, BigDecimal[]> e : dayInOut.entrySet()) {
            BigDecimal[] pair = e.getValue();
            if (pair[0].signum() <= 0 || pair[1].signum() <= 0) continue;
            BigDecimal base = pair[0].max(pair[1]);
            if (pair[0].subtract(pair[1]).abs().compareTo(base.multiply(tolerance)) <= 0) {
                equalDaySet.add(e.getKey());
                equalAmount = equalAmount.add(pair[0].min(pair[1]));
            }
        }
        int equalDays = equalDaySet.size();
        List<String> equalLines = new ArrayList<>();
        equalLines.add("进出偏差 ≤1% 视同额，涉及 " + fmt(equalAmount));
        if (equalDays > 0) {
            StringBuilder days = new StringBuilder("日期：");
            int shown = 0;
            for (LocalDate d : equalDaySet) {
                if (shown >= 6) { days.append(" 等 ").append(equalDays).append(" 天"); break; }
                if (shown > 0) days.append("、");
                days.append(d.format(DAY_FMT).substring(5));
                shown++;
            }
            equalLines.add(days.toString());
            equalLines.add("阈值 3 天以上视为过账特征");
        }
        JPanel equalCard = createMetricCard("当日等额进出", equalDays >= 3 ? "过账特征" : "正常",
                equalDays + " 天", equalLines, equalDays >= 3);
        equalCard.setToolTipText(fullDates(equalDaySet));
        row.add(equalCard);

        return row;
    }

    private static String fullDates(TreeSet<LocalDate> days) {
        if (days.isEmpty()) return null;
        StringBuilder sb = new StringBuilder("全部日期：");
        boolean first = true;
        for (LocalDate d : days) {
            if (!first) sb.append("、");
            sb.append(d.format(DAY_FMT));
            first = false;
        }
        return sb.toString();
    }

    /** 经营指纹卡：标题 + 状态徽标 + 主数值 + 圆点明细列表 */
    private JPanel createMetricCard(String title, String chipText, String value,
                                    List<String> detailLines, boolean highlight) {
        Color chipFg = highlight ? UIConstants.RISK_MID_FG : UIConstants.RISK_LOW_FG;
        Color chipBg = highlight ? UIConstants.RISK_MID_BG : UIConstants.RISK_LOW_BG;

        JPanel card = new JPanel(new BorderLayout(0, 6));
        card.setBackground(UIConstants.CARD_BG);
        card.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_LG),
                new EmptyBorder(12, 14, 12, 14)));

        JPanel head = createCardTitle(title, createChip(chipText, chipFg, chipBg));

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setOpaque(false);

        // 主数值统一黑色：风险与否由右上徽标表达，数值不再另行着色
        JLabel v = new JLabel(value);
        v.setFont(UIConstants.CHINESE_FONT.deriveFont(Font.BOLD, 20f));
        v.setForeground(UIConstants.TEXT_PRIMARY);
        v.setAlignmentX(Component.LEFT_ALIGNMENT);

        body.add(v);
        body.add(Box.createVerticalStrut(6));
        for (String line : detailLines) {
            JPanel row = new JPanel(new BorderLayout(6, 0));
            row.setOpaque(false);
            row.setAlignmentX(Component.LEFT_ALIGNMENT);

            JLabel bullet = new JLabel("\u2022");
            bullet.setFont(UIConstants.CHINESE_FONT.deriveFont(Font.BOLD, 12f));
            bullet.setForeground(UIConstants.PRIMARY_COLOR);
            JPanel bulletBox = new JPanel(new BorderLayout());
            bulletBox.setOpaque(false);
            bulletBox.add(bullet, BorderLayout.NORTH);

            WrapText text = new WrapText(line);
            text.setToolTipText(line);
            row.add(bulletBox, BorderLayout.WEST);
            row.add(text, BorderLayout.CENTER);
            body.add(row);
            // 行距与综合概览卡片信息行一致（8px）
            body.add(Box.createVerticalStrut(8));
        }

        card.add(head, BorderLayout.NORTH);
        // 内容顶部对齐：等高分栏时多余空间留在底部，明细行不被纵向拉伸
        JPanel bodyWrap = new JPanel(new BorderLayout());
        bodyWrap.setOpaque(false);
        bodyWrap.add(body, BorderLayout.NORTH);
        card.add(bodyWrap, BorderLayout.CENTER);
        return card;
    }

    /**
     * 卡片内明细正文：自动换行，并按实际分配宽度回算高度。
     * JTextArea 首选高度只按单行算，不重算会出现「文字被截断」或「行高不足」。
     */
    private static class WrapText extends JTextArea {
        private int lastWidth = -1;

        WrapText(String text) {
            super(text);
            setFont(UIConstants.LABEL_FONT);
            setForeground(UIConstants.TEXT_PRIMARY);
            setLineWrap(true);
            setWrapStyleWord(false);
            setOpaque(false);
            setEditable(false);
            setFocusable(false);
            setBorder(null);
            setMargin(new Insets(0, 0, 0, 0));
            addComponentListener(new java.awt.event.ComponentAdapter() {
                @Override
                public void componentResized(java.awt.event.ComponentEvent e) {
                    if (getWidth() != lastWidth) {
                        lastWidth = getWidth();
                        revalidate();
                    }
                }
            });
        }

        @Override
        public Dimension getPreferredSize() {
            int w = getWidth();
            if (w <= 0) return super.getPreferredSize();
            // 先按当前宽度排版，再取换行后的高度
            setSize(w, Short.MAX_VALUE);
            Dimension d = super.getPreferredSize();
            return new Dimension(w, d.height);
        }
    }

    // ==================== 通用小部件 ====================

    private static JLabel createChip(String text, Color fg, Color bg) {
        JLabel chip = new JLabel(text);
        chip.setFont(UIConstants.CAPTION_FONT);
        chip.setForeground(fg);
        chip.setOpaque(true);
        chip.setBackground(bg);
        chip.setBorder(new EmptyBorder(2, 8, 2, 8));
        return chip;
    }

    /** 统一卡片标题行：左侧 3px 品牌蓝竖线 + 标题，右侧放徽标/开关等 */
    private static JPanel createCardTitle(String title, JComponent right) {
        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.setOpaque(false);

        JPanel titleBox = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        titleBox.setOpaque(false);
        JLabel decorator = new JLabel();
        decorator.setOpaque(true);
        decorator.setBackground(UIConstants.PRIMARY_COLOR);
        decorator.setPreferredSize(new Dimension(UIConstants.SECTION_BAR_W, UIConstants.SECTION_BAR_H));
        JLabel t = new JLabel(title);
        t.setFont(UIConstants.SUBTITLE_FONT);
        t.setForeground(UIConstants.TEXT_PRIMARY);
        t.setBorder(new EmptyBorder(0, 8, 0, 0));
        titleBox.add(decorator);
        titleBox.add(t);

        row.add(titleBox, BorderLayout.WEST);
        if (right != null) row.add(right, BorderLayout.EAST);
        return row;
    }

    private void addRow(Component comp, int gapBottom) {
        content.add(comp, row(gapBottom));
    }

    private static GridBagConstraints row(int gapBottom) {
        GridBagConstraints gc = new GridBagConstraints();
        gc.gridx = 0;
        gc.gridy = GridBagConstraints.RELATIVE;
        gc.weightx = 1;
        gc.fill = GridBagConstraints.HORIZONTAL;
        gc.anchor = GridBagConstraints.NORTHWEST;
        gc.insets = new Insets(0, 0, gapBottom, 0);
        return gc;
    }

    private JPanel createKpiCard(String title, String value, Color valueColor) {
        JPanel card = new JPanel();
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBackground(UIConstants.CARD_BG);
        card.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_LG),
                new EmptyBorder(12, 14, 12, 14)));

        // 与「综合概览」房产/车辆等迷你统计卡同字号（12pt 常规灰字）
        JLabel t = new JLabel(title);
        t.setFont(UIConstants.SMALL_FONT);
        t.setForeground(UIConstants.TEXT_SECONDARY);
        t.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel v = new JLabel(value);
        v.setFont(UIConstants.PAGE_TITLE_FONT);
        v.setForeground(valueColor);
        v.setAlignmentX(Component.LEFT_ALIGNMENT);

        card.add(t);
        card.add(Box.createVerticalStrut(8));
        card.add(v);
        return card;
    }

    private static String fmt(BigDecimal v) {
        if (v == null) return "0";
        BigDecimal abs = v.abs();
        if (abs.compareTo(new BigDecimal("10000")) >= 0) {
            return v.divide(new BigDecimal("10000"), 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + " 万";
        }
        return v.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + " 元";
    }
}
