package com.bankflow.ui.visualization;

import com.bankflow.analysis.ShellIndexCalculator;
import com.bankflow.analysis.TimeCollisionAnalyzer;
import com.bankflow.analysis.TimeCollisionAnalyzer.Collision;
import com.bankflow.io.PersonnelCacheService;
import com.bankflow.model.BurstPeriod;
import com.bankflow.model.CompanyAffiliation;
import com.bankflow.model.CompanyRegistration;
import com.bankflow.model.PersonnelRecord;
import com.bankflow.model.TransactionRecord;
import com.bankflow.ui.UIConstants;
import com.bankflow.ui.theme.RoundedLineBorder;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 企业「时间碰撞」子页签。
 * <p>
 * 上半区是横向甘特时间轴：人员任职区间与企业事件（成立 ★、资金爆发期 ▉）放在同一时间尺度上，
 * 任期与爆发期的重叠区直接叠色，用于一眼看出「任上成立 / 离任后兑现」这类时序错位；
 * 下半区是四条规则（R1-R4）的命中列表。
 */
public class TimeCollisionPanel extends JPanel {

    private static final int LABEL_WIDTH = 92;
    private static final int TIME_LANE = 28;
    private static final int EVENT_LANE = 62;
    private static final int LANE_HEIGHT = 22;

    private String subjectName;
    private CompanyRegistration registration;
    private List<TransactionRecord> transactions = new ArrayList<>();
    private List<BurstPeriod> bursts = new ArrayList<>();
    private List<CompanyAffiliation> affiliations = new ArrayList<>();
    private List<String> targetPersons = new ArrayList<>();
    private final List<PersonOption> options = new ArrayList<>();
    private boolean populating;
    /** 连续 setter 只触发一次全量刷新的合并标记（refresh 含档案 I/O） */
    private boolean refreshQueued;

    private final JComboBox<PersonOption> personBox = new JComboBox<>();
    private final JLabel countLabel = new JLabel("0 条命中");
    private final GanttChart chart = new GanttChart();
    private final CollisionModel tableModel = new CollisionModel();
    private final JTable table = new JTable(tableModel);
    private final JLabel emptyLabel = new JLabel("", SwingConstants.CENTER);
    private final JPanel tableCards = new JPanel(new CardLayout());
    private final TenureModel tenureModel = new TenureModel();
    private final JTable tenureTable = new JTable(tenureModel);
    private final JLabel tenureEmptyLabel = new JLabel("", SwingConstants.CENTER);
    private final JPanel tenureCards = new JPanel(new CardLayout());
    private final JTextArea detailArea = new JTextArea();

