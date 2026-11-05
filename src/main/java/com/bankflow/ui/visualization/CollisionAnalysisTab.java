package com.bankflow.ui.visualization;

import com.bankflow.analysis.CollisionAnalyzer;
import com.bankflow.analysis.CollisionAnalyzer.CollisionPoint;
import com.bankflow.analysis.CollisionAnalyzer.CollisionEntry;
import com.bankflow.model.CounterpartyRelation;
import com.bankflow.model.TransactionRecord;
import com.bankflow.ui.UIConstants;
import com.bankflow.ui.theme.DialogStyle;
import com.bankflow.ui.theme.RoundedLineBorder;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.util.*;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static com.bankflow.ui.visualization.TabUIHelper.*;

/**
 * 交集分析页签 - 独立顶级页签，分析跨主体共同对手方
 * 详情面板使用纯 Swing 组件（JTable + JPanel），与人员列表/家庭资产表格风格一致
 */
public class CollisionAnalysisTab extends JPanel {

    // ======== 碰撞分析组件 ========
    private JPanel collisionPanel;
    private JList<CollisionPoint> collisionPointList;
    private DefaultListModel<CollisionPoint> collisionPointListModel;
    private JPanel collisionDetailPanel;      // 详情内容容器（BoxLayout 纵向）
    private JScrollPane collisionDetailScroll; // 详情外层滚动
    private JPanel collisionSummaryStatsPanel;
    private CollisionAnalyzer.CollisionResult currentCollisionResult;
    /** 当前碰撞结果所对应的关联人数据（按对象同一性判断是否已是最新，避免重复做全量碰撞分析） */
    private Map<String, List<CounterpartyRelation>> collisionResultRelationsKey;
    private List<CollisionPoint> allCollisionPoints = new ArrayList<>();

    // ======== 排序/筛选 ========
    private enum SortMode { BY_SCORE, BY_AMOUNT, BY_SUBJECTS }
    private SortMode currentSort = SortMode.BY_SCORE;
    private boolean filterHighValueOnly = false;
    private String filterByTargetPerson; // 按目标人员筛选碰撞明细（左侧人员列表选中时设置）

    /** 统计卡点击筛选：交集点=全部 / 双向往来 / 大额交集 */
    private enum StatFilter { NONE, BIDIRECTIONAL, LARGE_AMOUNT }
    private StatFilter statFilter = StatFilter.NONE;

    // ======== 深度分析数据访问（由VisualizationPanel注入） ========
    private List<TransactionRecord> transactions;

    // ======== 后台任务（全量碰撞分析 / 交集点深度分析，避免在 EDT 上遍历94万条流水） ========
    private SwingWorker<CollisionAnalyzer.CollisionResult, Void> collisionWorker;
    private SwingWorker<DeepAnalysisData, Void> detailWorker;
    private int detailTaskSeq; // 详情异步任务序号：只接受最后一次点选的结果

    // ======== 关联人数据 ========
    private Map<String, List<CounterpartyRelation>> allCounterpartyRelations;

    // ======== 导航回调 ========
    private Consumer<String> navigateToPersonCallback;
    /** 穿透回调：双击交易明细行时，把原始行交给汇总流水定位 */
    private Consumer<List<String>> penetrateCallback;
    /** 双穿透回调：按"双方姓名"筛选汇总流水（链条箭头点击用） */
    private BiConsumer<String, String> penetratePairCallback;

    public CollisionAnalysisTab() {
        setLayout(new BorderLayout());
        setBackground(UIConstants.SECTION_BG);
        collisionPanel = createCollisionPanel();
        add(collisionPanel, BorderLayout.CENTER);
    }

    // ==================== 公共API ====================

    public void setDeepAnalysisData(List<TransactionRecord> transactions) {
        this.transactions = transactions;
    }

    public void setCounterpartyRelations(Map<String, List<CounterpartyRelation>> relations) {
        this.allCounterpartyRelations = relations;
        // 碰撞结果由 AnalysisResultStore 预计算后经 updateCollisionResult 直接传入。
        // 若本次已经是同一份关联人数据，就不要再重跑全量碰撞分析
        // （49 个主体 × 全部关联人的索引 + 评分，每次切换主体都要多花数秒）。
        if (collisionResultRelationsKey != relations) {
            collisionResultRelationsKey = null;
            performCollisionAnalysis();
        }
    }

    public void setNavigateCallback(Consumer<String> callback) {
        this.navigateToPersonCallback = callback;
    }

    /** 穿透回调：双击交易明细行时，把原始行交给汇总流水定位（由VisualizationPanel接线） */
    public void setPenetrateCallback(Consumer<List<String>> callback) {
        this.penetrateCallback = callback;
    }

    /** 双穿透回调：按双方姓名筛选汇总流水（由VisualizationPanel接线） */
    public void setPenetratePairCallback(BiConsumer<String, String> callback) {
        this.penetratePairCallback = callback;
    }

    public void updateCollisionPanel(CollisionAnalyzer.CollisionResult result) {
        long panelT0 = System.nanoTime();
        this.currentCollisionResult = result;
        // 记录该结果对应的关联人数据，之后同一份数据再进来就不必重跑分析
        this.collisionResultRelationsKey = allCounterpartyRelations;
        if (result == null || result.getCollisionPoints().isEmpty()) {
            allCollisionPoints = new ArrayList<>();
            collisionPointListModel.clear();
            updatePersonSummaryCards(new ArrayList<>());
            showEmptyState();
            com.bankflow.util.TimingLogger.record("click.collision.panel",
                    (System.nanoTime() - panelT0) / 1_000_000, "points=0 outcome=empty");
            return;
        }
        allCollisionPoints = new ArrayList<>(result.getCollisionPoints());
        applySortAndFilter();
        com.bankflow.util.TimingLogger.record("click.collision.panel",
                (System.nanoTime() - panelT0) / 1_000_000,
                "points=" + allCollisionPoints.size()
                        + " visible=" + collisionPointListModel.getSize());
    }

    /**
     * 设置目标人员筛选（左侧人员列表选中时调用）
     * 碰撞明细始终按当前目标人员筛选
     */
    public void setTargetPersonFilter(String personName) {
        this.filterByTargetPerson = personName;
        this.statFilter = StatFilter.NONE; // 切换目标人员时统计卡筛选复位
        updatePersonFilterUI();
        if (allCollisionPoints != null && !allCollisionPoints.isEmpty()) {
            applySortAndFilter();
        }
    }

    private void updatePersonFilterUI() {
        // 人员筛选状态已通过列表内容体现，不再单独显示标签
    }

    public void clearAll() {
        // 取消未完成的后台分析任务，防止其结果在清空后回填界面
        if (collisionWorker != null && !collisionWorker.isDone()) collisionWorker.cancel(true);
        collisionWorker = null;
        if (detailWorker != null && !detailWorker.isDone()) detailWorker.cancel(true);
        detailWorker = null;
        currentCollisionResult = null;
        collisionResultRelationsKey = null;
        allCollisionPoints = new ArrayList<>();
        collisionPointListModel.clear();
        if (collisionDetailPanel != null) {
            collisionDetailPanel.removeAll();
            collisionDetailPanel.revalidate();
            collisionDetailPanel.repaint();
        }
        filterByTargetPerson = null;
        statFilter = StatFilter.NONE;
        updatePersonFilterUI();
        updatePersonSummaryCards(new ArrayList<>());
    }

    // ==================== 碰撞分析面板 ====================

    private JPanel createCollisionPanel() {
        JPanel panel = createPagePanel();

        // 顶部统计卡片
        collisionSummaryStatsPanel = createStatCardsPanel(3);
        collisionSummaryStatsPanel.setBorder(new EmptyBorder(0, 0, 0, 0));
        updatePersonSummaryCards(new ArrayList<>());
        panel.add(collisionSummaryStatsPanel, BorderLayout.NORTH);

        // 左右分栏
        JSplitPane detailSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
        detailSplit.setDividerLocation(280);
        detailSplit.setDividerSize(4);
        detailSplit.setBorder(null);
        detailSplit.setBackground(UIConstants.SECTION_BG);

        // 左侧：交集点列表（浅灰圆角卡片，与家庭资产风格统一）
        JPanel leftPanel = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        leftPanel.setBackground(UIConstants.SECTION_BG);
        leftPanel.setBorder(BorderFactory.createCompoundBorder(
            new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_MD),
            BorderFactory.createEmptyBorder(UIConstants.SPACING_SM + 2, 0,
                    UIConstants.SPACING_SM + 2, UIConstants.SPACING_SM)));

        // 标题：简洁 JLabel 风格（与家庭资产一致）
        JLabel leftTitle = new JLabel("交集明细");
        leftTitle.setFont(UIConstants.SUBTITLE_FONT);
        leftTitle.setForeground(UIConstants.TEXT_PRIMARY);
        leftTitle.setBorder(new EmptyBorder(2, 3, UIConstants.SPACING_SM, 0));

        // 排序/筛选工具栏
        JPanel toolbar = createSortFilterToolbar();
        JPanel leftTop = new JPanel();
        leftTop.setLayout(new BoxLayout(leftTop, BoxLayout.Y_AXIS));
        leftTop.setOpaque(false);
        leftTitle.setAlignmentX(Component.LEFT_ALIGNMENT);
        toolbar.setAlignmentX(Component.LEFT_ALIGNMENT);
        leftTop.add(leftTitle);
        leftTop.add(toolbar);
        leftPanel.add(leftTop, BorderLayout.NORTH);

