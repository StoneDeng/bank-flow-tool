package com.bankflow.ui.visualization;

import com.bankflow.model.TransactionRecord;
import com.bankflow.ui.UIConstants;
import com.bankflow.ui.theme.RoundedLineBorder;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static com.bankflow.ui.visualization.TabUIHelper.*;

/**
 * 现金柜员碰撞页签：目标人员取现存现对应的「交易柜员号」，是否也被其他主体使用。
 * <p>
 * 分组口径为「交易网点 + 柜员号」：不同银行的柜员号各自编号，跨行同号不可比。
 * 数据来源是流水里的现金交易，农行批量查询不返回该字段，此时页面给出提示而非空表。
 */
public class TellerCollisionTab extends JPanel {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Pattern WS = Pattern.compile("[\\s　​]");
    /** 同日存取命中行的底色（浅红） */
    private static final Color HIT_BG = UIConstants.COLLISION_HIT_BG;

    private final JLabel hintLabel = new JLabel();
    private final JLabel summaryLabel = new JLabel();

    private final DefaultTableModel collisionModel;
    private final JTable collisionTable;
    private final DefaultTableModel detailModel;
    private final JTable detailTable;

    private String targetPerson;
    private List<TransactionRecord> globalRecords;

    /** 网点|柜员号 → (主体 → 该主体在该柜员处的现金交易) */
    private Map<String, Map<String, List<TransactionRecord>>> index;
    private List<TransactionRecord> indexSource;
    /** 索引构建失败原因；非空表示构建异常，需与「数据确实不含柜员号字段」区分提示 */
    private String buildError;
    /** 主体名称（清洗后 → 展示用原名），同名账号统一展示 */
    private Map<String, String> displayNames = new HashMap<>();
    private SwingWorker<Map<String, Map<String, List<TransactionRecord>>>, Void> worker;
    /** 碰撞表格每一行对应的分组 key，用于联动下方明细 */
    private final List<String> rowKeys = new ArrayList<>();
    /** 明细表每行对应的记录，双击穿透汇总流水时取原始行 */
    private final List<TransactionRecord> detailRecords = new ArrayList<>();
    /** 同日存取命中：分组 key → 命中日期集合（本主体与其他主体同日一存一取） */
    private final Map<String, Set<String>> hitDatesByGroup = new HashMap<>();
    /** 同日存取参与记录：分组 key → 主体日期方向（进/出），用于明细标红 */
    private final Map<String, Set<String>> hitRecordsByGroup = new HashMap<>();
    /** 当前选中分组的命中记录集合 */
    private Set<String> currentHitMarks = Collections.emptySet();
    private java.util.function.Consumer<List<String>> penetrateCallback;