    public TimeCollisionPanel() {
        setLayout(new BorderLayout(0, UIConstants.SPACING_SM));
        setBackground(UIConstants.PAGE_BG);
        setBorder(BorderFactory.createEmptyBorder(UIConstants.SPACING_SM, 0,
                0, 0));

        // ---------- 顶部：人员选择 ----------
        personBox.setFont(UIConstants.SMALL_FONT);
        personBox.setPreferredSize(new Dimension(220, 26));
        personBox.addActionListener(e -> {
            if (!populating) refresh();
        });

        countLabel.setFont(UIConstants.SMALL_FONT);
        countLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);

        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(UIConstants.SECTION_BG);
        header.setBorder(BorderFactory.createCompoundBorder(
                new RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_SM),
                BorderFactory.createEmptyBorder(6, 14, 6, 14)));
        header.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel title = new JLabel("时间碰撞");
        title.setFont(UIConstants.SUBTITLE_FONT);
        title.setForeground(UIConstants.TEXT_PRIMARY);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setOpaque(false);
        JLabel personLabel = new JLabel("人员");
        personLabel.setFont(UIConstants.SMALL_FONT);
        personLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);
        right.add(personLabel);
        right.add(personBox);
        right.add(countLabel);

        header.add(title, BorderLayout.WEST);
        header.add(right, BorderLayout.EAST);

        JPanel north = new JPanel();
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        north.setBackground(UIConstants.PAGE_BG);
        north.add(header);
        north.add(Box.createVerticalStrut(6));
        north.add(wrapCaption("条内编号对应下方「任职区间」表，点表行可高亮对应任期；"
                + "时间轴只覆盖企业成立前 2 年至最近事件，更早经历见下表。"
                + "R1 任内成立　·　R2 成立即爆发（成立后 180 天内首轮爆发）　·　"
                + "R3 离职兑现（离任后 12 个月内爆发）　·　R4 任内活跃（任期与爆发期重叠）"
                + "。履历取自人事档案，企业事件取自资金爆发期（默认 50 万口径，已剔除同名互转等非经营流水）。"));
        add(north, BorderLayout.NORTH);

        // ---------- 中部：时间轴 + 命中列表 ----------
        chart.setPreferredSize(new Dimension(800, 220));

        styleTable(table);

        emptyLabel.setFont(UIConstants.LABEL_FONT);
        emptyLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);

        JPanel topCard = buildCard("生命周期碰撞时间轴", chart);

        tableCards.setBackground(UIConstants.CARD_BG);
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(UIConstants.CARD_BG);
        tableCards.add(scroll, "table");
        tableCards.add(emptyLabel, "empty");

        // 任职区间表：图表条内编号 → 该表行号，点行回高亮
        styleTenureTable(tenureTable);
        tenureEmptyLabel.setFont(UIConstants.LABEL_FONT);
        tenureEmptyLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);
        tenureCards.setBackground(UIConstants.CARD_BG);
        JScrollPane tenureScroll = new JScrollPane(tenureTable);
        tenureScroll.setBorder(null);
        tenureScroll.getViewport().setBackground(UIConstants.CARD_BG);
        tenureCards.add(tenureScroll, "table");
        tenureCards.add(tenureEmptyLabel, "empty");
        tenureTable.getSelectionModel().addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) return;
            int row = tenureTable.getSelectedRow();
            chart.setHighlight(row < 0 ? 0 : row + 1);
        });

        JTabbedPane bottomTabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
        bottomTabs.setFont(UIConstants.SMALL_FONT);
        com.bankflow.ui.theme.UnderlineTabbedPaneUI.applySub(bottomTabs);

        // 命中规则页签：上方表格，下方固定在底部的明细区（点图上红框或表行刷新）
        detailArea.setEditable(false);
        detailArea.setLineWrap(true);
        detailArea.setWrapStyleWord(true);
        detailArea.setFont(UIConstants.SMALL_FONT);
        detailArea.setForeground(UIConstants.TEXT_PRIMARY);
        detailArea.setBackground(UIConstants.CARD_BG);
        detailArea.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        JScrollPane detailScroll = new JScrollPane(detailArea);
        detailScroll.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, UIConstants.BORDER_LIGHT));
        detailScroll.setPreferredSize(new Dimension(100, 92));
        detailScroll.getViewport().setBackground(UIConstants.CARD_BG);
        detailScroll.setBackground(UIConstants.CARD_BG);

        JPanel hitPane = new JPanel(new BorderLayout());
        hitPane.setBackground(UIConstants.CARD_BG);
        hitPane.add(tableCards, BorderLayout.CENTER);
        hitPane.add(detailScroll, BorderLayout.SOUTH);

        bottomTabs.addTab("命中规则", hitPane);
        bottomTabs.addTab("任职区间", tenureCards);

        // 表行 ↔ 明细 ↔ 图上红框三向联动
        table.getSelectionModel().addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) return;
            int row = table.getSelectedRow();
            // 表开了行排序，视图行号需先转成模型下标再取数据
            Collision c = row < 0 ? null : tableModel.getRow(table.convertRowIndexToModel(row));
            chart.setSelectedHit(c);
            showDetail(c);
        });
        chart.setHitClickHandler(c -> {
            if (c == null) {
                table.clearSelection();
                return;
            }
            int idx = tableModel.indexOf(c);
            if (idx >= 0) {
                // 模型下标 → 视图行号（排序后两者不一致）
                int viewIdx = table.convertRowIndexToView(idx);
                table.setRowSelectionInterval(viewIdx, viewIdx);
                table.scrollRectToVisible(table.getCellRect(viewIdx, 0, true));
            }
        });

        JPanel bottomCard = new JPanel(new BorderLayout());
        bottomCard.setBackground(UIConstants.CARD_BG);
        bottomCard.setBorder(BorderFactory.createCompoundBorder(
                new RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_LG),
                BorderFactory.createEmptyBorder(8, 10, 8, 10)));
        bottomCard.add(bottomTabs, BorderLayout.CENTER);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, topCard, bottomCard);
        split.setResizeWeight(0.40);
        split.setDividerSize(6);
        split.setBorder(null);
        split.setBackground(UIConstants.PAGE_BG);
        add(split, BorderLayout.CENTER);

        clearAll();

        // 每次切到本页签都重读人事档案：人物画像里改完履历后无需重新选主体就能同步
        addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentShown(java.awt.event.ComponentEvent e) {
                refresh();
            }
        });
    }

    // ==================== 数据注入 ====================

    public void setSubject(String subjectName) {
        this.subjectName = subjectName;
    }

    /** 企业登记信息（成立日期）；来自企业画像统一注入 */
    public void setRegistration(CompanyRegistration registration) {
        this.registration = registration;
        rebuildOptions();
    }

    /** 关联自然人（股东 / 董监高），作为时间轴的人员候选 */
    public void setAffiliations(List<CompanyAffiliation> list) {
        this.affiliations = list != null ? list : new ArrayList<>();
        rebuildOptions();
    }

    /** 左侧「目标人员」列表：与法定代表人、关联自然人一起作为候选 */
    public void setPersonCandidates(List<String> names) {
        this.targetPersons = names != null ? names : new ArrayList<>();
        rebuildOptions();
    }

    /** 本方流水：爆发期由「资金爆发」页签同一次计算结果复用推送（setSharedBursts） */
    public void setTransactions(List<TransactionRecord> list) {
        this.transactions = list != null ? list : new ArrayList<>();
        // 清空旧主体的爆发期，避免异步结果返回前时间轴短暂展示上一主体的数据
        this.bursts = new ArrayList<>();
        rebuildOptions();
    }

    /** 资金爆发期（50 万口径）：与「资金爆发」页签合并为一次计算，由 CompanyAnalysisTab 复用推送 */
    public void setSharedBursts(List<BurstPeriod> list) {
        this.bursts = list != null ? list : new ArrayList<>();
        rebuildOptions();
    }

    public void clearAll() {
        subjectName = null;
        registration = null;
        transactions = new ArrayList<>();
        affiliations = new ArrayList<>();
        bursts = new ArrayList<>();
        options.clear();
        populating = true;
        personBox.setModel(new DefaultComboBoxModel<>());
        populating = false;
        chart.setData(null, new ArrayList<>(), null, new ArrayList<>(), new ArrayList<>());
        tableModel.setRows(null);
        tenureModel.setRows(null);
        countLabel.setText("0 条命中");
        emptyLabel.setText("请选择分析主体");
        tenureEmptyLabel.setText("请选择分析主体");
        showEmpty(true);
        showTenureEmpty(true);
        showDetail(null);
    }

    /** 明细区：标题 + 说明 + 逐条明细（R4 为任内每次爆发） */
    private void showDetail(Collision c) {
        if (c == null) {
            detailArea.setText("点击时间轴上的红框，或上方命中规则表的一行，查看该条命中的明细");
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(c.getRule()).append("　").append(c.getRuleName())
                .append("　强度：").append(c.getStrength()).append('\n')
                .append(c.getDescription()).append('\n')
                .append(c.getDetail());
        String breakdown = c.getBreakdown();
        if (breakdown != null && !breakdown.trim().isEmpty()) {
            sb.append("\n逐次明细：\n").append(breakdown.trim());
        }
        detailArea.setText(sb.toString());
        detailArea.setCaretPosition(0);
    }

    // ==================== 内部逻辑 ====================

    private void rebuildOptions() {
        PersonOption selected = (PersonOption) personBox.getSelectedItem();
        String keepName = selected != null ? selected.name : null;

        List<PersonOption> list = new ArrayList<>();
        String legalRep = registration != null ? registration.getLegalRep() : null;
        if (legalRep != null && !legalRep.trim().isEmpty()) {
            list.add(new PersonOption(legalRep.trim(), "法定代表人", null));
        }
        // 左侧目标人员：本案本方账户持有人，未上传档案时时间轴只展示企业事件
        for (String name : targetPersons) {
            if (name == null) continue;
            String n = name.trim();
            if (n.isEmpty() || containsName(list, n)) continue;
            list.add(new PersonOption(n, "目标人员", null));
        }
        List<CompanyAffiliation> sorted = new ArrayList<>(affiliations);
        sorted.sort(Comparator.comparingInt(CompanyAffiliation::getRoleRank));
        for (CompanyAffiliation a : sorted) {
            if (a == null || a.getPersonName() == null) continue;
            String name = a.getPersonName().trim();
            if (name.isEmpty() || containsName(list, name)) continue;
            list.add(new PersonOption(name, a.getRole(), a.getIdCard()));
        }
        options.clear();
        options.addAll(list);

        populating = true;
        personBox.setModel(new DefaultComboBoxModel<>(list.toArray(new PersonOption[0])));
        if (keepName != null) {
            for (PersonOption o : list) {
                if (o.name.equals(keepName)) { personBox.setSelectedItem(o); break; }
            }
        }
        populating = false;
        scheduleRefresh();
    }

    /**
     * 合并刷新入口：连续调用多个 setter（登记信息/关联人/候选/流水）时，
     * 只在当前事件批处理末尾执行一次全量 refresh（含人事档案 I/O），
     * 单独调用某个 setter 仍照常刷新。
     */
    private void scheduleRefresh() {
        if (refreshQueued) return;
        refreshQueued = true;
        SwingUtilities.invokeLater(() -> {
            refreshQueued = false;
            refresh();
        });
    }

    private static boolean containsName(List<PersonOption> list, String name) {
        for (PersonOption o : list) {
            if (o.name.equals(name)) return true;
        }
        return false;
    }

    private void refresh() {
        PersonOption option = (PersonOption) personBox.getSelectedItem();
        if (option == null) {
            chart.setData(null, new ArrayList<>(), null, new ArrayList<>(), new ArrayList<>());
            tableModel.setRows(null);
            tenureModel.setRows(null);
            countLabel.setText("0 条命中");
            emptyLabel.setText(subjectName == null ? "请选择分析主体" : "无关联人员档案");
            tenureEmptyLabel.setText(subjectName == null ? "请选择分析主体" : "该人员未上传人事档案");
            showEmpty(true);
            showTenureEmpty(true);
            return;
        }

        PersonnelRecord record = PersonnelCacheService.load(option.name, option.idCard);
        List<PersonnelRecord.ResumeEntry> entries = record != null && record.getResumeEntries() != null
                ? record.getResumeEntries() : new ArrayList<>();
        LocalDate establish = registration != null
                ? ShellIndexCalculator.parseDate(registration.getEstablishDate()) : null;

        List<DateRange> tenures = buildTenures(entries);
        List<Collision> collisions = TimeCollisionAnalyzer.analyze(option.name, entries, establish, bursts);
        chart.setData(option.name, tenures, establish, bursts, collisions);
        chart.setHighlight(0);
        tableModel.setRows(collisions);
        table.clearSelection();
        showDetail(null);
        tenureModel.setRows(tenures);
        tenureTable.clearSelection();
        countLabel.setText(collisions.size() + " 条命中");

        tenureEmptyLabel.setText("该人员未上传人事档案");
        showTenureEmpty(tenures.isEmpty());

        boolean noResume = entries.isEmpty();
        boolean noEvent = establish == null && bursts.isEmpty();
        if (noResume && noEvent) {
            emptyLabel.setText("该人员未上传人事档案，且企业无成立日期/爆发期数据");
            showEmpty(true);
        } else if (noResume) {
            emptyLabel.setText("该人员未上传人事档案，时间轴仅展示企业事件");
            showEmpty(true);
        } else if (collisions.isEmpty()) {
            emptyLabel.setText("未命中任何时间碰撞规则");
            showEmpty(true);
        } else {
            showEmpty(false);
        }
    }

    private void showEmpty(boolean emptyTable) {
        ((CardLayout) tableCards.getLayout()).show(tableCards, emptyTable ? "empty" : "table");
    }

    private void showTenureEmpty(boolean emptyTable) {
        ((CardLayout) tenureCards.getLayout()).show(tenureCards, emptyTable ? "empty" : "table");
    }

    /** 抽出可绘制的任期区间（图表编号 = 表格行序 = 列表下标 + 1） */
    private static List<DateRange> buildTenures(List<PersonnelRecord.ResumeEntry> entries) {
        List<DateRange> list = new ArrayList<>();
        if (entries == null) return list;
        LocalDate today = LocalDate.now();
        for (PersonnelRecord.ResumeEntry e : entries) {
            LocalDate start = TimeCollisionAnalyzer.startDate(e);
            LocalDate end = TimeCollisionAnalyzer.endDate(e, today);
            if (start == null || end == null) continue;
            if (end.isBefore(start)) end = start;
            list.add(new DateRange(start, end, e.unit, e.position, e.periodText, e.ongoing));
        }
        return list;
    }

    // ==================== 版式辅助 ====================

    private static JPanel buildCard(String title, JComponent body) {
        JPanel card = new JPanel(new BorderLayout(0, 8));
        card.setBackground(UIConstants.CARD_BG);
        card.setBorder(BorderFactory.createCompoundBorder(
                new RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_LG),
                BorderFactory.createEmptyBorder(12, 14, 12, 14)));

        JLabel label = new JLabel(title);
        label.setFont(UIConstants.SUBTITLE_FONT);
        label.setForeground(UIConstants.TEXT_PRIMARY);
        label.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 0));
        JPanel bar = new JPanel();
        bar.setBackground(UIConstants.PRIMARY_COLOR);
        bar.setPreferredSize(new Dimension(UIConstants.SECTION_BAR_W, UIConstants.SECTION_BAR_H));
        JPanel titleRow = new JPanel(new BorderLayout());
        titleRow.setOpaque(false);
        titleRow.add(bar, BorderLayout.WEST);
        titleRow.add(label, BorderLayout.CENTER);

        card.add(titleRow, BorderLayout.NORTH);
        card.add(body, BorderLayout.CENTER);
        return card;
    }

    private void styleTable(JTable t) {
        t.setFont(UIConstants.TABLE_BODY_FONT);
        t.setRowHeight(UIConstants.TABLE_ROW_HEIGHT);
        t.setShowGrid(false);
        t.setIntercellSpacing(new Dimension(0, 0));
        t.setFillsViewportHeight(true);
        t.setAutoCreateRowSorter(true);
        t.getTableHeader().setFont(UIConstants.TABLE_HEADER_FONT);
        t.getTableHeader().setBackground(UIConstants.TABLE_HEADER_BG);
        t.getTableHeader().setForeground(UIConstants.TABLE_HEADER_FG);
        t.getTableHeader().setPreferredSize(new Dimension(t.getTableHeader().getPreferredSize().width, UIConstants.TABLE_HEADER_HEIGHT));
        t.setDefaultRenderer(Object.class, new CollisionRenderer());
        t.getColumnModel().getColumn(0).setPreferredWidth(56);
        t.getColumnModel().getColumn(1).setPreferredWidth(340);
        t.getColumnModel().getColumn(2).setPreferredWidth(120);
        t.getColumnModel().getColumn(3).setPreferredWidth(120);
        t.getColumnModel().getColumn(4).setPreferredWidth(260);
    }

    private void styleTenureTable(JTable t) {
        t.setFont(UIConstants.TABLE_BODY_FONT);
        t.setRowHeight(UIConstants.TABLE_ROW_HEIGHT);
        t.setShowGrid(false);
        t.setIntercellSpacing(new Dimension(0, 0));
        t.setFillsViewportHeight(true);
        t.getTableHeader().setFont(UIConstants.TABLE_HEADER_FONT);
        t.getTableHeader().setBackground(UIConstants.TABLE_HEADER_BG);
        t.getTableHeader().setForeground(UIConstants.TABLE_HEADER_FG);
        t.getTableHeader().setPreferredSize(new Dimension(t.getTableHeader().getPreferredSize().width, UIConstants.TABLE_HEADER_HEIGHT));
        t.getTableHeader().setReorderingAllowed(false);
        t.setDefaultRenderer(Object.class, new PaddedRenderer());
        t.getColumnModel().getColumn(0).setPreferredWidth(44);
        t.getColumnModel().getColumn(1).setPreferredWidth(260);
        t.getColumnModel().getColumn(2).setPreferredWidth(150);
        t.getColumnModel().getColumn(3).setPreferredWidth(180);
        t.getColumnModel().getColumn(4).setPreferredWidth(100);
    }

    /** 顶部说明：自动换行（JLabel 不折行，长文案会被截断） */
    private static JPanel wrapCaption(String text) {
        JTextArea area = new JTextArea(text);
        area.setFont(UIConstants.CAPTION_FONT);
        area.setForeground(UIConstants.TEXT_PLACEHOLDER);
        area.setLineWrap(true);
        area.setWrapStyleWord(false);
        area.setOpaque(false);
        area.setEditable(false);
        area.setFocusable(false);
        area.setBorder(null);
        area.setMargin(new Insets(0, 0, 0, 0));
        JPanel holder = new JPanel(new BorderLayout());
        holder.setBackground(UIConstants.PAGE_BG);
        holder.setAlignmentX(Component.LEFT_ALIGNMENT);
        holder.add(area, BorderLayout.CENTER);
        return holder;
    }

    private static class PersonOption {
        final String name;
        final String role;
        final String idCard;

        PersonOption(String name, String role, String idCard) {
            this.name = name;
            this.role = role == null || role.trim().isEmpty() ? "关联人" : role.trim();
            this.idCard = idCard;
        }

        @Override
        public String toString() {
            return name + " · " + role;
        }
    }

    private static class CollisionModel extends AbstractTableModel {
        private final String[] COLUMNS = {"规则", "命中描述", "时间", "强度", "说明"};
        private List<Collision> rows = new ArrayList<>();

        void setRows(List<Collision> list) {
            rows = list != null ? list : new ArrayList<>();
            fireTableDataChanged();
        }

        Collision getRow(int i) {
            return i >= 0 && i < rows.size() ? rows.get(i) : null;
        }

        int indexOf(Collision c) {
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i) == c) return i;
            }
            return -1;
        }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return COLUMNS.length; }
        @Override public String getColumnName(int c) { return COLUMNS[c]; }
        @Override public boolean isCellEditable(int r, int c) { return false; }

        @Override
        public Object getValueAt(int r, int c) {
            Collision col = rows.get(r);
            switch (c) {
                case 0: return col.getRule();
                case 1: return col.getDescription();
                case 2: return col.getAnchor() != null ? col.getAnchor().toString() : "—";
                case 3: return col.getStrength();
                default: return col.getDetail();
            }
        }
    }

    private static class CollisionRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focused, int row, int col) {
            Component c = super.getTableCellRendererComponent(table, value, selected, focused, row, col);
            setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
            if (selected) return c;

            Color fg = UIConstants.TEXT_PRIMARY;
            if (table.getModel() instanceof CollisionModel) {
                CollisionModel model = (CollisionModel) table.getModel();
                Collision item = model.getRow(table.convertRowIndexToModel(row));
                if (item != null && col == 0) {
                    fg = item.getSeverity() >= 3 ? UIConstants.RISK_SEVERE_FG
                            : item.getSeverity() == 2 ? UIConstants.RISK_HIGH_FG : UIConstants.RISK_MID_FG;
                    setFont(UIConstants.TABLE_BOLD_FONT);
                } else {
                    setFont(UIConstants.TABLE_BODY_FONT);
                }
            }
            setForeground(fg);
            setToolTipText(col == 4 ? String.valueOf(value) : null);
            return c;
        }
    }

    /** 任职区间表：行序即时间轴条内编号 */
    private static class TenureModel extends AbstractTableModel {
        private final String[] COLUMNS = {"序号", "单位", "职务", "起止时间", "时长"};
        private List<DateRange> rows = new ArrayList<>();

        void setRows(List<DateRange> list) {
            rows = list != null ? list : new ArrayList<>();
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return COLUMNS.length; }
        @Override public String getColumnName(int c) { return COLUMNS[c]; }
        @Override public boolean isCellEditable(int r, int c) { return false; }

        @Override
        public Object getValueAt(int r, int c) {
            DateRange d = rows.get(r);
            switch (c) {
                case 0: return r + 1;
                case 1: return blankToDash(d.unit);
                case 2: return blankToDash(d.position);
                case 3: return d.periodText == null || d.periodText.trim().isEmpty()
                        ? d.start + " ~ " + (d.ongoing ? "至今" : d.end) : d.periodText;
                default: return d.duration;
            }
        }

        private static String blankToDash(String s) {
            return s == null || s.trim().isEmpty() ? "—" : s.trim();
        }

        DateRange getRow(int i) {
            return i >= 0 && i < rows.size() ? rows.get(i) : null;
        }
    }

    /** 表格通用留白渲染（不加颜色，选中沿用主题蓝） */
    private static class PaddedRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focused, int row, int col) {
            Component c = super.getTableCellRendererComponent(table, value, selected, focused, row, col);
            setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
            if (!selected) setForeground(UIConstants.TEXT_PRIMARY);
            return c;
        }
    }

    /** 横向甘特时间轴：任期区间 + 企业事件 + 重叠高亮 */
    private class GanttChart extends JComponent {
        private List<DateRange> tenures = new ArrayList<>();
        private List<BurstPeriod> burstList = new ArrayList<>();
        private List<Collision> hits = new ArrayList<>();
        private LocalDate establish;
        private String person;
        /** 高亮的任期编号（1 起），0 表示无 */
        private int highlightIndex;
        /** 当前选中的命中（点红框或表行），绘制时加粗 */
        private Collision selectedHit;
        private java.util.function.Consumer<Collision> hitClickHandler = c -> { };

        // 绘制期缓存的坐标范围，供 tooltip 反查
        private LocalDate rangeStart;
        private LocalDate rangeEnd;
        private long totalDays = 1;

        GanttChart() {
            setOpaque(true);
            setBackground(UIConstants.CARD_BG);
            setToolTipText("");
            // 默认最小高度（刻度 + 两条泳道 + 图例 + 底部留白，确保小窗口也完整）
            setPreferredSize(new Dimension(800, 220));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    handleClick(e);
                }
            });
        }

        void setHitClickHandler(java.util.function.Consumer<Collision> handler) {
            this.hitClickHandler = handler != null ? handler : c -> { };
        }

        void setSelectedHit(Collision hit) {
            this.selectedHit = hit;
            repaint();
        }

        /** 点红框 → 回调对应命中；点空白 → null 清除选中 */
        private void handleClick(MouseEvent e) {
            if (rangeStart == null || hits.isEmpty()) {
                hitClickHandler.accept(null);
                return;
            }
            int left = LABEL_WIDTH;
            int right = Math.max(left + 40, getWidth() - 16);
            if (e.getX() < left || e.getX() > right) {
                hitClickHandler.accept(null);
                return;
            }
            LocalDate day = dateAt(e.getX(), left, right);
            boolean tenureLane = e.getY() < EVENT_LANE - 2;
            Collision best = null;
            long bestSpan = Long.MAX_VALUE;
            for (Collision c : hits) {
                if (c.isTenureLane() != tenureLane) continue;
                LocalDate from = c.getSpanStart();
                LocalDate to = c.getSpanEnd();
                if (from == null) continue;
                if (to == null || to.isBefore(from)) to = from;
                if (day.isBefore(from) || day.isAfter(to)) continue;
                long span = ChronoUnit.DAYS.between(from, to);
                if (span < bestSpan) {  // 取最具体的那一条（多框重叠时）
                    bestSpan = span;
                    best = c;
                }
            }
            hitClickHandler.accept(best);
        }

        private LocalDate dateAt(int x, int left, int right) {
            double frac = (x - left) / (double) Math.max(1, right - left);
            frac = Math.max(0, Math.min(1, frac));
            return rangeStart.plusDays(Math.round(frac * totalDays));
        }

        void setData(String person, List<DateRange> tenures,
                     LocalDate establish, List<BurstPeriod> burstList, List<Collision> hits) {
            this.person = person;
            this.tenures = tenures != null ? tenures : new ArrayList<>();
            this.establish = establish;
            this.burstList = burstList != null ? burstList : new ArrayList<>();
            this.hits = hits != null ? hits : new ArrayList<>();
            this.selectedHit = null;
            // 根据任期条数动态算高度：刻度 + 事件 + 每条任期 + 底部 padding，确保所有任期都能显示完整
            int tenureCount = this.tenures.size();
            int newHeight = TIME_LANE + 6 /* 刻度底部到轴顶 */
                    + EVENT_LANE + LANE_HEIGHT + 4 /* 事件 lane 到底 */
                    + Math.max(1, tenureCount) * LANE_HEIGHT
                    + 36 /* 底部 padding，含两行图例 + 留白 */;
            Dimension cur = getPreferredSize();
            setPreferredSize(new Dimension(cur != null ? cur.width : 800, Math.max(220, newHeight)));
            revalidate();
            repaint();
        }

        void setHighlight(int index) {
            this.highlightIndex = Math.max(0, index);
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                    RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setColor(UIConstants.CARD_BG);
            g2.fillRect(0, 0, getWidth(), getHeight());

            if (tenures.isEmpty() && establish == null && burstList.isEmpty()) {
                drawEmpty(g2, person == null ? "暂无可绘制的时间数据" : "无任期与事件数据");
                g2.dispose();
                return;
            }

            computeRange(tenures);
            int left = LABEL_WIDTH;
            int right = Math.max(left + 40, getWidth() - 16);

            // 刻度线 + 年份标签
            g2.setFont(UIConstants.CAPTION_FONT);
            FontMetrics fmSmall = g2.getFontMetrics();
            int yearStep = yearStep();
            int lastLabeledYear = -1;
            LocalDate tick = LocalDate.of(rangeStart.getYear(), 1, 1);
            if (tick.isBefore(rangeStart)) tick = tick.plusYears(1);
            while (!tick.isAfter(rangeEnd)) {
                int x = xFor(tick, left, right);
                g2.setColor(UIConstants.BORDER_COLOR);
                g2.drawLine(x, TIME_LANE, x, EVENT_LANE + LANE_HEIGHT + 4);
                String label = String.valueOf(tick.getYear());
                g2.setColor(UIConstants.TEXT_PLACEHOLDER);
                g2.drawString(label, x - fmSmall.stringWidth(label) / 2, 14);
                lastLabeledYear = tick.getYear();
                tick = tick.plusYears(yearStep);
            }
            // 轴尾年份：避免最后一个刻度停在中间、右侧留一段无标注
            if (rangeEnd.getYear() - lastLabeledYear >= Math.max(2, yearStep / 2)) {
                String label = String.valueOf(rangeEnd.getYear());
                g2.setColor(UIConstants.BORDER_COLOR);
                g2.drawLine(right, TIME_LANE, right, EVENT_LANE + LANE_HEIGHT + 4);
                g2.setColor(UIConstants.TEXT_PLACEHOLDER);
                g2.drawString(label, right - fmSmall.stringWidth(label), 14);
            }

            // 泳道名
            g2.setFont(UIConstants.CAPTION_FONT);
            g2.setColor(UIConstants.TEXT_PLACEHOLDER);
            g2.drawString("任职经历", 8, TIME_LANE + 15);
            g2.drawString("资金爆发", 8, EVENT_LANE + 15);

            // 任职区间条（蓝：人在任）；条内只放编号，单位/职务见下方「任职区间」表
            g2.setFont(UIConstants.CAPTION_FONT.deriveFont(Font.BOLD));
            FontMetrics fm = g2.getFontMetrics();
            for (int i = 0; i < tenures.size(); i++) {
                DateRange t = tenures.get(i);
                if (!inWindow(t)) continue;
                int x1 = xFor(t.start, left, right);
                int x2 = xFor(t.end, left, right);
                // 连续任期之间留 1px 白隙，避免多段连成一条长带
                int w = Math.max(4, x2 - x1 - 1);
                g2.setColor(UIConstants.PRIMARY_BORDER);
                g2.fill(new RoundRectangle2D.Float(x1, TIME_LANE, w, LANE_HEIGHT, 8, 8));
                g2.setColor(UIConstants.PRIMARY_COLOR);
                g2.draw(new RoundRectangle2D.Float(x1, TIME_LANE, w, LANE_HEIGHT, 8, 8));
                String num = String.valueOf(i + 1);
                int nw = fm.stringWidth(num);
                if (w >= nw + 8) {
                    g2.setColor(UIConstants.PRIMARY_ACTIVE);
                    g2.drawString(num, x1 + (w - nw) / 2, TIME_LANE + 15);
                }
            }
            g2.setFont(UIConstants.CAPTION_FONT);

            // 爆发期按月聚合为热力块：密集爆发不再变成锯齿栅栏，颜色取该月最高净流出率
            Map<YearMonth, Double> monthRatio = new TreeMap<>();
            for (BurstPeriod b : burstList) {
                YearMonth fromMonth = YearMonth.from(b.getStart());
                YearMonth toMonth = YearMonth.from(b.getEnd());
                for (YearMonth m = fromMonth; !m.isAfter(toMonth); m = m.plusMonths(1)) {
                    Double old = monthRatio.get(m);
                    if (old == null || b.getNetOutflowRatio() > old) {
                        monthRatio.put(m, b.getNetOutflowRatio());
                    }
                }
            }
            for (Map.Entry<YearMonth, Double> entry : monthRatio.entrySet()) {
                YearMonth m = entry.getKey();
                if (m.isBefore(YearMonth.from(rangeStart)) || m.isAfter(YearMonth.from(rangeEnd))) continue;
                int x1 = xFor(m.atDay(1), left, right);
                int x2 = xFor(m.plusMonths(1).atDay(1), left, right);
                int w = Math.max(2, x2 - x1);
                double ratio = entry.getValue();
                g2.setColor(ratio >= 0.95 ? UIConstants.RISK_SEVERE_FG
                        : ratio >= 0.8 ? UIConstants.RISK_HIGH_FG : UIConstants.RISK_MID_FG);
                g2.fill(new RoundRectangle2D.Float(x1, EVENT_LANE, w, LANE_HEIGHT, 3, 3));
            }

            // 命中规则时段：红框与下方「命中规则」表逐条对应（R1/R4 在任职泳道，R2/R3 在爆发泳道）
            for (Collision c : hits) {
                LocalDate from = c.getSpanStart();
                LocalDate to = c.getSpanEnd();
                if (from == null) continue;
                if (to == null || to.isBefore(from)) to = from;
                int x1 = xFor(from, left, right);
                int x2 = xFor(to, left, right);
                int w = Math.max(4, x2 - x1);
                boolean selected = c == selectedHit;
                g2.setColor(selected ? UIConstants.PRIMARY_ACTIVE : UIConstants.RISK_SEVERE_FG);
                g2.setStroke(new BasicStroke(selected ? 3f : 2f));
                if (c.isTenureLane()) {
                    g2.draw(new RoundRectangle2D.Float(x1, TIME_LANE + 1,
                            Math.max(4, w - 1), LANE_HEIGHT - 2, 7, 7));
                } else {
                    // 爆发泳道：框画在色块外侧，避免与红色月块糊在一起
                    g2.draw(new RoundRectangle2D.Float(x1, EVENT_LANE - 2,
                            Math.max(4, w), LANE_HEIGHT + 4, 4, 4));
                }
                g2.setStroke(new BasicStroke(1f));
            }

            // 表格行选中的任期：深蓝描边（画在最后，避免被重叠/爆发条压住）
            if (highlightIndex >= 1 && highlightIndex <= tenures.size()) {
                DateRange t = tenures.get(highlightIndex - 1);
                if (inWindow(t)) {
                    int x1 = xFor(t.start, left, right);
                    int x2 = xFor(t.end, left, right);
                    int w = Math.max(4, x2 - x1 - 1);
                    g2.setColor(UIConstants.PRIMARY_ACTIVE);
                    g2.setStroke(new BasicStroke(2f));
                    g2.draw(new RoundRectangle2D.Float(x1 - 1, TIME_LANE - 1,
                            w + 2, LANE_HEIGHT + 2, 8, 8));
                    g2.setStroke(new BasicStroke(1f));
                }
            }

            // 成立日：竖向虚线 + 标记
            if (establish != null) {
                int x = xFor(establish, left, right);
                g2.setColor(UIConstants.WARNING_COLOR);
                Stroke old = g2.getStroke();
                g2.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER,
                        10f, new float[]{3f, 3f}, 0f));
                g2.drawLine(x, TIME_LANE - 2, x, EVENT_LANE + LANE_HEIGHT + 2);
                g2.setStroke(old);
                // 圆点画在爆发泳道中线，避免被热力块吞掉
                g2.setColor(UIConstants.CARD_BG);
                g2.fillOval(x - 5, EVENT_LANE + LANE_HEIGHT / 2 - 5, 10, 10);
                g2.setColor(UIConstants.WARNING_COLOR);
                g2.fillOval(x - 3, EVENT_LANE + LANE_HEIGHT / 2 - 3, 6, 6);
                // 标签移到顶部，白底衬垫防止压住刻度/条
                String label = "成立 " + establish;
                int w = fm.stringWidth(label);
                int tx = Math.min(Math.max(x + 6, left), right - w);
                g2.setColor(UIConstants.CARD_BG);
                g2.fillRect(tx - 2, 18, w + 4, 12);
                g2.setColor(UIConstants.RISK_MID_FG);
                g2.drawString(label, tx, 28);
            }

            // 图例：一行讲语义，一行讲爆发月颜色的净流出率分档
            int legendY = EVENT_LANE + LANE_HEIGHT + 24;
            g2.setFont(UIConstants.CAPTION_FONT);
            int x = 8;
            g2.setColor(UIConstants.PRIMARY_BORDER);
            g2.fillRoundRect(x, legendY, 16, 8, 4, 4);
            x += 20;
            g2.setColor(UIConstants.TEXT_PLACEHOLDER);
            String s1 = "任职区间（条内数字=下表序号）";
            g2.drawString(s1, x, legendY + 8);
            x += fm.stringWidth(s1) + 16;

            g2.setColor(UIConstants.PRIMARY_BORDER);
            g2.fillRoundRect(x, legendY, 16, 8, 4, 4);
            g2.setColor(UIConstants.RISK_SEVERE_FG);
            g2.setStroke(new BasicStroke(1.2f));
            g2.drawRoundRect(x + 1, legendY + 1, 13, 6, 3, 3);
            g2.setStroke(new BasicStroke(1f));
            x += 20;
            g2.setColor(UIConstants.TEXT_PLACEHOLDER);
            String s2 = "红框=命中时段（与下表逐条对应）";
            g2.drawString(s2, x, legendY + 8);
            x += fm.stringWidth(s2) + 16;

            g2.setColor(UIConstants.WARNING_COLOR);
            g2.fillOval(x, legendY, 8, 8);
            x += 12;
            g2.setColor(UIConstants.TEXT_PLACEHOLDER);
            g2.drawString("企业成立日", x, legendY + 8);

            // 第二行：爆发月配色
            int y2 = legendY + 20;
            x = 8;
            g2.setColor(UIConstants.TEXT_PLACEHOLDER);
            String s3 = "资金爆发月（颜色=该月最高净流出率）";
            g2.drawString(s3, x, y2 + 8);
            x += fm.stringWidth(s3) + 12;
            x = legendChip(g2, x, y2, UIConstants.RISK_MID_FG, "<80%");
            x = legendChip(g2, x, y2, UIConstants.RISK_HIGH_FG, "80-95%");
            legendChip(g2, x, y2, UIConstants.RISK_SEVERE_FG, "≥95%");

            g2.dispose();
        }

        /** 画一个色块+文字，返回下一个起始 x */
        private int legendChip(Graphics2D g2, int x, int y, Color color, String text) {
            g2.setColor(color);
            g2.fillRoundRect(x, y, 12, 8, 3, 3);
            g2.setColor(UIConstants.TEXT_PLACEHOLDER);
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(text, x + 16, y + 8);
            return x + 16 + fm.stringWidth(text) + 16;
        }

        private void drawEmpty(Graphics2D g2, String text) {
            g2.setFont(UIConstants.LABEL_FONT);
            g2.setColor(UIConstants.TEXT_PLACEHOLDER);
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(text, (getWidth() - fm.stringWidth(text)) / 2, getHeight() / 2);
        }

        private int yearStep() {
            int years = rangeEnd.getYear() - rangeStart.getYear() + 1;
            if (years <= 8) return 1;
            return (int) Math.ceil(years / 8.0);
        }

        private int xFor(LocalDate date, int left, int right) {
            long days = ChronoUnit.DAYS.between(rangeStart, date);
            double frac = Math.max(0, Math.min(1, days / (double) totalDays));
            return left + (int) Math.round(frac * (right - left));
        }

        private void computeRange(List<DateRange> tenures) {
            // 只看与企业生命周期相关的窗口：成立前 2 年 ~ 最近事件/今天。
            // 早期求学/入职经历会把 40 年压进 900px，条与爆发期挤成栅栏，直接裁掉更易读。
            LocalDate start;
            if (establish != null) {
                start = establish.minusYears(2);
            } else if (!burstList.isEmpty()) {
                start = burstList.get(0).getStart().minusYears(2);
            } else if (!tenures.isEmpty()) {
                start = tenures.get(0).start;
            } else {
                start = LocalDate.now().minusYears(5);
            }

            LocalDate end = LocalDate.now();
            if (establish != null && establish.isAfter(end)) end = establish;
            for (BurstPeriod b : burstList) {
                LocalDate e = b.getEnd().plusMonths(6);
                if (e.isAfter(end)) end = e;
            }
            if (end.isBefore(start)) end = start.plusYears(1);
            if (ChronoUnit.DAYS.between(start, end) < 365) end = start.plusYears(1);
            rangeStart = start;
            rangeEnd = end;
            totalDays = Math.max(1, ChronoUnit.DAYS.between(start, end));
        }

        /** 任期是否落在窗口内（与窗口相交即算） */
        private boolean inWindow(DateRange t) {
            return !t.end.isBefore(rangeStart) && !t.start.isAfter(rangeEnd);
        }

        @Override
        public String getToolTipText(MouseEvent e) {
            if (rangeStart == null) return null;
            int left = LABEL_WIDTH;
            int right = Math.max(left + 40, getWidth() - 16);
            if (e.getX() < left || e.getX() > right) return null;
            double frac = (e.getX() - left) / (double) (right - left);
            LocalDate day = rangeStart.plusDays(Math.round(frac * totalDays));

            StringBuilder sb = new StringBuilder("<html>");
            sb.append("<b>").append(day).append("</b>");
            boolean any = false;
            for (int t = 0; t < tenures.size(); t++) {
                DateRange tenure = tenures.get(t);
                if (day.isBefore(tenure.start) || day.isAfter(tenure.end)) continue;
                sb.append("<br>任期").append(t + 1).append("：").append(tenure.unit)
                        .append(tenure.position == null || tenure.position.trim().isEmpty()
                                ? "" : " · " + tenure.position)
                        .append("（").append(tenure.periodText).append("）");
                any = true;
            }
            YearMonth month = YearMonth.from(day);
            int burstCount = 0;
            double maxRatio = 0;
            for (BurstPeriod b : burstList) {
                if (month.isBefore(YearMonth.from(b.getStart()))
                        || month.isAfter(YearMonth.from(b.getEnd()))) continue;
                burstCount++;
                maxRatio = Math.max(maxRatio, b.getNetOutflowRatio());
            }
            if (burstCount > 0) {
                sb.append("<br>爆发：").append(month).append(" 共 ").append(burstCount)
                        .append(" 段，最高净流出率 ").append(Math.round(maxRatio * 100)).append("%");
                any = true;
            }
            if (establish != null && Math.abs(ChronoUnit.DAYS.between(establish, day)) <= 2) {
                sb.append("<br>企业成立：").append(establish);
                any = true;
            }
            sb.append("</html>");
            return any ? sb.toString() : null;
        }
    }

    private static class DateRange {
        final LocalDate start;
        final LocalDate end;
        final String unit;
        final String position;
        final String periodText;
        final boolean ongoing;
        final String duration;

        DateRange(LocalDate start, LocalDate end, String unit, String position,
                  String periodText, boolean ongoing) {
            this.start = start;
            this.end = end;
            this.unit = unit == null ? "" : unit.trim();
            this.position = position == null ? "" : position.trim();
            this.periodText = periodText == null ? "" : periodText.trim();
            this.ongoing = ongoing;
            this.duration = durationText(start, end, ongoing);
        }

        private static String durationText(LocalDate start, LocalDate end, boolean ongoing) {
            long months = ChronoUnit.MONTHS.between(start, end) + 1;
            if (months <= 0) months = 1;
            String base = months < 12 ? months + " 个月"
                    : (months / 12) + " 年" + (months % 12 == 0 ? "" : " " + (months % 12) + " 个月");
            return ongoing ? base + "（至今）" : base;
        }
    }
}