        // 自定义渲染的碰撞点列表
        collisionPointListModel = new DefaultListModel<>();
        collisionPointList = new JList<>(collisionPointListModel);
        collisionPointList.setFont(UIConstants.SMALL_FONT);
        collisionPointList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        collisionPointList.setCellRenderer(new CollisionPointCellRenderer());
        collisionPointList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                int idx = collisionPointList.getSelectedIndex();
                if (idx >= 0 && currentCollisionResult != null) {
                    CollisionPoint cp = collisionPointListModel.get(idx);
                    showCollisionPointDetail(cp);
                }
            }
        });
        JScrollPane pointScroll = new JScrollPane(collisionPointList);
        pointScroll.setBorder(null);
        pointScroll.getViewport().setBackground(UIConstants.SECTION_BG);
        leftPanel.add(pointScroll, BorderLayout.CENTER);

        // 右侧：详情面板（白色圆角卡片），内容为 BoxLayout 纵向堆叠的 Swing 组件
        // DetailContentPanel 声明宽度跟随视口，防止内容面板宽度小于视口时被 JViewport 水平居中而产生左侧空白
        collisionDetailPanel = new DetailContentPanel();
        collisionDetailPanel.setBackground(CARD_BG);
        collisionDetailPanel.setBorder(new EmptyBorder(10, 0, 14, 4));

        collisionDetailScroll = createStyledScrollPane(collisionDetailPanel);

        JPanel rightPanel = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        rightPanel.setBackground(UIConstants.SECTION_BG);
        rightPanel.setBorder(BorderFactory.createCompoundBorder(
            new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_MD),
            new EmptyBorder(UIConstants.SPACING_MD, 0,
                    UIConstants.SPACING_MD, UIConstants.SPACING_LG)));

        // 标题栏：左侧简洁标题（全局视角改为点击交集人姓名弹窗查看）
        JPanel headerPanel = new JPanel(new BorderLayout());
        headerPanel.setOpaque(false);

        JLabel rightTitle = new JLabel("交集详情");
        rightTitle.setFont(UIConstants.SUBTITLE_FONT);
        rightTitle.setForeground(UIConstants.TEXT_PRIMARY);
        rightTitle.setBorder(new EmptyBorder(0, 0, UIConstants.SPACING_SM, 0));
        headerPanel.add(rightTitle, BorderLayout.WEST);

        rightPanel.add(headerPanel, BorderLayout.NORTH);
        rightPanel.add(collisionDetailScroll, BorderLayout.CENTER);

        detailSplit.setLeftComponent(leftPanel);
        detailSplit.setRightComponent(rightPanel);
        panel.add(detailSplit, BorderLayout.CENTER);

        // 初始空状态
        showEmptyState();

        return panel;
    }

    // ==================== 排序/筛选工具栏 ====================

    private JPanel createSortFilterToolbar() {
        JPanel toolbar = new JPanel(new BorderLayout(8, 0));
        toolbar.setOpaque(false);
        toolbar.setBorder(new EmptyBorder(0, 3, UIConstants.SPACING_SM, 0));

        // 左侧：排序 + 高价值筛选（单行，不折行）
        JPanel leftRow = new JPanel();
        leftRow.setLayout(new BoxLayout(leftRow, BoxLayout.X_AXIS));
        leftRow.setOpaque(false);

        JLabel sortLabel = new JLabel("排序：");
        sortLabel.setFont(UIConstants.SMALL_FONT);
        leftRow.add(sortLabel);
        leftRow.add(Box.createHorizontalStrut(4));

        String[] sortOptions = {"关联强度", "交易金额", "涉及主体数"};
        JComboBox<String> sortCombo = new JComboBox<>(sortOptions);
        sortCombo.setFont(UIConstants.SMALL_FONT);
        sortCombo.setPreferredSize(new Dimension(110, 26));
        sortCombo.setMaximumSize(new Dimension(110, 26));
        sortCombo.addActionListener(e -> {
            currentSort = SortMode.values()[sortCombo.getSelectedIndex()];
            applySortAndFilter();
        });
        leftRow.add(sortCombo);
        leftRow.add(Box.createHorizontalStrut(12));

        JCheckBox highValueCheck = new JCheckBox("仅高价值");
        highValueCheck.setFont(UIConstants.SMALL_FONT);
        highValueCheck.setOpaque(false);
        highValueCheck.setToolTipText("仅显示涉及3个及以上主体的碰撞点");
        highValueCheck.addActionListener(e -> {
            filterHighValueOnly = highValueCheck.isSelected();
            applySortAndFilter();
        });
        leftRow.add(highValueCheck);

        toolbar.add(leftRow, BorderLayout.WEST);

        return toolbar;
    }

    private void applySortAndFilter() {
        long filterT0 = System.nanoTime();
        int allSize = allCollisionPoints == null ? 0 : allCollisionPoints.size();
        List<CollisionPoint> filtered = new ArrayList<>(allCollisionPoints);

        // 按目标人员筛选：未选人员时不显示任何碰撞点
        if (filterByTargetPerson == null || filterByTargetPerson.isEmpty()) {
            filtered.clear();
        } else {
            filtered = filtered.stream()
                .filter(cp -> cp.getEntries().stream()
                    .anyMatch(e -> filterByTargetPerson.equals(e.subjectName)))
                .collect(Collectors.toList());
        }

        // 顶部统计卡片跟随当前目标人员视角（不受"仅高价值"勾选影响）
        updatePersonSummaryCards(filtered);

        // 筛选
        if (filterHighValueOnly) {
            filtered = filtered.stream().filter(cp -> cp.getSubjectCount() >= 3).collect(Collectors.toList());
        }

        // 统计卡点击筛选：双向往来 / 大额交集
        if (statFilter == StatFilter.BIDIRECTIONAL) {
            filtered = filtered.stream().filter(this::isBidirectionalWithTarget).collect(Collectors.toList());
        } else if (statFilter == StatFilter.LARGE_AMOUNT) {
            filtered = filtered.stream().filter(this::isLargeAmountWithTarget).collect(Collectors.toList());
        }

        // 排序
        switch (currentSort) {
            case BY_AMOUNT:
                filtered.sort((a, b) -> Double.compare(b.getTotalAmount(), a.getTotalAmount()));
                break;
            case BY_SUBJECTS:
                filtered.sort((a, b) -> Integer.compare(b.getSubjectCount(), a.getSubjectCount()));
                break;
            case BY_SCORE:
            default:
                filtered.sort((a, b) -> Double.compare(safeScore(b), safeScore(a)));
                break;
        }

        // 逐行 addElement 会让 JList 的变高布局缓存每插一行就重算后续所有行高（O(n²)），
        // 交集点上千时单次刷新就要好几秒；而且每次切换主体本方法会被调用 2~3 次。
        // 改为先在未挂到列表上的模型里灌完，最后一次性 setModel 提交。
        DefaultListModel<CollisionPoint> fresh = new DefaultListModel<>();
        for (CollisionPoint cp : filtered) {
            fresh.addElement(cp);
        }
        collisionPointListModel = fresh;
        collisionPointList.setModel(fresh);

        if (!filtered.isEmpty()) {
            collisionPointList.setSelectedIndex(0);
        } else {
            showEmptyState();
        }
        com.bankflow.util.TimingLogger.record("click.collision.sort",
                (System.nanoTime() - filterT0) / 1_000_000,
                "all=" + allSize + " filtered=" + filtered.size()
                        + " target=" + filterByTargetPerson + " highValueOnly=" + filterHighValueOnly
                        + " statFilter=" + statFilter);
    }

    // ==================== 自定义列表渲染器 ====================

    private class CollisionPointCellRenderer extends JPanel implements ListCellRenderer<CollisionPoint> {
        private final JLabel nameLabel = new JLabel();
        private final JLabel metaLabel = new JLabel();
        private final StrengthBar strengthBar = new StrengthBar();
        private final Color[] STRENGTH_COLORS = {
            UIConstants.TEXT_PLACEHOLDER, UIConstants.WARNING_COLOR,
            UIConstants.STAR_ORANGE, UIConstants.DANGER_COLOR,
            UIConstants.STAR_DEEP_RED, UIConstants.STAR_DARK_RED
        };

        CollisionPointCellRenderer() {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            setBorder(new EmptyBorder(5, 3, 5, 8));
            nameLabel.setFont(UIConstants.LABEL_FONT);
            metaLabel.setFont(UIConstants.CAPTION_FONT);
            metaLabel.setForeground(UIConstants.TEXT_SECONDARY);
            metaLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

            // 第一行：名称（左侧，超长省略号） + 强度渐变条（右侧固定）
            JPanel row1 = new JPanel(new BorderLayout(6, 0));
            row1.setOpaque(false);
            row1.setAlignmentX(Component.LEFT_ALIGNMENT);
            row1.add(nameLabel, BorderLayout.CENTER);
            JPanel barWrap = new JPanel(new GridBagLayout());
            barWrap.setOpaque(false);
            barWrap.add(strengthBar);
            row1.add(barWrap, BorderLayout.EAST);
            add(row1);
            add(Box.createVerticalStrut(3));
            // 第二行：主体数 · 金额
            add(metaLabel);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends CollisionPoint> list,
                CollisionPoint cp, int index, boolean isSelected, boolean cellHasFocus) {
            nameLabel.setText(cp.getPersonName());
            int starLevel = cp.getStarLevel();
            strengthBar.setLevel(starLevel, STRENGTH_COLORS[Math.min(starLevel, 5)]);
            String tip = "关联强度：" + starLevel + "星 (" + String.format("%.1f", cp.getCollisionScore()) + ")";
            strengthBar.setToolTipText(tip);
            setToolTipText(tip);
            metaLabel.setText(cp.getSubjectCount() + " 主体 · " + formatAmount(cp.getTotalAmount()));
            if (isSelected) {
                setBackground(UIConstants.PRIMARY_LIGHT);
                setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(0, 3, 0, 0, UIConstants.PRIMARY_COLOR),
                        new EmptyBorder(5, 0, 5, 8)));
                nameLabel.setForeground(UIConstants.PRIMARY_COLOR);
                nameLabel.setFont(UIConstants.LABEL_FONT.deriveFont(Font.BOLD));
            } else {
                setBackground(index % 2 == 0 ? CARD_BG : UIConstants.SECTION_BG);
                setBorder(new EmptyBorder(5, 3, 5, 8));
                nameLabel.setForeground(UIConstants.TEXT_PRIMARY);
                nameLabel.setFont(UIConstants.LABEL_FONT);
            }
            return this;
        }
    }

    /** 强度渐变条：36x5 圆角小条，填充比例=星级/6，颜色随等级加深（橙→红→深红） */
    private static class StrengthBar extends JComponent {
        private int level;
        private Color color = UIConstants.TEXT_PLACEHOLDER;

        void setLevel(int level, Color color) {
            this.level = level;
            this.color = color;
            repaint();
        }

        @Override public Dimension getPreferredSize() { return new Dimension(36, 5); }
        @Override public Dimension getMaximumSize() { return getPreferredSize(); }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            g2.setColor(UIConstants.BORDER_LIGHT);
            g2.fillRoundRect(0, 0, w, h, h, h);
            int fill = (int) Math.round(w * Math.min(level, 6) / 6.0);
            if (fill > 0) {
                g2.setPaint(new GradientPaint(0, 0, color.brighter(), fill, 0, color));
                g2.fillRoundRect(0, 0, fill, h, h, h);
            }
            g2.dispose();
        }
    }

    // ==================== 空状态 ====================

    private void showEmptyState() {
        String message, hint;
        if (filterByTargetPerson == null || filterByTargetPerson.isEmpty()) {
            message = "请在左侧选择主体";
            hint = "选择分析主体后自动显示其碰撞分析结果";
        } else if (allCollisionPoints == null || allCollisionPoints.isEmpty()) {
            message = "暂无碰撞数据";
            hint = "加载线索数据后自动分析跨主体共同对手方";
        } else {
            message = "当前主体无交集点";
            hint = "该分析主体在碰撞分析中未发现共同对手方";
        }

        collisionDetailPanel.removeAll();
        JPanel empty = new JPanel();
        empty.setLayout(new BoxLayout(empty, BoxLayout.Y_AXIS));
        empty.setOpaque(false);
        empty.add(Box.createVerticalGlue());
        JLabel msgLabel = new JLabel(message);
        msgLabel.setFont(UIConstants.LABEL_FONT);
        msgLabel.setForeground(UIConstants.TEXT_SECONDARY);
        msgLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
        empty.add(msgLabel);
        empty.add(Box.createVerticalStrut(6));
        JLabel hintLabel = new JLabel(hint);
        hintLabel.setFont(UIConstants.LABEL_FONT);
        hintLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);
        hintLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
        empty.add(hintLabel);
        empty.add(Box.createVerticalGlue());
        collisionDetailPanel.add(empty);
        refreshDetail();
    }

    // ==================== 统计卡片 ====================

    /** 层级1统计卡片：当前目标人员视角（交集点数 / 双向往来 / 大额交集），点击卡片可过滤列表 */
    private void updatePersonSummaryCards(List<CollisionPoint> points) {
        if (collisionSummaryStatsPanel == null) return;
        int pointCount = points.size();
        int bidirectional = 0; // 双向往来：与交集人既有转入又有转出（资金回流/过桥嫌疑）
        int largeAmount = 0;   // 大额交集：与单个交集人双向往来合计 >= 50万
        for (CollisionPoint cp : points) {
            if (isBidirectionalWithTarget(cp)) bidirectional++;
            if (isLargeAmountWithTarget(cp)) largeAmount++;
        }
        collisionSummaryStatsPanel.removeAll();
        JPanel pointCard = createAnomalyStatCard("交集点", pointCount + " 人", PRIMARY_COLOR);
        pointCard.setToolTipText("与当前分析主体共享的共同对手方（交集人）个数 · 点击显示全部");
        // 交集点 = 全部（默认态），不画激活描边；点击它仅用于取消其他筛选
        styleStatCard(pointCard, false, PRIMARY_COLOR);
        pointCard.addMouseListener(statCardClick(StatFilter.NONE));
        JPanel bidirCard = createAnomalyStatCard("双向往来", bidirectional + " 人", UIConstants.TAG_PURPLE_FG);
        bidirCard.setToolTipText("与交集人之间既有转入又有转出，存在资金回流或过桥嫌疑 · 点击仅看此类");
        styleStatCard(bidirCard, statFilter == StatFilter.BIDIRECTIONAL, UIConstants.TAG_PURPLE_FG);
        bidirCard.addMouseListener(statCardClick(StatFilter.BIDIRECTIONAL));
        JPanel largeCard = createAnomalyStatCard("大额交集", largeAmount + " 人", DANGER_COLOR);
        largeCard.setToolTipText("与单个交集人双向往来合计 ≥ 50万，建议优先核查 · 点击仅看此类");
        styleStatCard(largeCard, statFilter == StatFilter.LARGE_AMOUNT, DANGER_COLOR);
        largeCard.addMouseListener(statCardClick(StatFilter.LARGE_AMOUNT));
        collisionSummaryStatsPanel.add(pointCard);
        collisionSummaryStatsPanel.add(bidirCard);
        collisionSummaryStatsPanel.add(largeCard);
        collisionSummaryStatsPanel.revalidate();
        collisionSummaryStatsPanel.repaint();
    }

    /** 统计卡可点击化：手型光标 + 激活态用主题色描边（再次点击已激活卡片取消筛选） */
    private void styleStatCard(JPanel card, boolean active, Color color) {
        card.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        if (active) {
            card.setBorder(BorderFactory.createCompoundBorder(
                new RoundedLineBorder(color, UIConstants.RADIUS_MD),
                BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 3, 0, 0, color),
                    BorderFactory.createEmptyBorder(6, UIConstants.SPACING_MD, 6, UIConstants.SPACING_MD))));
        }
    }

    private MouseAdapter statCardClick(StatFilter target) {
        return new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                statFilter = (statFilter == target) ? StatFilter.NONE : target;
                applySortAndFilter();
            }
        };
    }

    /** 目标人员在该交集点下的往来记录（取第一条，与统计口径一致） */
    private CollisionEntry targetEntry(CollisionPoint cp) {
        for (CollisionEntry e : cp.getEntries()) {
            if (filterByTargetPerson == null || !filterByTargetPerson.equals(e.subjectName)) continue;
            return e;
        }
        return null;
    }

    /** 双向往来：目标人员与交集人既有转入又有转出 */
    private boolean isBidirectionalWithTarget(CollisionPoint cp) {
        CollisionEntry e = targetEntry(cp);
        return e != null && e.relation.getInAmount() > 0 && e.relation.getOutAmount() > 0;
    }

    /** 大额交集阈值：双向往来合计 ≥ 50万 */
    private static final BigDecimal LARGE_COLLISION_THRESHOLD = BigDecimal.valueOf(500000);

    /** 大额交集：目标人员与交集人双向往来合计 ≥ 阈值 */
    private boolean isLargeAmountWithTarget(CollisionPoint cp) {
        CollisionEntry e = targetEntry(cp);
        return e != null && BigDecimal.valueOf(e.relation.getInAmount())
                .add(BigDecimal.valueOf(e.relation.getOutAmount()))
                .compareTo(LARGE_COLLISION_THRESHOLD) >= 0;
    }

    // ==================== 碰撞详情（层级1：单人视角） ====================

    private void showCollisionPointDetail(CollisionPoint cp) {
        // 点选切换时取消上一个未完成的后台分析，防止旧结果覆盖新详情
        if (detailWorker != null && !detailWorker.isDone()) detailWorker.cancel(true);
        collisionDetailPanel.removeAll();
        String focusSubject = filterByTargetPerson != null ? filterByTargetPerson : "";

        // 主标题：目标人员 ↔ 交集人 + 强度标签，居中 + 横线
        collisionDetailPanel.add(createMainHeader(focusSubject, cp));
        collisionDetailPanel.add(Box.createVerticalStrut(14));

        if (transactions != null && !transactions.isEmpty()) {
            List<String> subjectNames = cp.getEntries().stream().map(e -> e.subjectName).distinct().collect(Collectors.toList());
            if (subjectNames.size() >= 2) {
                // 深度分析要全量扫描94万条流水，放后台线程执行，EDT 先显示加载提示
                addPlainText("正在扫描全量流水，生成深度分析…");
                refreshDetail();
                startDeepAnalysisTask(cp, subjectNames, focusSubject, transactions);
                return;
            } else {
                addPlainText("该交集点仅涉及 1 个主体，无跨主体深度分析内容");
            }
        } else {
            addPlainText("流水数据未加载，无法执行深度分析");
        }

        refreshDetail();
    }

    /** 后台扫描全量流水生成交集点深度分析，完成后回 EDT 渲染详情区块 */
    private void startDeepAnalysisTask(final CollisionPoint cp, final List<String> subjectNames,
                                       final String focusSubject, final List<TransactionRecord> source) {
        final int seq = ++detailTaskSeq;
        detailWorker = new SwingWorker<DeepAnalysisData, Void>() {
            @Override
            protected DeepAnalysisData doInBackground() {
                return collectDeepAnalysisData(source, cp, subjectNames, cp.getPersonName());
            }

            @Override
            protected void done() {
                if (isCancelled() || seq != detailTaskSeq) return;
                try {
                    DeepAnalysisData data = get();
                    collisionDetailPanel.removeAll();
                    collisionDetailPanel.add(createMainHeader(focusSubject, cp));
                    collisionDetailPanel.add(Box.createVerticalStrut(14));
                    addProfileSection(data, focusSubject, cp);
                    addTransactionDetailSection(data, focusSubject);
                } catch (Exception e) {
                    System.err.println("[CollisionAnalysisTab] 交集点深度分析失败: " + e.getMessage());
                    collisionDetailPanel.removeAll();
                    addPlainText("深度分析失败，请重新选择该交集点");
                }
                refreshDetail();
            }
        };
        detailWorker.execute();
    }

    // ==================== 全局视角（弹窗） ====================

    /**
     * 点击交集人姓名/“全局视角”胶囊：在弹窗中查看 TA 的全局视角。
     * 各区块方法统一向 collisionDetailPanel 追加组件，这里临时切换渲染目标，渲染完成后恢复，
     * 保证右侧层级1内容不被替换。
     */
    private void showGlobalViewDialog(CollisionPoint cp) {
        JPanel originTarget = collisionDetailPanel;
        DetailContentPanel content = new DetailContentPanel();
        content.setBackground(CARD_BG);
        content.setBorder(new EmptyBorder(10, 14, 14, 14));
        collisionDetailPanel = content;
        try {
            // 标题：居中 + 全局口径标签行 + 横线
            JPanel tagRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 4, 0));
            tagRow.setOpaque(false);
            int starLevel = cp.getStarLevel();
            String stars = "★".repeat(starLevel) + "☆".repeat(5 - starLevel);
            tagRow.add(createTag("强度 " + stars, UIConstants.TAG_ORANGE_BG, UIConstants.TAG_ORANGE_FG));
            tagRow.add(createTag(cp.getSubjectCount() + " 个主体", UIConstants.TAG_BLUE_BG, UIConstants.TAG_BLUE_FG));
            tagRow.add(createTag(cp.getRelationTypeCount() + " 种关系", UIConstants.TAG_PURPLE_BG, UIConstants.TAG_PURPLE_FG));
            if (cp.getTotalAmount() > 0) {
                tagRow.add(createTag(formatAmount(cp.getTotalAmount()), UIConstants.MONEY_IN_BG, UIConstants.MONEY_IN_FG));
            }
            content.add(createCenteredHeader("交集点全局视角：" + cp.getPersonName(), tagRow));
            content.add(Box.createVerticalStrut(14));

            addGlobalRoleSection(cp);            // 节点角色判断
            addGlobalSubjectsSection(cp);        // 涉及主体表格
            addDirectTransactionSection(cp);     // 主体间直接交易
        } finally {
            collisionDetailPanel = originTarget;
        }
        content.revalidate();
        content.repaint();

        JScrollPane scroll = createStyledScrollPane(content);
        // 加宽至 940：涉及主体表 7 列在 13pt 下合计约 880px，原 880 宽的视口只剩约 835px，时间跨度列会被压窄
        scroll.setPreferredSize(new Dimension(940, 660));

        // 统一弹窗风格：MODELESS 详情 + 大尺寸桶（上限跟随 scroll preferredSize）
        DialogStyle.detail(this, "交集点全局视角 · " + cp.getPersonName())
                .customSize(600, 960, 400, 720)
                .content(scroll)
                .open();
    }

    // ==================== 层级1数据收集（逻辑与原HTML版一致） ====================

    /** 深度分析数据包：交易明细 + 各主体进出汇总 */
    private static class DeepAnalysisData {
        List<String[]> transactionDetails = new ArrayList<>(); // [主体, 方向, 金额字符串, 日期, 摘要]
        List<TransactionRecord> detailRecords = new ArrayList<>(); // 与 transactionDetails 同序对齐的源记录（双击穿透用）
        Map<String, BigDecimal[]> subjectFlowMap = new HashMap<>(); // 主体 -> [流入, 流出, 笔数]
    }

    /** 扫描主体与碰撞人之间的所有双向交易（耗时长，由后台线程调用） */
    private DeepAnalysisData collectDeepAnalysisData(List<TransactionRecord> source, CollisionPoint cp, List<String> subjectNames, String collisionPerson) {
        DeepAnalysisData data = new DeepAnalysisData();
        Set<String> subjectSet = new HashSet<>(subjectNames);
        String cleanCollisionPerson = cleanName(collisionPerson);

        int badRecords = 0; // 逐行兜底：单条异常不中断整体扫描，结束后统一记日志
        for (TransactionRecord record : source) {
            try {
                // 用预处理阶段算好的清洗字段，避免对 94 万条记录逐条跑正则 replaceAll
                String name = record.nameClean != null ? record.nameClean : cleanName(record.name);
                String counterparty = record.counterpartyClean != null ? record.counterpartyClean : cleanName(record.counterparty);
                if (name.isEmpty() || counterparty.isEmpty()) continue;

                // 匹配双向交易：主体→碰撞人 或 碰撞人→主体
                String involvedSubject;
                boolean subjectIsName; // true=主体在name列，false=主体在counterparty列
                if (subjectSet.contains(name) && cleanCollisionPerson.equals(counterparty)) {
                    involvedSubject = name;
                    subjectIsName = true;
                } else if (cleanCollisionPerson.equals(name) && subjectSet.contains(counterparty)) {
                    involvedSubject = counterparty;
                    subjectIsName = false;
                } else {
                    continue;
                }

                BigDecimal amount = record.amount;
                if (amount == null) continue;
                String debitCredit = record.debitCredit != null ? record.debitCredit : "";
                String date = record.getFormattedTime();
                String summary = record.summary != null ? record.summary : "";

                // 从主体视角判断资金流向
                boolean isOutgoingFromSubject;
                if (subjectIsName) {
                    isOutgoingFromSubject = debitCredit.contains("出") || debitCredit.contains("支");
                } else {
                    isOutgoingFromSubject = !(debitCredit.contains("出") || debitCredit.contains("支"));
                }

                BigDecimal[] flow = data.subjectFlowMap.computeIfAbsent(involvedSubject,
                        k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
                if (isOutgoingFromSubject) {
                    flow[1] = flow[1].add(amount.abs());
                } else {
                    flow[0] = flow[0].add(amount.abs());
                }
                // 笔数改为合并后统一重算（避免双边流水重复计数）

                String direction = isOutgoingFromSubject
                    ? (involvedSubject + "→" + collisionPerson)
                    : (collisionPerson + "→" + involvedSubject);
                data.transactionDetails.add(new String[]{involvedSubject, direction, amount.abs().toPlainString(), date, summary});
                data.detailRecords.add(record);
            } catch (Exception e) { badRecords++; }
        }
        if (badRecords > 0) {
            System.err.println("[CollisionAnalysisTab] 深度分析扫描跳过异常流水 " + badRecords + " 行");
        }

        // ── 合并同方向同金额同日且时间差≤5分钟的重复行（同一笔转账的双边流水合并为一笔） ──
        if (data.transactionDetails.size() > 1) {
            // 先按方向/金额/日期/时间排序
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < data.transactionDetails.size(); i++) order.add(i);
            order.sort((a, b) -> {
                String da = data.transactionDetails.get(a)[1], db = data.transactionDetails.get(b)[1];
                if (!da.equals(db)) return da.compareTo(db);
                String aa = data.transactionDetails.get(a)[2], ab = data.transactionDetails.get(b)[2];
                if (!aa.equals(ab)) return aa.compareTo(ab);
                String ta = data.transactionDetails.get(a)[3], tb = data.transactionDetails.get(b)[3];
                return ta.compareTo(tb);
            });

            List<String[]> mergedDetails = new ArrayList<>();
            List<TransactionRecord> mergedRecords = new ArrayList<>();
            int lastIdx = -1;
            for (int idx : order) {
                String[] cur = data.transactionDetails.get(idx);
                TransactionRecord curRec = data.detailRecords.get(idx);
                if (lastIdx >= 0) {
                    String[] prev = mergedDetails.get(lastIdx);
                    TransactionRecord prevRec = mergedRecords.get(lastIdx);
                    // 同方向、同金额、同日期、时间差 ≤ 5 分钟 → 合并跳过
                    if (cur[1].equals(prev[1])
                            && cur[2].equals(prev[2])
                            && isSameDay(curRec, prevRec)
                            && isWithinMinutes(curRec, prevRec, 5)) {
                        continue;
                    }
                }
                mergedDetails.add(cur);
                mergedRecords.add(curRec);
                lastIdx++;
            }
            data.transactionDetails = mergedDetails;
            data.detailRecords = mergedRecords;
        }

        // ── 合并完成后统一重算 subjectFlowMap 笔数（金额保持原始累加不动） ──
        data.subjectFlowMap.replaceAll((sub, flow) -> new BigDecimal[]{flow[0], flow[1], BigDecimal.ZERO});
        for (int i = 0; i < data.transactionDetails.size(); i++) {
            String involvedSubject = data.transactionDetails.get(i)[0];
            BigDecimal[] flow = data.subjectFlowMap.get(involvedSubject);
            if (flow != null) flow[2] = flow[2].add(BigDecimal.ONE);
        }

        return data;
    }

    /** 判断两条记录是否同一天 */
    private static boolean isSameDay(TransactionRecord a, TransactionRecord b) {
        if (a == null || b == null) return false;
        java.time.LocalDateTime ta = a.time, tb = b.time;
        if (ta == null || tb == null) {
            // time 缺失时回退到格式化日期字符串比较
            String da = a.getFormattedTime() != null ? a.getFormattedTime().substring(0, Math.min(10, a.getFormattedTime().length())) : "";
            String db = b.getFormattedTime() != null ? b.getFormattedTime().substring(0, Math.min(10, b.getFormattedTime().length())) : "";
            return !da.isEmpty() && da.equals(db);
        }
        return ta.toLocalDate().equals(tb.toLocalDate());
    }

    /** 判断两条记录时间差是否 ≤ 指定分钟数（任一时间为 null 时视为满足，避免误杀） */
    private static boolean isWithinMinutes(TransactionRecord a, TransactionRecord b, int minutes) {
        java.time.LocalDateTime ta = a != null ? a.time : null;
        java.time.LocalDateTime tb = b != null ? b.time : null;
        if (ta == null || tb == null) return true;
        long diff = Math.abs(java.time.Duration.between(ta, tb).toMinutes());
        return diff <= minutes;
    }

    // ==================== 层级1各模块 ====================

    /** 关联画像：无背景色，仅左侧彩色竖条 */
    private void addProfileSection(DeepAnalysisData data, String focusSubject, CollisionPoint cp) {
        collisionDetailPanel.add(sectionTitle("关联画像"));

        List<String[]> focusTransactions = filterFocus(data.transactionDetails, focusSubject);
        if (focusTransactions.isEmpty()) {
            addPlainText("暂无交易记录，无法生成画像");
            return;
        }

        int totalCount = focusTransactions.size();
        BigDecimal totalAmount = BigDecimal.ZERO;
        BigDecimal maxSingle = BigDecimal.ZERO;
        int inCount = 0, outCount = 0;

        int badAmounts = 0; // 单条金额解析失败不中断画像统计，结束后统一记日志
        for (String[] d : focusTransactions) {
            try {
                BigDecimal amt = new BigDecimal(d[2]);
                totalAmount = totalAmount.add(amt);
                if (amt.compareTo(maxSingle) > 0) maxSingle = amt;
                if (d[1].startsWith(focusSubject)) outCount++; else inCount++;
            } catch (Exception e) { badAmounts++; }
        }
        if (badAmounts > 0) {
            System.err.println("[CollisionAnalysisTab] 关联画像统计跳过无法解析金额的交易 " + badAmounts + " 笔");
        }

        BigDecimal avgAmount = totalAmount.divide(BigDecimal.valueOf(totalCount), 2, BigDecimal.ROUND_HALF_UP);
        double netRatio = (double) Math.abs(inCount - outCount) / totalCount;

        String profileType, profileDesc;
        Color profileColor, profileBg;
        if (totalCount <= 2) {
            profileType = "偶发型";
            profileDesc = "仅 " + totalCount + " 笔交易，偶发性往来，建议优先关注其他高频交集点";
            profileColor = UIConstants.TAG_GRAY_FG;
            profileBg = UIConstants.TAG_GRAY_BG;
        } else if (maxSingle.compareTo(BigDecimal.valueOf(500000)) >= 0 && avgAmount.compareTo(BigDecimal.valueOf(100000)) >= 0) {
            profileType = "大额集中型";
            profileDesc = "存在大额交易且资金集中度高，建议重点核查大额交易背景";
            profileColor = UIConstants.PROFILE_RED_FG;
            profileBg = UIConstants.PROFILE_RED_BG;
        } else if (totalCount >= 20 && avgAmount.compareTo(BigDecimal.valueOf(10000)) < 0) {
            profileType = "高频小额型";
            profileDesc = "高频小额交易（均额 " + formatAmount(avgAmount.doubleValue()) + "），疑似日常资金往来或拆分交易";
            profileColor = UIConstants.PROFILE_ORANGE_FG;
            profileBg = UIConstants.PROFILE_ORANGE_BG;
        } else if (netRatio < 0.3) {
            profileType = "资金回流型";
            profileDesc = "双向交易均衡（转出 " + outCount + " 笔 / 转入 " + inCount + " 笔），疑似资金回流或过桥";
            profileColor = UIConstants.TAG_PURPLE_FG;
            profileBg = UIConstants.PROFILE_PURPLE_BG;
        } else if (outCount > inCount * 2) {
            profileType = "单向输送型";
            profileDesc = "资金单向流出为主（转出 " + outCount + " 笔 vs 转入 " + inCount + " 笔），疑似资金输送通道";
            profileColor = UIConstants.PROFILE_BLUE_FG;
            profileBg = UIConstants.PROFILE_BLUE_BG;
        } else {
            profileType = "一般往来型";
            profileDesc = "交易特征不明显，建议结合其他交集点综合分析";
            profileColor = UIConstants.PROFILE_GREEN_FG;
            profileBg = UIConstants.PROFILE_GREEN_BG;
        }

        JPanel card = createProfileCard(profileBg);
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, 128));

        JLabel typeLabel = new JLabel(profileType);
        typeLabel.setFont(UIConstants.LABEL_FONT.deriveFont(Font.BOLD, 14f));
        typeLabel.setForeground(profileColor);
        typeLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(typeLabel);
        card.add(Box.createVerticalStrut(2));

        JLabel descLabel = new JLabel(profileDesc);
        descLabel.setFont(UIConstants.LABEL_FONT);
        descLabel.setForeground(UIConstants.TEXT_SECONDARY);
        descLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(descLabel);

        // 关键指标并入画像卡：结论 + 数据一张卡读完，不再单独占一个 section
        // 转入/转出取"目标人员 ↔ 交集人"这一对关系（与关联人列表同源，可直接交叉核对），
        // 避免直接累加双边流水造成同一笔转账重复计数
        CounterpartyRelation pairRel = null;
        if (cp != null) {
            Map<String, CounterpartyRelation> viaMap = viaRelations(cp.getPersonName());
            for (CollisionEntry e : cp.getEntries()) {
                if (cleanName(e.subjectName).equals(cleanName(focusSubject))) {
                    pairRel = resolvePairRelation(e, viaMap);
                    break;
                }
            }
        }
        BigDecimal subjectIn, subjectOut;
        if (pairRel != null && (pairRel.getInAmount() > 0 || pairRel.getOutAmount() > 0)) {
            subjectIn = BigDecimal.valueOf(pairRel.getInAmount());
            subjectOut = BigDecimal.valueOf(pairRel.getOutAmount());
        } else {
            BigDecimal[] flow = data.subjectFlowMap.get(focusSubject);
            subjectIn = flow != null ? flow[0] : BigDecimal.ZERO;
            subjectOut = flow != null ? flow[1] : BigDecimal.ZERO;
        }
        BigDecimal net = subjectIn.subtract(subjectOut);
        Set<String> dates = new HashSet<>();
        for (String[] d : focusTransactions) dates.add(d[3]);

        card.add(Box.createVerticalStrut(8));
        JPanel grid = new JPanel(new GridLayout(1, 5, 8, 0));
        grid.setOpaque(false);
        grid.setAlignmentX(Component.LEFT_ALIGNMENT);
        grid.add(metricCell("总笔数", String.valueOf(totalCount), PRIMARY_COLOR));
        grid.add(metricCell("转入", formatAmount(subjectIn.doubleValue()), UIConstants.MONEY_IN_FG));
        grid.add(metricCell("转出", formatAmount(subjectOut.doubleValue()), UIConstants.MONEY_OUT_FG));
        grid.add(metricCell("净流向", (net.compareTo(BigDecimal.ZERO) >= 0 ? "+" : "-") + formatAmount(net.abs().doubleValue()),
                net.compareTo(BigDecimal.ZERO) >= 0 ? SUCCESS_COLOR : DANGER_COLOR));
        grid.add(metricCell("活跃天数", String.valueOf(dates.size()), TEXT_PRIMARY));
        card.add(grid);

        collisionDetailPanel.add(card);
        collisionDetailPanel.add(Box.createVerticalStrut(12));
    }

    /** 大额阈值：与异常检测一致 10 万 */
    private static final BigDecimal LARGE_TX_THRESHOLD = new BigDecimal("100000");

    /** 交易明细：方向彩色箭头 + 金额按目标收支着色 + 大额整行浅橙标注，按金额倒序，双击穿透汇总流水 */
    private void addTransactionDetailSection(DeepAnalysisData data, String focusSubject) {
        // 明细行与源记录按同一索引锁定（排序、截断后仍一一对应，供双击穿透定位原始行）
        List<String[]> focusTransactions = new ArrayList<>();
        List<TransactionRecord> focusRecords = new ArrayList<>();
        for (int i = 0; i < data.transactionDetails.size(); i++) {
            if (focusSubject.equals(data.transactionDetails.get(i)[0])) {
                focusTransactions.add(data.transactionDetails.get(i));
                focusRecords.add(data.detailRecords.get(i));
            }
        }
        collisionDetailPanel.add(sectionTitle("交易明细（按金额排序）"));
        if (focusTransactions.isEmpty()) {
            addPlainText("暂无交易记录");
            return;
        }

        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < focusTransactions.size(); i++) order.add(i);
        order.sort((a, b) -> {
            try {
                return new BigDecimal(focusTransactions.get(b)[2]).compareTo(new BigDecimal(focusTransactions.get(a)[2]));
            } catch (Exception e) {
                return 0;
            }
        });
        List<String[]> sortedTx = new ArrayList<>();
        List<TransactionRecord> sortedRecords = new ArrayList<>();
        for (int idx : order) {
            sortedTx.add(focusTransactions.get(idx));
            sortedRecords.add(focusRecords.get(idx));
        }

        JLabel countLabel = new JLabel("共 " + sortedTx.size() + " 笔 · 大额整行浅橙标注 · 金额按主体收支着色 · 双击穿透汇总流水");
        countLabel.setFont(UIConstants.SMALL_FONT);
        countLabel.setForeground(UIConstants.TEXT_SECONDARY);
        countLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        collisionDetailPanel.add(countLabel);
        collisionDetailPanel.add(Box.createVerticalStrut(4));

        int showCount = Math.min(sortedTx.size(), 50);
        final List<TransactionRecord> shownRecords = new ArrayList<>(sortedRecords.subList(0, showCount));
        String[] cols = {"日期", "方向", "金额", "摘要"};
        Object[][] tableData = new Object[showCount][4];
        for (int i = 0; i < showCount; i++) {
            String[] d = sortedTx.get(i);
            tableData[i][0] = d[3];
            tableData[i][1] = d[1];
            try {
                tableData[i][2] = new BigDecimal(d[2]);
            } catch (Exception e) {
                tableData[i][2] = BigDecimal.ZERO;
            }
            tableData[i][3] = d[4];
        }

        DefaultTableModel model = new DefaultTableModel(tableData, cols) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        // 大额行整行浅橙底（prepareRenderer 覆盖背景，选中态不受影响）
        JTable table = new JTable(model) {
            @Override
            public Component prepareRenderer(javax.swing.table.TableCellRenderer renderer, int row, int column) {
                Component c = super.prepareRenderer(renderer, row, column);
                if (!isRowSelected(row)) {
                    Object v = getModel().getValueAt(convertRowIndexToModel(row), 2);
                    if (v instanceof BigDecimal && ((BigDecimal) v).compareTo(LARGE_TX_THRESHOLD) >= 0) {
                        c.setBackground(UIConstants.PROFILE_ORANGE_BG);
                    } else {
                        c.setBackground(CARD_BG);
                    }
                }
                return c;
            }
        };
        styleDataTable(table);
        // 交集详情表：左右内边距归零。这俩渲染器实例是 styleDataTable 为本表新建的，
        // 只改本表实例，不动 UIComponents 里的全局默认值（否则全工程表格一起变）。
        ((javax.swing.JComponent) table.getDefaultRenderer(Object.class))
                .setBorder(new EmptyBorder(0, 0, 0, 0));
        ((javax.swing.JComponent) table.getTableHeader().getDefaultRenderer())
                .setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(0, 0, 1, 0, UIConstants.BORDER_LIGHT),
                        new EmptyBorder(0, 0, 0, 0)));
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        table.getColumnModel().getColumn(0).setPreferredWidth(130);
        table.getColumnModel().getColumn(1).setPreferredWidth(240);
        table.getColumnModel().getColumn(2).setPreferredWidth(100);
        table.getColumnModel().getColumn(3).setPreferredWidth(160);

        // 方向列：箭头橙色加粗，目标人员名加粗（HTML 渲染）
        table.getColumnModel().getColumn(1).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                           boolean hasFocus, int row, int column) {
                String dir = value == null ? "" : value.toString();
                String text = dir;
                int idx = dir.indexOf("→");
                if (idx >= 0) {
                    String from = escapeHtml(dir.substring(0, idx));
                    String to = escapeHtml(dir.substring(idx + 1));
                    if (from.equals(focusSubject)) from = "<b>" + from + "</b>";
                    if (to.equals(focusSubject)) to = "<b>" + to + "</b>";
                    text = "<html>" + from + " <font color='#FA8C16'><b>→</b></font> " + to + "</html>";
                }
                Component c = super.getTableCellRendererComponent(t, text, isSelected, hasFocus, row, column);
                setHorizontalAlignment(SwingConstants.LEFT);
                if (!isSelected) c.setForeground(TEXT_PRIMARY);
                return c;
            }
        });

        // 金额列：格式化 + 按目标人员收支着色（进绿出红）+ 大额加粗
        table.getColumnModel().getColumn(2).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                           boolean hasFocus, int row, int column) {
                String text = "";
                boolean large = false;
                if (value instanceof BigDecimal) {
                    BigDecimal amt = (BigDecimal) value;
                    text = String.format("%,.2f", amt.doubleValue());
                    large = amt.compareTo(LARGE_TX_THRESHOLD) >= 0;
                } else if (value != null) {
                    text = value.toString();
                }
                Component c = super.getTableCellRendererComponent(t, text, isSelected, hasFocus, row, column);
                setHorizontalAlignment(SwingConstants.LEFT);
                if (!isSelected) {
                    Object dirObj = t.getModel().getValueAt(t.convertRowIndexToModel(row), 1);
                    // 方向以目标人员开头 = 目标转出（红），反之目标转入（绿）
                    boolean focusOut = dirObj != null && dirObj.toString().startsWith(focusSubject);
                    c.setForeground(focusOut ? UIConstants.MONEY_OUT_FG : UIConstants.MONEY_IN_FG);
                }
                c.setFont(t.getFont().deriveFont(large ? Font.BOLD : Font.PLAIN));
                return c;
            }
        });

        // 双击穿透：在汇总流水中定位该笔交易的原始行
        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() != 2 || penetrateCallback == null) return;
                int viewRow = table.rowAtPoint(e.getPoint());
                if (viewRow < 0) return;
                int modelRow = table.convertRowIndexToModel(viewRow);
                if (modelRow < 0 || modelRow >= shownRecords.size()) return;
                TransactionRecord rec = shownRecords.get(modelRow);
                if (rec != null && rec.getOriginalRow() != null) {
                    penetrateCallback.accept(rec.getOriginalRow());
                }
            }
        });

        collisionDetailPanel.add(wrapTable(table));
        if (sortedTx.size() > 50) {
            JLabel more = new JLabel("... 共 " + sortedTx.size() + " 笔，仅显示前 50 笔大额");
            more.setFont(UIConstants.SMALL_FONT);
            more.setForeground(UIConstants.TEXT_PLACEHOLDER);
            more.setAlignmentX(Component.CENTER_ALIGNMENT);
            collisionDetailPanel.add(Box.createVerticalStrut(4));
            collisionDetailPanel.add(more);
        }
    }

    // ==================== 全局视角各模块 ====================

    /**
     * 交集人本人的往来关系（与"关联人列表"同一数据源），按对手方名称索引。
     * 碰撞点 entries 里的关系取自各主体自己的流水，数据范围/口径与交集人列表可能不一致，
     * 展示给用户的金额统一取交集人视角，保证两处数字可交叉核对。
     */
    private Map<String, CounterpartyRelation> viaRelations(String collisionPerson) {
        Map<String, CounterpartyRelation> map = new HashMap<>();
        if (allCounterpartyRelations == null) return map;
        List<CounterpartyRelation> rels = allCounterpartyRelations.get(collisionPerson);
        if (rels == null) {
            String clean = cleanName(collisionPerson);
            for (Map.Entry<String, List<CounterpartyRelation>> en : allCounterpartyRelations.entrySet()) {
                if (cleanName(en.getKey()).equals(clean)) {
                    rels = en.getValue();
                    break;
                }
            }
        }
        if (rels != null) {
            for (CounterpartyRelation rel : rels) {
                if (rel.getToPerson() != null) map.put(cleanName(rel.getToPerson()), rel);
            }
        }
        return map;
    }

    /** 把交集人自己的关系翻转成主体视角（交集人转出 = 主体转入） */
    private static CounterpartyRelation mirrorToSubjectView(CounterpartyRelation collisionRel, String subjectName) {
        if (collisionRel == null) return null;
        CounterpartyRelation v = new CounterpartyRelation(subjectName,
                collisionRel.getRelationshipType(), collisionRel.getDataSource());
        v.setIdCard(collisionRel.getIdCard());
        v.setTxCount(collisionRel.getTxCount());
        v.setTotalAmount(collisionRel.getTotalAmount());
        v.setInAmount(collisionRel.getOutAmount());
        v.setOutAmount(collisionRel.getInAmount());
        v.setFirstTime(collisionRel.getFirstTime());
        v.setLastTime(collisionRel.getLastTime());
        v.setSuspicionLevel(collisionRel.getSuspicionLevel());
        v.setFamilyRelation(collisionRel.getFamilyRelation());
        return v;
    }

    /**
     * 解析"某主体 ↔ 交集人"这一对关系（统一为主体视角）。
     * 优先取主体自己的关联关系——它与"关联人列表"同源，数字可直接交叉核对；
     * 只有当交集人一侧金额更大（主体自身流水缺失较多）时，才用交集人关系翻转补齐。
     */
    private CounterpartyRelation resolvePairRelation(CollisionEntry entry,
                                                     Map<String, CounterpartyRelation> collisionPersonRelations) {
        if (entry == null) return null;
        CounterpartyRelation subjectRel = entry.relation;
        CounterpartyRelation collisionRel = collisionPersonRelations == null ? null
                : collisionPersonRelations.get(cleanName(entry.subjectName));
        double subjectTotal = subjectRel == null ? 0 : subjectRel.getInAmount() + subjectRel.getOutAmount();
        double collisionTotal = collisionRel == null ? 0 : collisionRel.getInAmount() + collisionRel.getOutAmount();
        if (subjectTotal <= 0 && collisionTotal <= 0) return subjectRel;
        if (collisionTotal > subjectTotal) return mirrorToSubjectView(collisionRel, entry.subjectName);
        return subjectRel;
    }

    /** 节点角色判断：资金入口/出口/枢纽 */
    private void addGlobalRoleSection(CollisionPoint cp) {
        collisionDetailPanel.add(sectionTitle("节点角色判断"));

        BigDecimal totalIn = BigDecimal.ZERO;
        BigDecimal totalOut = BigDecimal.ZERO;
        int inCount = 0, outCount = 0;
        Map<String, CounterpartyRelation> viaRel = viaRelations(cp.getPersonName());
        for (CollisionEntry entry : cp.getEntries()) {
            CounterpartyRelation pair = resolvePairRelation(entry, viaRel);
            if (pair == null) continue;
            // 主体视角 → 交集人视角：主体付出的金额即交集人转入
            if (pair.getOutAmount() > 0) {
                totalIn = totalIn.add(BigDecimal.valueOf(pair.getOutAmount()));
                inCount++;
            }
            if (pair.getInAmount() > 0) {
                totalOut = totalOut.add(BigDecimal.valueOf(pair.getInAmount()));
                outCount++;
            }
        }

        if (inCount == 0 && outCount == 0) {
            addPlainText("暂无交易数据，无法判断节点角色");
            return;
        }

        String roleType, roleDesc;
        Color roleColor, roleBg;
        double inRatio = (double) inCount / (inCount + outCount);
        if (inRatio >= 0.7) {
            roleType = "资金入口（收钱方）";
            roleDesc = "该交集人主要接收资金（" + inCount + " 个主体转入），疑似资金归集点";
            roleColor = UIConstants.PROFILE_GREEN_FG;
            roleBg = UIConstants.PROFILE_GREEN_BG;
        } else if (inRatio <= 0.3) {
            roleType = "资金出口（付钱方）";
            roleDesc = "该交集人主要转出资金（" + outCount + " 个主体收款），疑似资金分发点";
            roleColor = UIConstants.PROFILE_RED_FG;
            roleBg = UIConstants.PROFILE_RED_BG;
        } else {
            roleType = "资金枢纽（双向流动）";
            roleDesc = "该交集人双向资金流动均衡（转入 " + inCount + " 个主体 / 转出 " + outCount + " 个主体），疑似资金中转站";
            roleColor = UIConstants.PROFILE_ORANGE_FG;
            roleBg = UIConstants.PROFILE_ORANGE_BG;
        }

        JPanel card = createProfileCard(roleBg);
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, 96));

        JLabel typeLabel = new JLabel(roleType);
        typeLabel.setFont(UIConstants.LABEL_FONT.deriveFont(Font.BOLD, 14f));
        typeLabel.setForeground(roleColor);
        typeLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(typeLabel);
        card.add(Box.createVerticalStrut(2));

        JLabel descLabel = new JLabel(roleDesc);
        descLabel.setFont(UIConstants.LABEL_FONT);
        descLabel.setForeground(UIConstants.TEXT_SECONDARY);
        descLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(descLabel);

        JLabel flowLabel = new JLabel("总流入 " + formatAmount(totalIn.doubleValue())
                + " / 总流出 " + formatAmount(totalOut.doubleValue()));
        flowLabel.setFont(UIConstants.LABEL_FONT);
        flowLabel.setForeground(UIConstants.TEXT_SECONDARY);
        flowLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(flowLabel);

        collisionDetailPanel.add(card);
        collisionDetailPanel.add(Box.createVerticalStrut(12));
    }

    /** 涉及主体表格：真 JTable，主体列可点击导航 */
    private void addGlobalSubjectsSection(CollisionPoint cp) {
        collisionDetailPanel.add(sectionTitle("涉及主体（" + cp.getSubjectCount() + " 个）· 金额为交集人视角收付"));

        List<CollisionEntry> entries = cp.getEntries();
        String cleanPerson = cleanName(cp.getPersonName());
        Set<String> subjectNames = entries.stream()
                .map(e -> cleanName(e.subjectName))
                .collect(Collectors.toSet());

        // 逐笔统计各主体与交集人的月度笔数：用真实交易月份，避免首末两个时间点造成的失真
        Map<String, Map<String, Integer>> subjectMonthCounts = new HashMap<>();
        if (transactions != null) {
            int badRecords = 0; // 单条异常不中断统计，结束后统一记日志
            for (TransactionRecord record : transactions) {
                try {
                    // 用预处理阶段算好的清洗字段，避免对 94 万条记录逐条跑正则 replaceAll
                    String name = record.nameClean != null ? record.nameClean : cleanName(record.name);
                    String counterparty = record.counterpartyClean != null ? record.counterpartyClean : cleanName(record.counterparty);
                    String subject;
                    if (cleanPerson.equals(name)) subject = counterparty;
                    else if (cleanPerson.equals(counterparty)) subject = name;
                    else continue;
                    if (!subjectNames.contains(subject) || record.time == null) continue;
                    String ym = String.format("%04d-%02d", record.time.getYear(), record.time.getMonthValue());
                    subjectMonthCounts.computeIfAbsent(subject, k -> new HashMap<>()).merge(ym, 1, Integer::sum);
                } catch (Exception e) { badRecords++; }
            }
            if (badRecords > 0) {
                System.err.println("[CollisionAnalysisTab] 涉及主体月度统计跳过异常流水 " + badRecords + " 行");
            }
        }

        String[] cols = {"主体", "交易笔数", "转入", "转出", "时间跨度", "最集中月占比", "关系类型"};
        Object[][] tableData = new Object[entries.size()][7];
        Map<Integer, String> ratioTips = new HashMap<>();
        Map<String, CounterpartyRelation> viaSubjects = viaRelations(cp.getPersonName());
        for (int i = 0; i < entries.size(); i++) {
            CollisionEntry entry = entries.get(i);
            CounterpartyRelation pair = resolvePairRelation(entry, viaSubjects);
            if (pair == null) pair = entry.relation;
            tableData[i][0] = entry.subjectName;
            tableData[i][1] = pair != null ? pair.getTxCount() : 0;
            // 主体视角 → 交集人视角：主体转出即交集人转入，主体转入即交集人转出
            tableData[i][2] = pair != null ? pair.getOutAmount() : 0d;
            tableData[i][3] = pair != null ? pair.getInAmount() : 0d;
            String first = pair != null ? pair.getFirstTime() : null;
            String last = pair != null ? pair.getLastTime() : null;
            tableData[i][4] = first == null ? "-" : (last == null ? first : formatTimeRange(first, last));
            Map<String, Integer> months = subjectMonthCounts.get(cleanName(entry.subjectName));
            if (months == null || months.isEmpty()) {
                tableData[i][5] = "-";
            } else {
                int total = months.values().stream().mapToInt(Integer::intValue).sum();
                Map.Entry<String, Integer> peak = months.entrySet().stream()
                        .max(Map.Entry.comparingByValue()).orElse(null);
                tableData[i][5] = String.format("%.1f%%", total > 0 ? 100.0 * peak.getValue() / total : 0);
                ratioTips.put(i, peak.getKey() + " · " + peak.getValue() + " 笔");
            }
            // 关系类型以主体自身关系为准（含多源合并出的家庭/任职等标签）
            String relType = entry.relation != null ? entry.relation.getRelationshipType()
                    : (pair != null ? pair.getRelationshipType() : null);
            tableData[i][6] = relType != null ? relType : "-";
        }

        JTable table = buildTable(tableData, cols);
        // 全列自适应：列宽按 13pt 单元格实测内容宽设定（含单元格左右 12px 内边距）
        // 时间跨度 "yyyy-MM-dd ~ yyyy-MM-dd" 实测 170px + 24px 内边距 = 194px，故给 200px 且上限 240px
        // 主体列不设上限，长名称由富余空间继续撑开；金额/笔数/占比列仍限宽防拉宽
        table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        int[] prefWidths = {200, 80, 90, 90, 200, 110, 110};
        int[] maxWidths = {-1, 105, 115, 115, 240, 130, -1};
        for (int i = 0; i < prefWidths.length; i++) {
            javax.swing.table.TableColumn col = table.getColumnModel().getColumn(i);
            col.setPreferredWidth(prefWidths[i]);
            if (maxWidths[i] > 0) col.setMaxWidth(maxWidths[i]);
        }

        // 金额列渲染：转入=绿、转出=红，0显示"-"，均左对齐
        table.getColumnModel().getColumn(2).setCellRenderer(amountCellRenderer(UIConstants.MONEY_IN_FG));
        table.getColumnModel().getColumn(3).setCellRenderer(amountCellRenderer(UIConstants.MONEY_OUT_FG));

        // 最集中月占比：灰色小字，悬停显示峰值月份与笔数
        table.getColumnModel().getColumn(5).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                           boolean hasFocus, int row, int column) {
                Component c = super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
                setHorizontalAlignment(SwingConstants.LEFT);
                if (!isSelected) c.setForeground(UIConstants.TEXT_SECONDARY);
                setToolTipText(ratioTips.get(t.convertRowIndexToModel(row)));
                return c;
            }
        });

        // 关系类型列：pill 标签渲染（与时间轴风格一致），"-" 灰色占位
        table.getColumnModel().getColumn(6).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                           boolean hasFocus, int row, int column) {
                String text = value != null ? value.toString() : "-";
                JPanel wrap = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
                wrap.setOpaque(true);
                wrap.setBackground(isSelected ? t.getSelectionBackground() : Color.WHITE);
                if (text.isEmpty() || "-".equals(text)) {
                    JLabel dash = new JLabel("-");
                    dash.setFont(UIConstants.SMALL_FONT);
                    dash.setForeground(UIConstants.TEXT_PLACEHOLDER);
                    wrap.add(dash);
                } else {
                    wrap.add(createTag(text, UIConstants.TAG_BLUE_BG, UIConstants.TAG_BLUE_FG));
                }
                return wrap;
            }
        });

        // 主体列：蓝色可点击，点击跳转目标人员
        table.getColumnModel().getColumn(0).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                           boolean hasFocus, int row, int column) {
                Component c = super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
                if (!isSelected) c.setForeground(PRIMARY_COLOR);
                return c;
            }
        });
        table.addMouseMotionListener(new MouseAdapter() {
            @Override public void mouseMoved(MouseEvent e) {
                int col = table.columnAtPoint(e.getPoint());
                table.setCursor(col == 0
                        ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                        : Cursor.getDefaultCursor());
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                int row = table.rowAtPoint(e.getPoint());
                int col = table.columnAtPoint(e.getPoint());
                if (row >= 0 && col == 0) {
                    Object name = table.getValueAt(row, 0);
                    if (name != null) navigateToPerson(name.toString());
                }
            }
        });

        collisionDetailPanel.add(wrapTable(table));
        collisionDetailPanel.add(Box.createVerticalStrut(12));
    }

    /** 金额列渲染器：数值格式化（0显示"-"）、左对齐、指定字体色（选中态保持选区色） */
    private DefaultTableCellRenderer amountCellRenderer(Color color) {
        return new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                           boolean hasFocus, int row, int column) {
                String text;
                if (value instanceof Number) {
                    double v = ((Number) value).doubleValue();
                    text = v == 0 ? "-" : formatAmount(v);
                } else {
                    text = String.valueOf(value);
                }
                Component c = super.getTableCellRendererComponent(t, text, isSelected, hasFocus, row, column);
                setHorizontalAlignment(SwingConstants.LEFT);
                if (!isSelected) c.setForeground(color);
                return c;
            }
        };
    }

    /** 主体间直接交易分析 */
    private void addDirectTransactionSection(CollisionPoint cp) {
        collisionDetailPanel.add(sectionTitle("主体间直接交易（绕过交集人）"));

        if (transactions == null || transactions.isEmpty()) {
            addPlainText("流水数据未加载，无法分析");
            return;
        }

        Set<String> subjects = cp.getEntries().stream()
            .map(e -> cleanName(e.subjectName))
            .collect(Collectors.toSet());
        String cleanCollisionPerson = cleanName(cp.getPersonName());

        Map<String, Integer> directTxMap = new LinkedHashMap<>();
        Map<String, BigDecimal> directAmtMap = new HashMap<>();
        Set<String> seenTx = new HashSet<>(); // 同一笔转账在双方流水中各有一行（付款方出/收款方进），去重

        int badRecords = 0; // 单条异常不中断统计，结束后统一记日志
        for (TransactionRecord record : transactions) {
            try {
                // 用预处理阶段算好的清洗字段，避免对 94 万条记录逐条跑正则 replaceAll
                String name = record.nameClean != null ? record.nameClean : cleanName(record.name);
                String counterparty = record.counterpartyClean != null ? record.counterpartyClean : cleanName(record.counterparty);
                if (name.isEmpty() || counterparty.isEmpty()) continue;
                if (name.equals(counterparty)) continue;
                if (cleanCollisionPerson.equals(name) || cleanCollisionPerson.equals(counterparty)) continue;
                if (!subjects.contains(name) || !subjects.contains(counterparty)) continue;

                // 方向以借贷标志为准：进=对手方付给持有人，出=持有人付给对手方；
                // 只按"持有人→对手方"标注会把收款方向的金额全部丢掉
                String debitCredit = record.debitCredit != null ? record.debitCredit.trim() : "";
                String payer = "进".equals(debitCredit) ? counterparty : name;
                String payee = "进".equals(debitCredit) ? name : counterparty;

                BigDecimal amt = record.amount != null ? record.amount.abs() : BigDecimal.ZERO;
                String fingerprint = payer + "|" + payee + "|" + amt.stripTrailingZeros().toPlainString()
                        + "|" + (record.time != null ? record.time.toString() : "");
                if (!seenTx.add(fingerprint)) continue;

                String key = payer + "→" + payee;
                directTxMap.merge(key, 1, Integer::sum);
                directAmtMap.merge(key, amt, BigDecimal::add);
            } catch (Exception e) { badRecords++; }
        }
        if (badRecords > 0) {
            System.err.println("[CollisionAnalysisTab] 主体间直接交易统计跳过异常流水 " + badRecords + " 行");
        }

        if (directTxMap.isEmpty()) {
            addPlainText("未发现主体间直接交易，该交集人是唯一连接点");
            return;
        }

        JLabel hint = new JLabel("发现 " + directTxMap.size() + " 对主体间存在直接交易，该交集人可能不是必要节点");
        hint.setFont(UIConstants.LABEL_FONT);
        hint.setForeground(UIConstants.TEXT_SECONDARY);
        hint.setAlignmentX(Component.LEFT_ALIGNMENT);
        collisionDetailPanel.add(hint);
        collisionDetailPanel.add(Box.createVerticalStrut(4));

        String[] cols = {"方向", "笔数", "总金额"};
        List<Map.Entry<String, Integer>> list = new ArrayList<>(directTxMap.entrySet());
        list.sort((a, b) -> directAmtMap.getOrDefault(b.getKey(), BigDecimal.ZERO)
                .compareTo(directAmtMap.getOrDefault(a.getKey(), BigDecimal.ZERO)));
        Object[][] tableData = new Object[list.size()][3];
        for (int i = 0; i < list.size(); i++) {
            String key = list.get(i).getKey();
            tableData[i][0] = key;
            tableData[i][1] = list.get(i).getValue();
            tableData[i][2] = formatAmount(directAmtMap.getOrDefault(key, BigDecimal.ZERO).doubleValue());
        }
        JTable table = buildTable(tableData, cols);
        table.getColumnModel().getColumn(0).setPreferredWidth(220);
        table.getColumnModel().getColumn(1).setPreferredWidth(60);
        table.getColumnModel().getColumn(2).setPreferredWidth(110);
        collisionDetailPanel.add(wrapTable(table));
        collisionDetailPanel.add(Box.createVerticalStrut(12));
    }

    /** 格式化时间范围：同一天只显示日期，跨天显示"起 ~ 止" */
    private String formatTimeRange(String first, String last) {
        if (first == null || last == null) return null;
        String f = first.length() > 10 ? first.substring(0, 10) : first;
        String l = last.length() > 10 ? last.substring(0, 10) : last;
        return f.equals(l) ? f : f + " ~ " + l;
    }

    // ==================== Swing 组件构建辅助 ====================

    /** 区块标题：左侧蓝色竖条 + 粗体（sectionHeader 样式） */
    private JComponent sectionTitle(String text) {
        JComponent title = com.bankflow.ui.theme.UIComponents.sectionHeader(text);
        title.setOpaque(false);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);
        wrap.setAlignmentX(Component.LEFT_ALIGNMENT);
        wrap.setBorder(new EmptyBorder(8, 0, 6, 0));
        wrap.setMaximumSize(new Dimension(Integer.MAX_VALUE, 48));
        wrap.add(title, BorderLayout.WEST);
        return wrap;
    }

    /** 层级1主标题：目标 ↔ 交集人（点击弹全局视角）+“全局视角 ›”胶囊，整体居中；下方强度/主体/关系/金额 pill 行 + 横线 */
    private JComponent createMainHeader(String focusSubject, CollisionPoint cp) {
        JPanel container = new JPanel();
        container.setLayout(new BoxLayout(container, BoxLayout.Y_AXIS));
        container.setOpaque(false);
        container.setAlignmentX(Component.LEFT_ALIGNMENT);
        container.setMaximumSize(new Dimension(Integer.MAX_VALUE, 92));

        // 标题行：focus ↔ 交集人（蓝色可点击）
        JPanel titleRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 2, 0));
        titleRow.setOpaque(false);
        titleRow.setAlignmentX(Component.CENTER_ALIGNMENT);
        JLabel leftLabel = new JLabel(focusSubject);
        leftLabel.setFont(UIConstants.SUBTITLE_FONT);
        leftLabel.setForeground(TEXT_PRIMARY);
        titleRow.add(leftLabel);
        // ↔ 在微软雅黑等中文字体中无字形（渲染为方块），用支持该字符的字体单独渲染
        JLabel arrowLabel = new JLabel(" ↔ ");
        arrowLabel.setFont(symbolFont("↔", Font.BOLD, 14));
        arrowLabel.setForeground(TEXT_PRIMARY);
        titleRow.add(arrowLabel);
        titleRow.add(collisionPersonLabel(cp));
        titleRow.add(globalViewPill(cp));
        container.add(titleRow);

        // pill 行：交集点核心信号（强度 / 主体数 / 关系数 / 总金额）
        JPanel tagRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 4, 0));
        tagRow.setOpaque(false);
        tagRow.setAlignmentX(Component.CENTER_ALIGNMENT);
        int starLevel = cp.getStarLevel();
        tagRow.add(createTag("强度 " + "★".repeat(starLevel) + "☆".repeat(5 - starLevel),
                UIConstants.TAG_ORANGE_BG, UIConstants.TAG_ORANGE_FG));
        tagRow.add(createTag(cp.getSubjectCount() + " 个主体", UIConstants.TAG_BLUE_BG, UIConstants.TAG_BLUE_FG));
        tagRow.add(createTag(cp.getRelationTypeCount() + " 种关系", UIConstants.TAG_PURPLE_BG, UIConstants.TAG_PURPLE_FG));
        if (cp.getTotalAmount() > 0) {
            tagRow.add(createTag(formatAmount(cp.getTotalAmount()), UIConstants.MONEY_IN_BG, UIConstants.MONEY_IN_FG));
        }
        container.add(Box.createVerticalStrut(6));
        container.add(tagRow);

        // 横线
        container.add(Box.createVerticalStrut(10));
        JSeparator sep = new JSeparator();
        sep.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1));
        sep.setForeground(UIConstants.BORDER_LIGHT);
        container.add(sep);

        return container;
    }

    /** 居中标题 + 横线（全局视角弹窗用） */
    private JComponent createCenteredHeader(String text) {
        return createCenteredHeader(text, null);
    }

    /** 居中标题 + 可选标签行 + 横线 */
    private JComponent createCenteredHeader(String text, JPanel tagRow) {
        JPanel container = new JPanel();
        container.setLayout(new BoxLayout(container, BoxLayout.Y_AXIS));
        container.setOpaque(false);
        container.setAlignmentX(Component.LEFT_ALIGNMENT);
        container.setMaximumSize(new Dimension(Integer.MAX_VALUE, tagRow != null ? 76 : 40));

        JLabel label = new JLabel(text, SwingConstants.CENTER);
        label.setFont(UIConstants.SUBTITLE_FONT);
        label.setForeground(TEXT_PRIMARY);
        label.setAlignmentX(Component.CENTER_ALIGNMENT);
        container.add(label);
        if (tagRow != null) {
            tagRow.setAlignmentX(Component.CENTER_ALIGNMENT);
            container.add(Box.createVerticalStrut(6));
            container.add(tagRow);
        }
        container.add(Box.createVerticalStrut(8));
        JSeparator sep = new JSeparator();
        sep.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1));
        sep.setForeground(UIConstants.BORDER_LIGHT);
        container.add(sep);
        return container;
    }

    /** 圆角小标签：与时间轴 pill 样式一致（加粗小字 + 3/8 内边距） */
    private JLabel createTag(String text, Color bg, Color fg) {
        JLabel tag = new JLabel(text);
        tag.setFont(UIConstants.CAPTION_FONT.deriveFont(Font.BOLD));
        tag.setForeground(fg);
        tag.setBackground(bg);
        tag.setOpaque(true);
        tag.setBorder(new EmptyBorder(3, 8, 3, 8));
        return tag;
    }

    /** 交集人姓名：蓝色加粗 + 手型光标 + 悬停下划线，点击弹窗查看全局视角 */
    private JLabel collisionPersonLabel(CollisionPoint cp) {
        String personName = cp.getPersonName();
        JLabel label = new JLabel(personName);
        label.setFont(UIConstants.SUBTITLE_FONT.deriveFont(Font.BOLD));
        label.setForeground(PRIMARY_COLOR);
        label.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        label.setToolTipText("点击查看 " + personName + " 的全局视角");
        label.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                showGlobalViewDialog(cp);
            }
            @Override public void mouseEntered(MouseEvent e) {
                label.setText("<html><u>" + personName + "</u></html>");
            }
            @Override public void mouseExited(MouseEvent e) {
                label.setText(personName);
            }
        });
        return label;
    }

    /** “全局视角 ›” 胶囊：与姓名同一点击行为，让入口一眼可见 */
    private JLabel globalViewPill(CollisionPoint cp) {
        JLabel pill = createTag("全局视角 ›", UIConstants.TAG_BLUE_BG, UIConstants.TAG_BLUE_FG);
        pill.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        pill.setToolTipText("点击查看 " + cp.getPersonName() + " 的全局视角");
        pill.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                showGlobalViewDialog(cp);
            }
            @Override public void mouseEntered(MouseEvent e) {
                pill.setBackground(UIConstants.TAG_BLUE_FG);
                pill.setForeground(Color.WHITE);
            }
            @Override public void mouseExited(MouseEvent e) {
                pill.setBackground(UIConstants.TAG_BLUE_BG);
                pill.setForeground(UIConstants.TAG_BLUE_FG);
            }
        });
        return pill;
    }

    /** 画像/角色/提示卡：圆角描边 + 浅底色，与时间轴卡片风格一致 */
    private JPanel createProfileCard(Color bg) {
        JPanel card = new JPanel();
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBackground(bg);
        card.setBorder(BorderFactory.createCompoundBorder(
                new RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_MD),
                new EmptyBorder(8, 12, 8, 12)));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        return card;
    }

    /** 指标宫格单元：标签灰小字在上、数值彩色大字在下，与时间轴 KPI 风格一致 */
    private JPanel metricCell(String label, String value, Color valueColor) {
        JPanel cell = new JPanel();
        cell.setLayout(new BoxLayout(cell, BoxLayout.Y_AXIS));
        cell.setOpaque(false);
        cell.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel l = new JLabel(label);
        l.setFont(UIConstants.CAPTION_FONT);
        l.setForeground(UIConstants.TEXT_PLACEHOLDER);
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        cell.add(l);
        cell.add(Box.createVerticalStrut(2));
        JLabel v = new JLabel(value);
        v.setFont(UIConstants.VALUE_FONT.deriveFont(Font.BOLD, 16f));
        v.setForeground(valueColor);
        v.setAlignmentX(Component.LEFT_ALIGNMENT);
        cell.add(v);
        return cell;
    }

    /** 普通说明文字 */
    private void addPlainText(String text) {
        JLabel label = new JLabel(text);
        label.setFont(UIConstants.LABEL_FONT);
        label.setForeground(UIConstants.TEXT_SECONDARY);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        collisionDetailPanel.add(label);
    }

    /** 选择能显示该符号的字体：中文字体缺部分符号字形（如 ↔），按候选列表回退 */
    private Font symbolFont(String symbol, int style, int size) {
        if (UIConstants.CHINESE_FONT.canDisplay(symbol.charAt(0))) {
            return UIConstants.CHINESE_FONT.deriveFont(style, (float) size);
        }
        String[] candidates = {"Segoe UI Symbol", "Arial Unicode MS", "SimSun", "Dialog"};
        for (String name : candidates) {
            Font f = new Font(name, style, size);
            if (f.canDisplay(symbol.charAt(0))) return f;
        }
        return UIConstants.CHINESE_FONT.deriveFont(style, (float) size);
    }

    /**
     * 详情内容面板：宽度始终跟随滚动视口、子组件一律贴左铺满。
     * 不使用 BoxLayout（其 alignmentX 语义 + JViewport 居中行为在部分 JDK 下会导致内容右移/左侧空白），
     * 改用自绘纵向布局：每个子组件强制 x=0、宽度=容器内宽、高度=首选高度，纵向依次堆叠。
     */
    private static class DetailContentPanel extends JPanel implements Scrollable {
        DetailContentPanel() {
            super();
            setLayout(new VerticalStackLayout());
        }
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) { return 20; }
        @Override public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) { return 60; }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }

        // 保险：无论 JViewport 如何定位，内容面板始终 x=0 且铺满视口宽度；y/h 透传不影响纵向滚动
        @Override public void setBounds(int x, int y, int w, int h) {
            Container parent = getParent();
            if (parent != null && parent.getWidth() > 0) {
                x = 0;
                w = parent.getWidth();
            }
            super.setBounds(x, y, w, h);
        }

        /** 极简纵向布局：子组件从上到下按首选高度堆叠，宽度强制铺满，无水平对齐语义 */
        private static class VerticalStackLayout implements java.awt.LayoutManager {
            @Override public void addLayoutComponent(String name, Component comp) {}
            @Override public void removeLayoutComponent(Component comp) {}
            @Override public Dimension preferredLayoutSize(Container parent) {
                Insets ins = parent.getInsets();
                int w = 0, h = 0;
                for (Component c : parent.getComponents()) {
                    if (!c.isVisible()) continue;
                    Dimension p = c.getPreferredSize();
                    w = Math.max(w, p.width);
                    h += p.height;
                }
                return new Dimension(w + ins.left + ins.right, h + ins.top + ins.bottom);
            }
            @Override public Dimension minimumLayoutSize(Container parent) { return preferredLayoutSize(parent); }
            @Override public void layoutContainer(Container parent) {
                Insets ins = parent.getInsets();
                int width = parent.getWidth() - ins.left - ins.right;
                int y = ins.top;
                for (Component c : parent.getComponents()) {
                    if (!c.isVisible()) continue;
                    Dimension p = c.getPreferredSize();
                    c.setBounds(ins.left, y, width, p.height);
                    y += p.height;
                }
            }
        }
    }

    /** 表格包装：与关联人列表一致 —— 白底行、仅横线、末列自适应；禁用自身滚轮转发外层 */
    private JScrollPane wrapTable(JTable table) {
        table.setFillsViewportHeight(false);
        int prefH = table.getTableHeader().getPreferredSize().height + table.getRowCount() * table.getRowHeight() + 2;
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(CARD_BG);
        scroll.setPreferredSize(new Dimension(0, prefH));
        scroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, prefH));
        scroll.setAlignmentX(Component.LEFT_ALIGNMENT);
        scroll.setWheelScrollingEnabled(false);
        scroll.addMouseWheelListener(e -> {
            JScrollPane outer = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, scroll);
            if (outer != null) outer.dispatchEvent(SwingUtilities.convertMouseEvent(scroll, e, outer));
        });
        return scroll;
    }

    /** 构建表格：与关联人列表同一渲染口径（styleDataTable + 末列拉伸 + 单选） */
    private JTable buildTable(Object[][] data, String[] cols) {
        DefaultTableModel model = new DefaultTableModel(data, cols) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        JTable table = new JTable(model);
        styleDataTable(table);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        return table;
    }

    private List<String[]> filterFocus(List<String[]> details, String focusSubject) {
        List<String[]> result = new ArrayList<>();
        for (String[] d : details) {
            if (focusSubject.equals(d[0])) result.add(d);
        }
        return result;
    }

    private void refreshDetail() {
        collisionDetailPanel.revalidate();
        collisionDetailPanel.repaint();
        SwingUtilities.invokeLater(() -> collisionDetailScroll.getVerticalScrollBar().setValue(0));
    }

    // ==================== 碰撞人导航 ====================

    private void navigateToPerson(String personName) {
        if (navigateToPersonCallback != null) {
            navigateToPersonCallback.accept(personName);
        }
    }

    // ==================== 碰撞分析 ====================

    private void performCollisionAnalysis() {
        if (collisionPanel == null || allCounterpartyRelations == null || allCounterpartyRelations.size() < 2) return;
        // 全量碰撞分析（索引+评分）耗时数秒，放后台线程执行，避免 EDT 卡死
        if (collisionWorker != null && !collisionWorker.isDone()) collisionWorker.cancel(true);
        final Map<String, List<CounterpartyRelation>> relations = allCounterpartyRelations;
        collisionDetailPanel.removeAll();
        addPlainText("正在执行全量交集分析，请稍候…");
        refreshDetail();
        collisionWorker = new SwingWorker<CollisionAnalyzer.CollisionResult, Void>() {
            @Override
            protected CollisionAnalyzer.CollisionResult doInBackground() {
                CollisionAnalyzer analyzer = new CollisionAnalyzer();
                return analyzer.analyze(relations);
            }

            @Override
            protected void done() {
                if (isCancelled()) return;
                // 分析期间关联人数据已切换（新任务会另行刷新），丢弃过期结果
                if (allCounterpartyRelations != relations) return;
                try {
                    updateCollisionPanel(get());
                } catch (Exception e) {
                    System.err.println("[CollisionAnalysisTab] 全量交集分析失败: " + e.getMessage());
                    showEmptyState();
                }
            }
        };
        collisionWorker.execute();
    }

    /** 名称匹配用清洗：去掉空格/全角空格/零宽字符（与全局名称清洗口径一致），防止隐藏空白导致匹配失败 */
    private static final java.util.regex.Pattern NAME_WS = java.util.regex.Pattern.compile("[\\s　​]");

    private String cleanName(String raw) {
        // 预编译正则：本方法在碰撞详情渲染时会被调用上千次，String.replaceAll 每次都会重新编译pattern
        return raw == null ? "" : NAME_WS.matcher(raw).replaceAll("");
    }

    // ==================== 工具方法 ====================

    /** 碰撞分兜底：NaN/Infinity 视为 0，避免排到最前面 */
    private static double safeScore(CollisionPoint cp) {
        double score = cp.getCollisionScore();
        return Double.isFinite(score) ? score : 0;
    }

    private String formatAmount(double amount) {
        if (!Double.isFinite(amount) || amount <= 0) return "";
        if (amount >= 100000000) return String.format("%.1f亿", amount / 100000000);
        if (amount >= 10000) return String.format("%.1f万", amount / 10000);
        return String.format("%,.0f", amount);
    }
}