    public TellerCollisionTab() {
        setLayout(new BorderLayout(0, UIConstants.SPACING_SM));
        setBackground(PAGE_BG);
        setBorder(BorderFactory.createEmptyBorder(UIConstants.SPACING_SM, 0,
                0, 0));

        // 顶部说明行：统计摘要靠左（页签标题已说明内容，不再重复）；行高与人员列表页签一致
        JPanel header = new JPanel(new BorderLayout(0, 4));
        header.setOpaque(false);

        summaryLabel.setFont(CAPTION_FONT);
        summaryLabel.setForeground(TEXT_SECONDARY);
        header.add(summaryLabel, BorderLayout.NORTH);

        // 提示只在异常/空数据时出现（正常状态不留提示行）
        hintLabel.setFont(CAPTION_FONT);
        hintLabel.setForeground(TEXT_SECONDARY);
        hintLabel.setVisible(false);
        header.add(hintLabel, BorderLayout.SOUTH);
        add(header, BorderLayout.NORTH);

        collisionModel = new DefaultTableModel(
                new String[]{"网点", "柜员号", "本主体（笔数 / 金额）",
                        "其他主体（笔数 / 金额）", "时间范围（本主体 | 对方）"}, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        collisionTable = new JTable(collisionModel);
        styleDataTable(collisionTable);
        collisionTable.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        collisionTable.getColumnModel().getColumn(0).setPreferredWidth(150); // 网点
        collisionTable.getColumnModel().getColumn(1).setPreferredWidth(60);  // 柜员号
        collisionTable.getColumnModel().getColumn(2).setPreferredWidth(110); // 本主体
        collisionTable.getColumnModel().getColumn(3).setPreferredWidth(270); // 其他主体
        collisionTable.getColumnModel().getColumn(4).setPreferredWidth(330); // 时间范围
        collisionTable.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                           boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                Set<String> hitDates = (row >= 0 && row < rowKeys.size()) ? hitDatesByGroup.get(rowKeys.get(row)) : null;
                if (isSelected) {
                    setBackground(TABLE_SELECTED_BG);
                    setForeground(Color.BLACK);
                    setFont(table.getFont());
                } else if (hitDates != null) {
                    // 同日存取命中：整行浅红底 + 红粗体
                    setBackground(HIT_BG);
                    setForeground(DANGER_COLOR);
                    setFont(table.getFont().deriveFont(Font.BOLD));
                } else {
                    setBackground(row % 2 == 0 ? Color.WHITE : TABLE_ROW_ALT_BG);
                    setForeground(TEXT_PRIMARY);
                    setFont(table.getFont());
                }
                setToolTipText(hitDates != null
                        ? "同日存取：" + String.join("、", hitDates) + "（本主体与其他主体经该柜员一存一取，疑似柜台过账）"
                        : null);
                setBorder(BorderFactory.createEmptyBorder(5, 12, 5, 12));
                return this;
            }
        });
        collisionTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) showDetailForSelectedRow();
        });

        detailModel = new DefaultTableModel(
                new String[]{"主体", "交易时间", "金额", "借贷", "摘要", "网点", "柜员号"}, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        detailTable = new JTable(detailModel);
        styleDataTable(detailTable);
        detailTable.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        detailTable.getColumnModel().getColumn(0).setPreferredWidth(120);
        detailTable.getColumnModel().getColumn(1).setPreferredWidth(140);
        detailTable.getColumnModel().getColumn(2).setPreferredWidth(100);
        detailTable.getColumnModel().getColumn(3).setPreferredWidth(60);
        detailTable.getColumnModel().getColumn(4).setPreferredWidth(220);
        detailTable.getColumnModel().getColumn(5).setPreferredWidth(160);
        detailTable.getColumnModel().getColumn(6).setPreferredWidth(80);
        detailTable.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                           boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                boolean hit = false;
                if (row >= 0 && row < detailRecords.size() && !currentHitMarks.isEmpty()) {
                    TransactionRecord r = detailRecords.get(row);
                    if (r != null && r.time != null) {
                        String dc = r.debitCredit != null ? r.debitCredit.trim() : "";
                        String dir = dc.contains("进") ? "进" : (dc.contains("出") ? "出" : null);
                        if (dir != null) {
                            hit = currentHitMarks.contains(clean(r.name != null ? r.name.trim() : "")
                                    + "" + r.time.format(DAY) + "" + dir);
                        }
                    }
                }
                if (isSelected) {
                    setBackground(TABLE_SELECTED_BG);
                    setForeground(Color.BLACK);
                    setFont(table.getFont());
                } else if (hit) {
                    setBackground(HIT_BG);
                    setForeground(DANGER_COLOR);
                    setFont(table.getFont().deriveFont(Font.BOLD));
                } else {
                    setBackground(row % 2 == 0 ? Color.WHITE : TABLE_ROW_ALT_BG);
                    setForeground(TEXT_PRIMARY);
                    setFont(table.getFont());
                }
                setBorder(BorderFactory.createEmptyBorder(5, 12, 5, 12));
                return this;
            }
        });
        detailTable.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() != 2) return;
                int row = detailTable.getSelectedRow();
                if (row < 0 || row >= detailRecords.size()) return;
                TransactionRecord record = detailRecords.get(row);
                if (record != null && record.originalRow != null && !record.originalRow.isEmpty()
                        && penetrateCallback != null) {
                    penetrateCallback.accept(record.originalRow);
                }
            }

            @Override
            public void mouseEntered(java.awt.event.MouseEvent e) {
                detailTable.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            }
        });

        // 上下两个列表各包一张白色圆角卡（与企业画像「资金爆发期」页签一致）
        JPanel topCard = buildCard("柜员碰撞一览", wrap(collisionTable));
        JPanel bottomCard = buildCard("现金交易明细", wrap(detailTable));

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, topCard, bottomCard);
        split.setResizeWeight(0.55);
        split.setBorder(null);
        split.setDividerSize(6);
        split.setBackground(PAGE_BG);
        add(split, BorderLayout.CENTER);

        clear();
    }

    /**
     * 推送数据。globalRecords 为全量流水（跨主体），targetPerson 为当前分析主体。
     * 索引按流水列表对象同一性缓存：建一次后切换主体只做一次内存查询。
     */
    public void setData(List<TransactionRecord> globalRecords, String targetPerson) {
        this.targetPerson = targetPerson;
        this.globalRecords = globalRecords;

        if (globalRecords == null || globalRecords.isEmpty()) {
            index = null;
            indexSource = null;
            clear();
            setHint("暂无流水数据");
            return;
        }
        if (index != null && indexSource == globalRecords) {
            renderRows();
            return;
        }
        startBuild(globalRecords);
    }

    public void clear() {
        if (worker != null && !worker.isDone()) {
            worker.cancel(true);
            worker = null;
        }
        targetPerson = null;
        globalRecords = null;
        index = null;
        indexSource = null;
        buildError = null;
        displayNames = new HashMap<>();
        rowKeys.clear();
        detailRecords.clear();
        hitDatesByGroup.clear();
        hitRecordsByGroup.clear();
        currentHitMarks = Collections.emptySet();
        collisionModel.setRowCount(0);
        detailModel.setRowCount(0);
        summaryLabel.setText("");
        setHint("");
    }

    /** 设置提示文字；空文字时隐藏该行，让标题保持一行 */
    private void setHint(String text) {
        hintLabel.setText(text != null ? text : "");
        hintLabel.setVisible(!hintLabel.getText().isEmpty());
    }

    private void startBuild(final List<TransactionRecord> records) {
        int rows = records == null ? 0 : records.size();
        boolean cancelRestart = worker != null && !worker.isDone();
        if (cancelRestart) {
            com.bankflow.util.TimingLogger.record("click.teller.build", 0,
                    "action=cancel-and-restart rows=" + rows);
        } else {
            com.bankflow.util.TimingLogger.record("click.teller.build", 0,
                    "action=start rows=" + rows);
        }
        com.bankflow.util.TimingLogger.start("click.teller.build");
        if (worker != null && !worker.isDone()) {
            worker.cancel(true);
        }
        setHint("正在扫描全量现金交易…");
        summaryLabel.setText("");
        buildError = null;
        collisionModel.setRowCount(0);
        detailModel.setRowCount(0);
        rowKeys.clear();

        worker = new SwingWorker<Map<String, Map<String, List<TransactionRecord>>>, Void>() {
            @Override
            protected Map<String, Map<String, List<TransactionRecord>>> doInBackground() {
                long scanT0 = System.nanoTime();
                Map<String, Map<String, List<TransactionRecord>>> idx = new HashMap<>();
                Map<String, String> names = new HashMap<>();
                int seen = 0;
                for (TransactionRecord r : records) {
                    // 切换主体时旧任务可能被取消，定期响应中断
                    if ((++seen & 0x1FFF) == 0 && isCancelled()) return null;
                    if (r == null || !r.isCashTransaction) continue;
                    String teller = r.teller != null ? r.teller.trim() : "";
                    if (teller.isEmpty()) continue;
                    String rawName = r.name != null ? r.name.trim() : "";
                    if (rawName.isEmpty()) continue;
                    String personKey = clean(rawName);
                    String branch = r.tradeBranch != null ? r.tradeBranch.trim() : "";
                    String key = branch + "\u0001" + teller;
                    idx.computeIfAbsent(key, k -> new LinkedHashMap<>())
                            .computeIfAbsent(personKey, k -> new ArrayList<>())
                            .add(r);
                    names.putIfAbsent(personKey, rawName);
                }
                if (isCancelled()) {
                    com.bankflow.util.TimingLogger.record("click.teller.scan",
                            (System.nanoTime() - scanT0) / 1_000_000, "action=cancelled");
                    return null;
                }
                com.bankflow.util.TimingLogger.record("click.teller.scan",
                        (System.nanoTime() - scanT0) / 1_000_000,
                        "rows=" + rows + " groups=" + idx.size() + " names=" + names.size());
                synchronized (TellerCollisionTab.this) {
                    displayNames = names;
                }
                return idx;
            }

            @Override
            protected void done() {
                if (isCancelled()) {
                    com.bankflow.util.TimingLogger.record("click.teller.build", 0, "action=abandoned");
                    return;
                }
                try {
                    index = get();
                    buildError = null;
                } catch (java.util.concurrent.CancellationException ce) {
                    // 已被新的分析任务取代，不属于构建失败
                    com.bankflow.util.TimingLogger.record("click.teller.build", 0, "action=superseded");
                    return;
                } catch (Exception e) {
                    // 构建异常不能吞掉：记录原因并记日志，避免界面误报「数据不含柜员号字段」
                    index = Collections.emptyMap();
                    Throwable cause = e.getCause() != null ? e.getCause() : e;
                    buildError = cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
                    com.bankflow.util.BankFlowLogger.error(TellerCollisionTab.class,
                            "柜员号索引构建失败: " + buildError, e);
                }
                indexSource = records;
                renderRows();
                com.bankflow.util.TimingLogger.stop("click.teller.build",
                        "action=done rows=" + collisionModel.getRowCount()
                                + " groups=" + (index == null ? 0 : index.size()));
            }
        };
        worker.execute();
    }

    private void renderRows() {
        long renderT0 = System.nanoTime();
        collisionModel.setRowCount(0);
        detailModel.setRowCount(0);
        rowKeys.clear();
        hitDatesByGroup.clear();
        hitRecordsByGroup.clear();
        currentHitMarks = Collections.emptySet();

        if (index == null) return;
        String targetKey = clean(targetPerson != null ? targetPerson : "");

        int collisionGroups = 0;
        int targetTellerGroups = 0;
        int sameDayHitGroups = 0;
        List<String> keys = new ArrayList<>(index.keySet());
        keys.sort(Comparator.naturalOrder());

        for (String key : keys) {
            Map<String, List<TransactionRecord>> byPerson = index.get(key);
            List<TransactionRecord> mine = targetKey.isEmpty() ? null : byPerson.get(targetKey);
            if (mine == null) continue;
            targetTellerGroups++;
            if (byPerson.size() < 2) continue;
            collisionGroups++;

            int sep = key.indexOf('\u0001');
            String branch = sep > 0 ? key.substring(0, sep) : "（未提供网点）";
            String teller = sep >= 0 ? key.substring(sep + 1) : key;

            BigDecimal mineAmount = BigDecimal.ZERO;
            LocalDateTime mineFirst = null, mineLast = null;
            for (TransactionRecord r : mine) {
                if (r.amount != null) mineAmount = mineAmount.add(r.amount.abs());
                if (r.time != null) {
                    if (mineFirst == null || r.time.isBefore(mineFirst)) mineFirst = r.time;
                    if (mineLast == null || r.time.isAfter(mineLast)) mineLast = r.time;
                }
            }

            StringBuilder othersText = new StringBuilder();
            LocalDateTime othersFirst = null, othersLast = null;
            int shown = 0, otherPersons = 0;
            for (Map.Entry<String, List<TransactionRecord>> entry : byPerson.entrySet()) {
                if (entry.getKey().equals(targetKey)) continue;
                otherPersons++;
                List<TransactionRecord> recs = entry.getValue();
                BigDecimal amount = BigDecimal.ZERO;
                for (TransactionRecord r : recs) {
                    if (r.amount != null) {
                        amount = amount.add(r.amount.abs());
                    }
                    if (r.time != null) {
                        if (othersFirst == null || r.time.isBefore(othersFirst)) othersFirst = r.time;
                        if (othersLast == null || r.time.isAfter(othersLast)) othersLast = r.time;
                    }
                }
                if (shown < 4) {
                    String display = displayNames.getOrDefault(entry.getKey(), entry.getKey());
                    if (shown > 0) othersText.append("；");
                    othersText.append(display).append("（").append(recs.size()).append("笔 / ")
                            .append(formatAmountForDisplay(amount)).append("）");
                    shown++;
                }
            }
            if (otherPersons > shown) {
                othersText.append("；等 ").append(otherPersons).append(" 人");
            }

            // 同日存取检测：同一天本主体与至少一个其他主体方向相反（进=存、出=取），疑似柜台过账
            Map<String, Integer> myMask = dayDirectionMask(mine);
            Set<String> hitDates = null;
            Set<String> hitMarks = null;
            for (Map.Entry<String, List<TransactionRecord>> entry : byPerson.entrySet()) {
                if (entry.getKey().equals(targetKey)) continue;
                for (Map.Entry<String, Integer> other : dayDirectionMask(entry.getValue()).entrySet()) {
                    Integer mm = myMask.get(other.getKey());
                    if (mm == null) continue;
                    int hit = 0;
                    if ((mm & 1) != 0 && (other.getValue() & 2) != 0) hit |= 1; // 本主体取、对方同日存
                    if ((mm & 2) != 0 && (other.getValue() & 1) != 0) hit |= 2; // 本主体存、对方同日取
                    if (hit == 0) continue;
                    if (hitDates == null) {
                        hitDates = new TreeSet<>();
                        hitMarks = new HashSet<>();
                    }
                    hitDates.add(other.getKey());
                    if ((hit & 1) != 0) {
                        hitMarks.add(targetKey + "" + other.getKey() + "出");
                        hitMarks.add(entry.getKey() + "" + other.getKey() + "进");
                    }
                    if ((hit & 2) != 0) {
                        hitMarks.add(targetKey + "" + other.getKey() + "进");
                        hitMarks.add(entry.getKey() + "" + other.getKey() + "出");
                    }
                }
            }
            if (hitDates != null) {
                sameDayHitGroups++;
                hitDatesByGroup.put(key, hitDates);
                hitRecordsByGroup.put(key, hitMarks);
            }

            String timeRange = (mineFirst != null ? mineFirst.format(DAY) : "-")
                    + " ~ " + (mineLast != null ? mineLast.format(DAY) : "-")
                    + "  |  "
                    + (othersFirst != null ? othersFirst.format(DAY) : "-")
                    + " ~ " + (othersLast != null ? othersLast.format(DAY) : "-");

            rowKeys.add(key);
            collisionModel.addRow(new Object[]{
                    branch, teller,
                    mine.size() + "笔 / " + formatAmountForDisplay(mineAmount),
                    othersText.toString(),
                    timeRange
            });
        }

        if (buildError != null) {
            summaryLabel.setText("");
            setHint("柜员号索引构建失败：" + buildError);
        } else if (index.isEmpty()) {
            summaryLabel.setText("");
            setHint("当前数据不含「交易柜员号」字段（农行批量查询不返回该列），无法做柜员碰撞");
        } else if (targetTellerGroups == 0) {
            summaryLabel.setText("目标人员带柜员号的现金交易：0");
            setHint("目标人员没有可用的现金存取现柜员号，或该主体主要走转账");
        } else {
            summaryLabel.setText("目标人员涉及柜员 " + targetTellerGroups + " 个"
                    + (collisionGroups > 0
                            ? " / 与其他主体共用 " + collisionGroups + " 个"
                            : "，无与其他主体共用")
                    + (sameDayHitGroups > 0 ? " / 同日存取 " + sameDayHitGroups + " 组（已标红）" : ""));
            // 有柜员数据但无共用组时，表格为空属正常结果，补一句说明避免被误认为功能异常
            setHint(collisionGroups == 0
                    ? "下表仅列出与其他主体共用柜员的分组；本主体柜员交易已统计，无碰撞记录。"
                    : "");
        }
        com.bankflow.util.TimingLogger.record("click.teller.render",
                (System.nanoTime() - renderT0) / 1_000_000,
                "rows=" + collisionModel.getRowCount() + " targetGroups=" + targetTellerGroups
                        + " collisionGroups=" + collisionGroups + " sameDay=" + sameDayHitGroups
                        + " indexGroups=" + (index == null ? 0 : index.size())
                        + " target=" + targetPerson);
    }

    private void showDetailForSelectedRow() {
        detailModel.setRowCount(0);
        detailRecords.clear();
        currentHitMarks = Collections.emptySet();
        int row = collisionTable.getSelectedRow();
        if (row < 0 || row >= rowKeys.size()) return;
        String groupKey = rowKeys.get(row);
        Map<String, List<TransactionRecord>> byPerson = index != null ? index.get(groupKey) : null;
        if (byPerson == null) return;
        currentHitMarks = hitRecordsByGroup.getOrDefault(groupKey, Collections.emptySet());

        List<TransactionRecord> all = new ArrayList<>();
        for (List<TransactionRecord> recs : byPerson.values()) all.addAll(recs);
        all.sort(Comparator.comparing(r -> r.time != null ? r.time : LocalDateTime.MIN));

        for (TransactionRecord r : all) {
            detailRecords.add(r);
            String person = r.name != null ? r.name.trim() : "";
            String amount = r.amount != null ? formatAmountForDisplay(r.amount.abs()) : "";
            String dc = r.debitCredit != null ? r.debitCredit.trim() : "";
            String summary = r.summary != null ? r.summary.trim() : "";
            String branch = r.tradeBranch != null ? r.tradeBranch.trim() : "";
            String teller = r.teller != null ? r.teller.trim() : "";
            detailModel.addRow(new Object[]{
                    person,
                    r.time != null ? r.time.format(TIME) : "",
                    amount, dc, summary, branch, teller
            });
        }
    }

    /** 明细双击穿透到银行流水分析页签的汇总流水 */
    public void setPenetrateCallback(java.util.function.Consumer<List<String>> callback) {
        this.penetrateCallback = callback;
    }

    /**
     * 按日归桶的借贷方向掩码：bit1=出（取现）、bit2=进（存现）。
     * 无时间或无有效借贷标志的记录不计入。
     */
    private static Map<String, Integer> dayDirectionMask(List<TransactionRecord> recs) {
        Map<String, Integer> mask = new HashMap<>();
        for (TransactionRecord r : recs) {
            if (r == null || r.time == null) continue;
            String dc = r.debitCredit != null ? r.debitCredit.trim() : "";
            int bit = dc.contains("进") ? 2 : (dc.contains("出") ? 1 : 0);
            if (bit == 0) continue;
            mask.merge(r.time.format(DAY), bit, (a, b) -> a | b);
        }
        return mask;
    }

    // ==================== 视觉构件 ====================

    /** 表格滚动容器：圆角描边 + 白色底，与外层卡片留白形成层次 */
    private JScrollPane wrap(JTable table) {
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(new RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_SM));
        scroll.getViewport().setBackground(UIConstants.CARD_BG);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        return scroll;
    }

    /** 白色圆角卡片：左侧蓝色竖条标题 + 正文，结构对齐资金爆发期页签上下两卡 */
    private JPanel buildCard(String titleText, JComponent body) {
        JPanel card = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        card.setBackground(UIConstants.CARD_BG);
        card.setBorder(BorderFactory.createCompoundBorder(
                new RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_MD),
                BorderFactory.createEmptyBorder(10, 12, 12, 12)));

        JLabel title = new JLabel(titleText);
        title.setFont(UIConstants.SUBTITLE_FONT);
        title.setForeground(UIConstants.TEXT_PRIMARY);
        title.setBorder(BorderFactory.createEmptyBorder(0, UIConstants.SPACING_SM, 0, 0));

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        left.setOpaque(false);
        JLabel bar = new JLabel("  ");
        bar.setOpaque(true);
        bar.setBackground(UIConstants.PRIMARY_COLOR);
        bar.setPreferredSize(new Dimension(UIConstants.SECTION_BAR_W, UIConstants.SECTION_BAR_H));
        left.add(bar);
        left.add(title);

        card.add(left, BorderLayout.NORTH);
        card.add(body, BorderLayout.CENTER);
        return card;
    }

    private static String clean(String raw) {
        return raw == null ? "" : WS.matcher(raw).replaceAll("");
    }
}
