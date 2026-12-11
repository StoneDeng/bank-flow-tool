package com.bankflow.ui.visualization;

import com.bankflow.analysis.AccountIdentityResolver;
import com.bankflow.analysis.AnomalyDetector;
import com.bankflow.analysis.TenureAnalyzer;
import com.bankflow.config.ConfigUtils;
import com.bankflow.io.PersonnelCacheService;
import com.bankflow.io.PersonnelInfoParser;
import com.bankflow.model.BankAccountInfo;
import com.bankflow.model.PersonnelRecord;
import com.bankflow.model.PersonnelRecord.FamilyMember;
import com.bankflow.model.PersonnelRecord.ResumeEntry;
import com.bankflow.model.TenureProfile;
import com.bankflow.model.TenureProfile.KpiType;
import com.bankflow.model.TenureProfile.OverlayItem;
import com.bankflow.model.TenureProfile.OverlayMode;
import com.bankflow.model.TenureProfile.OverlayResult;
import com.bankflow.model.TenureProfile.Segment;
import com.bankflow.model.TenureProfile.SegmentRisk;
import com.bankflow.model.TenureProfile.Stats;
import com.bankflow.model.TenureProfile.WatchlistHit;
import com.bankflow.model.TransactionRecord;
import com.bankflow.ui.UIConstants;
import com.bankflow.ui.theme.Colors;
import com.bankflow.ui.theme.DialogStyle;
import com.bankflow.ui.theme.UIComponents;
import com.bankflow.ui.util.TableFiller;
import com.bankflow.util.TimingLogger;
import com.bankflow.util.TransactionClassifier;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.border.MatteBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static com.bankflow.ui.visualization.TabUIHelper.escapeHtml;

/**
 * 履历时间轴子页签（隶属"人物画像分析"）。
 * <p>
 * 用户上传人事档案表（.xls/.xlsx），解析为结构化履历，以垂直时间轴展示；
 * 统计每段任期的资金画像（收支/净流入/对手方/大额/活跃月份），
 * 并按"异常 / 全部大额 / 指定对手方 / 指定交易类型"四种叠加层展示明细。
 * <p>
 * 统计全部委托 {@link TenureAnalyzer}，本类只负责渲染与双击穿透；
 * 解析结果按案件缓存到案件根目录，支持手工纠正。
 */
public class ResumeTimelineTab extends JPanel {

    private PersonnelRecord currentRecord;
    private String currentTargetPerson;
    private List<AnomalyDetector.AnomalyTransaction> currentAnomalies = new ArrayList<>();
    private List<TransactionRecord> transactions = new ArrayList<>();
    private TenureProfile tenureProfile;
    /** 分类结果：工资收入 KPI / 占比 / 下钻优先读 SUB_SALARY，null 时回退对手方名字口径 */
    private com.bankflow.analysis.TransactionCategoryAnalyzer.Summary categorySummary;
    private Map<String, List<BankAccountInfo>> bankAccountInfoMap;
    private List<String> watchlist = new ArrayList<>();
    private ResumeEntry soloEntry;   // "只看这一段"筛选；null 表示全部任期
    private boolean scrollToTopOnNextPaint; // 聚焦切换后内容高度变化，下一次渲染完成回到顶部

    private final TenureAnalyzer tenureAnalyzer = new TenureAnalyzer();

    private JPanel contentPanel;      // 中部可滚动内容
    private JScrollPane scrollPane;   // 内容滚动容器
    private JPanel emptyHintPanel;    // 未加载时的居中提示页
    private JButton uploadBtn;        // 上传按钮（加载/分析进行中置灰，完成后启用）
    private JButton editBtn;          // 手工纠正档案
    private JButton watchlistBtn;     // 案件级关注名单
    private JPanel progressPanel;     // 解析进度（默认隐藏）
    private JProgressBar progressBar;
    private JLabel progressLabel;
    private boolean uploadAllowed;    // 外部（分析状态）允许上传
    private int parseVersion;         // 解析任务版本号，切案件/重开解析时递增以丢弃过期结果
    private int renderVersion;        // 渲染任务版本号，丢弃过期的后台分析结果
    private boolean renderInFlight;   // 同一时刻只跑一个后台分析任务
    private boolean renderQueued;     // 分析期间又有新请求，完成后按最新状态重跑

    private OverlayMode overlayMode = OverlayMode.ANOMALY;
    private final List<JToggleButton> overlayButtons = new ArrayList<>();
    private JCheckBox highRiskOnlyBox;
    private boolean highRiskOnly = true;   // 异常叠加层默认只展示高/极高风险，可切换查看全部
    private JTextField overlayInput;
    private Timer overlayDebounce;
    private final Set<ResumeEntry> expandedEntries = new HashSet<>();
    private boolean outOfRangeExpanded;   // "不属于任何履历区间"节点的明细展开状态
    private long maxTenureMonths = 1;

    private Consumer<List<String>> penetrateCallback;
    /** 按对手方+时间范围筛选汇总流水：(目标人员, 对手方, 起始月, 结束月) */
    @FunctionalInterface
    public interface QuadFilter {
        void accept(String targetPerson, String counterparty,
                    java.time.YearMonth startMonth, java.time.YearMonth endMonth);
    }
    private QuadFilter filterByCounterpartyCallback;
    private String sourceFileName = "";

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DecimalFormat AMOUNT_FMT = new DecimalFormat("#,##0.00");
    private static final DecimalFormat WAN_FMT = new DecimalFormat("#,##0.00");

    // 语义色：风险 / 关注 / 现金（避免红色被重复占用）
    private static final Font NUM_FONT = UIConstants.CHINESE_FONT.deriveFont(Font.BOLD, 15f);

    public ResumeTimelineTab() {
        setLayout(new BorderLayout());
        setBackground(UIConstants.PAGE_BG);
        initUI();
    }

    private void initUI() {
        overlayDebounce = new Timer(250, e -> renderIfReady());
        overlayDebounce.setRepeats(false);

        // 顶部工具条：按钮分组 + 独立进度行 + 说明行，避免长提示挤压按钮
        JPanel toolbar = new JPanel(new BorderLayout());
        toolbar.setBackground(UIConstants.CARD_BG);
        toolbar.setBorder(new EmptyBorder(10, 12, 8, 12));

        uploadBtn = UIComponents.primaryButton("上传人事档案表");
        uploadBtn.setEnabled(false); // 默认禁用：加载/分析进行中不可上传，分析完成后启用
        uploadBtn.setToolTipText("支持 .xls / .xlsx；需先完成数据分析并在左侧选中目标人员，档案姓名须与目标人员一致");
        uploadBtn.addActionListener(e -> chooseAndParse());

        editBtn = UIComponents.secondaryButton("编辑档案");
        editBtn.setEnabled(false);
        editBtn.setToolTipText("手工纠正解析结果（履历、家庭成员等），保存后写入案件缓存");
        editBtn.addActionListener(e -> openEditDialog());

        watchlistBtn = UIComponents.secondaryButton("关注名单");
        watchlistBtn.setEnabled(false);
        watchlistBtn.setToolTipText("维护本案关注的人名/单位，用于统计任期内的关注对象往来");
        watchlistBtn.addActionListener(e -> openWatchlistDialog());

        JPanel leftBtns = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        leftBtns.setOpaque(false);
        leftBtns.add(uploadBtn);
        leftBtns.add(editBtn);
        leftBtns.add(watchlistBtn);
        toolbar.add(leftBtns, BorderLayout.WEST);

        // 提示与按钮同处一行（右对齐），避免单独占一行造成工具栏堆叠
        JLabel hintBar = new JLabel("支持 .xls / .xlsx　·　档案姓名须与目标人员一致");
        hintBar.setFont(UIConstants.CAPTION_FONT);
        hintBar.setForeground(UIConstants.TEXT_PLACEHOLDER);
        hintBar.setToolTipText("解析结果按案件缓存，切换人员或重启自动恢复");
        toolbar.add(hintBar, BorderLayout.EAST);

        // 解析进度独占一行，避免与按钮抢空间
        progressPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        progressPanel.setOpaque(false);
        progressPanel.setBorder(new EmptyBorder(0, 12, 8, 12));
        progressLabel = new JLabel(" ");
        progressLabel.setFont(UIConstants.CAPTION_FONT);
        progressLabel.setForeground(UIConstants.TEXT_SECONDARY);
        progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        progressBar.setFont(UIConstants.CAPTION_FONT);
        progressBar.setPreferredSize(new Dimension(220, 18));
        progressPanel.add(progressLabel);
        progressPanel.add(progressBar);
        progressPanel.setVisible(false);

        JPanel toolbarWrap = new JPanel(new BorderLayout());
        toolbarWrap.setBackground(UIConstants.CARD_BG);
        toolbarWrap.add(toolbar, BorderLayout.NORTH);
        toolbarWrap.add(progressPanel, BorderLayout.SOUTH);

        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.setBackground(UIConstants.CARD_BG);
        top.add(toolbarWrap);
        top.add(buildOverlayBar());
        add(top, BorderLayout.NORTH);

        // 中部内容
        contentPanel = new ScrollableStackPanel();
        contentPanel.setBackground(UIConstants.PAGE_BG);
        // 左右/底部不留内边距：时间轴卡/家庭关系卡与上方工具栏白条同宽（顶部保留 8px 间距）
        contentPanel.setBorder(new EmptyBorder(8, 0, 0, 0));
        JScrollPane scroll = new JScrollPane(contentPanel);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(UIConstants.PAGE_BG);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        // 与 TabUIHelper.createStyledScrollPane 保持一致：默认单位增量是 1px，滚轮一格几乎不动
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        scrollPane = scroll;
        add(scroll, BorderLayout.CENTER);

        // 未加载档案时的提示页：GridBagLayout 让内容在页面正中（水平+垂直）
        emptyHintPanel = new JPanel(new GridBagLayout());
        emptyHintPanel.setBackground(UIConstants.PAGE_BG);
        JLabel hint = new JLabel("<html><div style='text-align:center;color:"
                + com.bankflow.ui.theme.Colors.toHex(UIConstants.TEXT_PLACEHOLDER) + ";'>"
                + "<h2>履历时间轴</h2><p>暂无履历数据，请先上传人事档案表</p>"
                + "<p style='font-size:11px;'>点击左上角「上传人事档案表」后可查看职业履历、任期资金画像与叠加明细；解析结果会按案件缓存</p></div></html>");
        emptyHintPanel.add(hint);

        showEmptyHint();
    }

    /** 叠加层选择条：模式分段控件 + 关键词输入同处一行，工具栏整体只占两行 */
    private JComponent buildOverlayBar() {
        JPanel bar = new JPanel(new BorderLayout(10, 0));
        bar.setBackground(UIConstants.CARD_BG);
        bar.setBorder(new EmptyBorder(0, 12, 10, 12));

        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        row.setOpaque(false);
        JLabel label = new JLabel("叠加层：");
        label.setFont(UIConstants.CAPTION_FONT);
        label.setForeground(UIConstants.TEXT_SECONDARY);
        row.add(label);

        ButtonGroup group = new ButtonGroup();
        for (OverlayMode mode : OverlayMode.values()) {
            JToggleButton button = new JToggleButton(mode.getLabel());
            button.setFont(UIConstants.CAPTION_FONT);
            button.setFocusPainted(false);
            button.setBorder(new EmptyBorder(4, 10, 4, 10));
            button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            button.addActionListener(e -> {
                overlayMode = mode;
                onOverlayModeChanged();
            });
            group.add(button);
            overlayButtons.add(button);
            row.add(button);
            if (mode == overlayMode) button.setSelected(true);
        }

        // 异常模式专用：默认只看高/极高风险，避免中/低风险稀释线索
        highRiskOnlyBox = new JCheckBox("仅看高/极高", highRiskOnly);
        highRiskOnlyBox.setFont(UIConstants.CAPTION_FONT);
        highRiskOnlyBox.setForeground(UIConstants.TEXT_SECONDARY);
        highRiskOnlyBox.setOpaque(false);
        highRiskOnlyBox.setFocusPainted(false);
        highRiskOnlyBox.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        highRiskOnlyBox.setToolTipText("默认只展示高风险与极高风险异常；取消勾选可查看中/低风险");
        highRiskOnlyBox.addActionListener(e -> {
            highRiskOnly = highRiskOnlyBox.isSelected();
            renderIfReady();
        });
        row.add(highRiskOnlyBox);

        // 模式与关键词之间的竖向分隔，保持一行内的视觉分组
        JPanel sepWrap = new JPanel(new GridBagLayout());
        sepWrap.setOpaque(false);
        sepWrap.setPreferredSize(new Dimension(13, 18));
        JSeparator sep = new JSeparator(SwingConstants.VERTICAL);
        sep.setPreferredSize(new Dimension(1, 18));
        sep.setForeground(UIConstants.BORDER_LIGHT);
        sepWrap.add(sep);
        row.add(sepWrap);

        JLabel searchIcon = new JLabel("关键词");
        searchIcon.setFont(UIConstants.CAPTION_FONT);
        searchIcon.setForeground(UIConstants.TEXT_PLACEHOLDER);
        row.add(searchIcon);

        overlayInput = new JTextField(18);
        overlayInput.setFont(UIConstants.SMALL_FONT);
        overlayInput.setPreferredSize(new Dimension(220, 26));
        overlayInput.addActionListener(e -> {
            overlayDebounce.stop();
            renderIfReady();
        });
        overlayInput.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { restartOverlayDebounce(); }
            @Override public void removeUpdate(DocumentEvent e) { restartOverlayDebounce(); }
            @Override public void changedUpdate(DocumentEvent e) { restartOverlayDebounce(); }
        });
        row.add(overlayInput);

        JButton clearBtn = UIComponents.textButton("×");
        clearBtn.setFont(UIConstants.SUBTITLE_FONT);
        clearBtn.setBorder(new EmptyBorder(0, 6, 0, 6));
        clearBtn.setToolTipText("清空关键词");
        clearBtn.addActionListener(e -> {
            overlayDebounce.stop();
            overlayInput.setText("");
            renderIfReady();
        });
        row.add(clearBtn);
        bar.add(row, BorderLayout.WEST);

        JLabel inputTip = new JLabel("回车立即筛选 · 停顿自动刷新");
        inputTip.setFont(UIConstants.CAPTION_FONT);
        inputTip.setForeground(UIConstants.TEXT_PLACEHOLDER);
        bar.add(inputTip, BorderLayout.EAST);

        updateOverlayButtonStyles();
        updateOverlayInputState();
        return bar;
    }

    private void updateOverlayButtonStyles() {
        for (JToggleButton button : overlayButtons) {
            boolean selected = button.isSelected();
            button.setOpaque(true);
            button.setBackground(selected ? UIConstants.PRIMARY_LIGHT : UIConstants.CARD_BG);
            button.setForeground(selected ? UIConstants.PRIMARY_COLOR : UIConstants.TEXT_SECONDARY);
            button.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(selected ? UIConstants.PRIMARY_BORDER
                            : UIConstants.BORDER_LIGHT, 1, true),
                    new EmptyBorder(4, 9, 4, 9)));
        }
    }

    private void updateOverlayInputState() {
        if (highRiskOnlyBox != null) {
            highRiskOnlyBox.setVisible(overlayMode == OverlayMode.ANOMALY);
            if (highRiskOnlyBox.getParent() != null) highRiskOnlyBox.getParent().revalidate();
        }
        if (overlayInput == null) return;
        boolean needInput = overlayMode == OverlayMode.COUNTERPARTY || overlayMode == OverlayMode.TRADE_TYPE;
        overlayInput.setEnabled(needInput);
        overlayInput.setToolTipText(needInput
                ? (overlayMode == OverlayMode.COUNTERPARTY ? "输入对手方关键词，回车立即筛选" : "输入交易类型关键词，回车立即筛选")
                : "当前叠加层无需关键词");
    }

    private void restartOverlayDebounce() {
        if (overlayMode != OverlayMode.COUNTERPARTY && overlayMode != OverlayMode.TRADE_TYPE) return;
        overlayDebounce.restart();
    }

    private void onOverlayModeChanged() {
        updateOverlayButtonStyles();
        updateOverlayInputState();
        if (overlayInput != null && overlayInput.isEnabled()) overlayInput.requestFocusInWindow();
        renderIfReady();
    }

    /** 切换中部显示：提示页 or 内容滚动区 */
    private void showCenter(Component target) {
        if (emptyHintPanel.getParent() == this) remove(emptyHintPanel);
        if (scrollPane.getParent() == this) remove(scrollPane);
        add(target, BorderLayout.CENTER);
        revalidate();
        repaint();
    }

    // ==================== 对外接口 ====================

    /** 上传按钮开关：加载/分析进行中置灰，分析完成后启用 */
    public void setUploadEnabled(boolean enabled) {
        this.uploadAllowed = enabled;
        if (uploadBtn != null) uploadBtn.setEnabled(enabled);
        if (watchlistBtn != null) watchlistBtn.setEnabled(enabled);
    }

    /** 穿透回调：双击叠加明细时，把原始行交给汇总流水定位 */
    public void setPenetrateCallback(Consumer<List<String>> callback) {
        this.penetrateCallback = callback;
    }

    /** 按对手方+时间范围筛选回调：双击可疑对手方时，把 (目标人员, 对手方, 起始月, 结束月) 交给汇总流水筛选 */
    public void setFilterByCounterpartyCallback(QuadFilter callback) {
        this.filterByCounterpartyCallback = callback;
    }

    /** 由 VisualizationPanel 推送：当前目标人员 + 其异常交易（用于时间轴叠加） */
    public void setAnomalyContext(String targetPerson, List<AnomalyDetector.AnomalyTransaction> anomalies) {
        // 同一人员的异常池刷新（分析完成/重跑）不应清空画像与聚焦状态，
        // 否则每次推送都会重置"只看本段"并重新全量扫描流水。
        boolean samePerson = currentRecord != null
                && matchByName(currentRecord.getName(), targetPerson)
                && matchByName(currentTargetPerson, targetPerson);
        this.currentTargetPerson = targetPerson;
        this.currentAnomalies = anomalies != null ? new ArrayList<>(anomalies) : new ArrayList<>();
        reloadWatchlist();

        if (currentRecord != null) {
            if (!matchByName(currentRecord.getName(), targetPerson)) {
                // 目标人员切换后，档案不再匹配，先清空再尝试恢复该人员自己的缓存；
                // 同时作废在途分析，避免旧档案结果回来后按空档案渲染而抛空指针
                renderVersion++;
                renderQueued = false;
                currentRecord = null;
                tenureProfile = null;
                soloEntry = null;
                expandedEntries.clear();
                sourceFileName = "";
                updateEditButton();
                showEmptyHint();
                loadCachedRecord(targetPerson);
            } else {
                if (!samePerson) {
                    tenureProfile = null;
                    soloEntry = null;
                    expandedEntries.clear();
                }
                render();
            }
            return;
        }
        tenureProfile = null;
        soloEntry = null;
        expandedEntries.clear();
        loadCachedRecord(targetPerson);
    }

    /** 由 FamilyAssetTab 透传全量流水（任期画像 / 家庭成员碰撞 / 穿透都用它） */
    public void setTransactions(List<TransactionRecord> transactions) {
        // 上游每次刷新都会重复推送同一份流水；引用与笔数都未变时保留已算好的画像
        if (transactions == this.transactions
                && (transactions == null || transactions.size() == this.transactions.size())) return;
        this.transactions = transactions != null ? transactions : new ArrayList<>();
        tenureProfile = null;
        if (currentRecord != null) render();
    }

    /** 由 FamilyAssetTab 透传银行账户信息（定向查询），用于同名账户按身份证号绑定 */
    public void setBankAccountInfoMap(Map<String, List<BankAccountInfo>> bankAccountInfoMap) {
        if (bankAccountInfoMap == this.bankAccountInfoMap) return;
        this.bankAccountInfoMap = bankAccountInfoMap;
        tenureProfile = null;
        if (currentRecord != null) render();
    }

    /** 由 FamilyAssetTab 透传分类结果：工资收入改读分类 SUB_SALARY（含无对手方的备注型工资） */
    public void setCategorySummary(com.bankflow.analysis.TransactionCategoryAnalyzer.Summary summary) {
        if (summary == this.categorySummary) return;
        this.categorySummary = summary;
        tenureProfile = null;
        if (currentRecord != null) render();
    }

    public void clearAll() {
        parseVersion++; // 丢弃仍在后台解析的结果
        renderVersion++; // 丢弃仍在后台分析的结果
        renderQueued = false;
        scrollToTopOnNextPaint = false;
        currentRecord = null;
        currentTargetPerson = null;
        currentAnomalies = new ArrayList<>();
        transactions = new ArrayList<>();
        tenureProfile = null;
        categorySummary = null;
        soloEntry = null;
        updateWatchlistButton();
        sourceFileName = "";
        updateEditButton();
        showEmptyHint();
    }

    // ==================== 档案缓存 / 手工纠正 ====================

    private void loadCachedRecord(String target) {
        if (target == null || target.trim().isEmpty()) return;
        PersonnelRecord cached = PersonnelCacheService.load(target);
        if (cached == null || !matchByName(cached.getName(), target)) return;
        currentRecord = cached;
        sourceFileName = "";
        tenureProfile = null;
        updateEditButton();
        render();
    }

    private void updateEditButton() {
        if (editBtn != null) editBtn.setEnabled(currentRecord != null);
    }

    // ==================== 案件级关注名单 ====================

    private void reloadWatchlist() {
        watchlist = com.bankflow.io.WatchlistService.load();
        updateWatchlistButton();
    }

    private void updateWatchlistButton() {
        if (watchlistBtn == null) return;
        watchlistBtn.setText(watchlist.isEmpty() ? "关注名单" : "关注名单（" + watchlist.size() + "）");
    }

    /** 维护案件级关注名单：每行一个姓名/单位，保存后立即刷新任期统计 */
    private void openWatchlistDialog() {
        // 关注名单内容：提示 + 文本区 + 按钮（全部构建好后一次性传给 DialogStyle）
        JPanel form = new JPanel(new BorderLayout(0, 6));
        form.setBorder(new EmptyBorder(12, 12, 4, 12));
        JLabel tip = new JLabel("<html>每行一个关注对象（人名 / 单位，可写单位简称）。<br/>"
                + "保存到案件根目录「关注名单.json」，切换案件自动读取。</html>");
        tip.setFont(UIConstants.CAPTION_FONT);
        tip.setForeground(UIConstants.TEXT_SECONDARY);
        form.add(tip, BorderLayout.NORTH);

        JTextArea area = new JTextArea(String.join("\n", watchlist), 14, 40);
        area.setFont(UIConstants.SMALL_FONT);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        form.add(new JScrollPane(area), BorderLayout.CENTER);

        // dialog 引用在 lambda 中捕获（DialogStyle 返回的 JDialog）
        final JDialog[] dialogHolder = new JDialog[1];

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setBorder(new EmptyBorder(0, 12, 12, 12));
        JButton cancel = UIComponents.secondaryButton("取消");
        JButton save = UIComponents.primaryButton("保存");
        cancel.addActionListener(e -> dialogHolder[0].dispose());
        save.addActionListener(e -> {
            List<String> next = new ArrayList<>();
            for (String line : area.getText().split("\\R")) {
                String value = line.trim();
                if (!value.isEmpty() && !next.contains(value)) next.add(value);
            }
            watchlist = next;
            com.bankflow.io.WatchlistService.save(next);
            updateWatchlistButton();
            dialogHolder[0].dispose();
            if (currentRecord != null) render();
        });
        buttons.add(cancel);
        buttons.add(save);

        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.add(form, BorderLayout.CENTER);
        root.add(buttons, BorderLayout.SOUTH);

        // 统一弹窗风格：APPLICATION_MODAL 表单 + pack() 自适应
        // 注意：模态弹窗的 open() 会阻塞到关闭才返回，必须先 build→赋值→setVisible，否则关闭按钮回调拿到 null
        dialogHolder[0] = DialogStyle.form(this, "关注名单")
                .sizePacked()
                .content(root)
                .build();
        dialogHolder[0].setVisible(true);
    }

    /** 打开"编辑档案"弹窗：手工纠正姓名/单位/职务/履历/家庭成员 */
    private void openEditDialog() {
        if (currentRecord == null) return;

        // dialog 引用在 lambda 中捕获（DialogStyle 返回后再赋值）
        final JDialog[] dialogHolder = new JDialog[1];

        // ==================== 顶部：标题 + 提示 ====================
        JPanel north = new JPanel();
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        north.setBackground(UIConstants.PAGE_BG);
        north.setBorder(new EmptyBorder(12, 14, 8, 14));

        JPanel titleRow = new JPanel(new BorderLayout());
        titleRow.setOpaque(false);
        titleRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        titleRow.add(UIComponents.sectionHeader("编辑人事档案"), BorderLayout.WEST);
        JLabel titleHint = new JLabel("修改后点「保存」写入案件缓存");
        titleHint.setFont(UIConstants.CAPTION_FONT);
        titleHint.setForeground(UIConstants.TEXT_PLACEHOLDER);
        titleRow.add(titleHint, BorderLayout.EAST);
        titleRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, titleRow.getPreferredSize().height));
        north.add(titleRow);

        // ==================== 中部：基本信息 / 履历 / 家庭成员 ====================
        JTextField nameField = new JTextField(currentRecord.getName());
        JTextField idField = new JTextField(currentRecord.getIdCard());
        JTextField unitField = new JTextField(currentRecord.getCurrentUnit());
        JTextField posField = new JTextField(currentRecord.getCurrentPosition());
        styleFormField(nameField);
        styleFormField(idField);
        styleFormField(unitField);
        styleFormField(posField);

        JPanel basicCard = UIComponents.card();
        basicCard.setLayout(new BorderLayout(0, 8));
        basicCard.setAlignmentX(Component.LEFT_ALIGNMENT);
        basicCard.add(cardSection("基本信息"), BorderLayout.NORTH);

        JPanel basicForm = new JPanel(new GridBagLayout());
        basicForm.setOpaque(false);
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(3, 0, 3, 8);
        gc.anchor = GridBagConstraints.WEST;
        gc.fill = GridBagConstraints.HORIZONTAL;
        gc.gridx = 0;
        gc.weightx = 0;
        int row = 0;
        addCardFormRow(basicForm, gc, row++, "姓名", nameField);
        addCardFormRow(basicForm, gc, row++, "身份证号", idField);
        addCardFormRow(basicForm, gc, row++, "工作单位", unitField);
        addCardFormRow(basicForm, gc, row, "现任职务", posField);
        basicCard.add(basicForm, BorderLayout.CENTER);
        basicCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, basicCard.getPreferredSize().height));

        JTextArea resumeArea = new JTextArea(resumeToText());
        JPanel resumeCard = buildTextCard("履历", "每行：起止时间 | 单位 | 职务", resumeArea, 210);
        JTextArea familyArea = new JTextArea(familyToText());
        JPanel familyCard = buildTextCard("家庭成员", "每行：称谓 | 姓名 | 工作单位及职务", familyArea, 130);

        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBackground(UIConstants.PAGE_BG);
        content.add(basicCard);
        content.add(Box.createVerticalStrut(10));
        content.add(resumeCard);
        content.add(Box.createVerticalStrut(10));
        content.add(familyCard);

        JScrollPane contentScroll = new JScrollPane(content);
        contentScroll.setBorder(null);
        contentScroll.getViewport().setBackground(UIConstants.PAGE_BG);
        contentScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        contentScroll.getVerticalScrollBar().setUnitIncrement(16);

        JPanel centerWrap = new JPanel(new BorderLayout());
        centerWrap.setBackground(UIConstants.PAGE_BG);
        centerWrap.setBorder(new EmptyBorder(0, 14, 0, 16));
        centerWrap.add(contentScroll, BorderLayout.CENTER);

        // ==================== 底部：时间格式提示 + 取消/保存 ====================
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setBackground(UIConstants.PAGE_BG);
        bottom.setBorder(new EmptyBorder(8, 14, 12, 14));

        JLabel formatHint = new JLabel("时间支持：2009.09-2013.07、2025.07-今、2013年7月1日—2015年8月31日");
        formatHint.setFont(UIConstants.CAPTION_FONT);
        formatHint.setForeground(UIConstants.TEXT_PLACEHOLDER);
        bottom.add(formatHint, BorderLayout.WEST);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton cancel = UIComponents.secondaryButton("取消");
        JButton save = UIComponents.primaryButton("保存");
        cancel.addActionListener(e -> dialogHolder[0].dispose());
        save.addActionListener(e -> {
            boolean ok = applyEdit(nameField.getText(), idField.getText(), unitField.getText(),
                    posField.getText(), resumeArea.getText(), familyArea.getText());
            if (ok) dialogHolder[0].dispose();
        });
        buttons.add(cancel);
        buttons.add(save);
        bottom.add(buttons, BorderLayout.EAST);

        // 统一弹窗风格：APPLICATION_MODAL 表单 + 大尺寸桶（760~880 宽 / 540~720 高）
        JPanel root = new JPanel(new BorderLayout(0, 0));
        root.setBackground(UIConstants.PAGE_BG);
        root.add(north, BorderLayout.NORTH);
        root.add(centerWrap, BorderLayout.CENTER);
        root.add(bottom, BorderLayout.SOUTH);

        dialogHolder[0] = DialogStyle.form(this, "编辑人事档案")
                .customSize(760, 880, 540, 720)
                .content(root)
                .build();
        dialogHolder[0].setVisible(true);
    }

    /** 弹窗内的输入框样式：统一高度与浅描边 */
    private static void styleFormField(JTextField field) {
        field.setFont(UIConstants.SMALL_FONT);
        field.setPreferredSize(new Dimension(0, 28));
        field.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_SM),
                new EmptyBorder(2, 8, 2, 8)));
    }

    /** 卡片内的区块标题（蓝色竖条 + 粗体，与叠加明细弹窗一致） */
    private static JComponent cardSection(String title) {
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);
        wrap.add(UIComponents.sectionHeader(title), BorderLayout.WEST);
        return wrap;
    }

    /** 文本卡片：区块标题 + 单行提示 + 可滚动多行编辑区 */
    private static JPanel buildTextCard(String title, String hint, JTextArea area, int height) {
        area.setFont(UIConstants.SMALL_FONT);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setBorder(new EmptyBorder(6, 8, 6, 8));

        JScrollPane scroll = new JScrollPane(area);
        scroll.setBorder(new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_SM));
        scroll.setPreferredSize(new Dimension(0, height));
        scroll.getViewport().setBackground(Color.WHITE);
        scroll.getVerticalScrollBar().setUnitIncrement(16);

        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(cardSection(title), BorderLayout.WEST);
        JLabel hintLabel = new JLabel(hint);
        hintLabel.setFont(UIConstants.CAPTION_FONT);
        hintLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);
        head.add(hintLabel, BorderLayout.EAST);

        JPanel card = UIComponents.card();
        card.setLayout(new BorderLayout(0, 8));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(head, BorderLayout.NORTH);
        card.add(scroll, BorderLayout.CENTER);
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, card.getPreferredSize().height));
        return card;
    }

    private static void addCardFormRow(JPanel form, GridBagConstraints gc, int row, String label, JComponent field) {
        gc.gridy = row;
        gc.gridx = 0;
        gc.weightx = 0;
        JLabel l = new JLabel(label);
        l.setFont(UIConstants.CAPTION_FONT);
        l.setForeground(UIConstants.TEXT_SECONDARY);
        l.setPreferredSize(new Dimension(72, 22));
        form.add(l, gc);

        gc.gridx = 1;
        gc.weightx = 1;
        form.add(field, gc);
    }

    private String resumeToText() {
        StringBuilder sb = new StringBuilder();
        for (ResumeEntry e : currentRecord.getResumeEntries()) {
            sb.append(e.periodText != null ? e.periodText : "").append(" | ")
                    .append(e.unit != null ? e.unit : "").append(" | ")
                    .append(e.position != null ? e.position : "").append("\n");
        }
        return sb.toString();
    }

    private String familyToText() {
        StringBuilder sb = new StringBuilder();
        for (FamilyMember m : currentRecord.getFamilyMembers()) {
            sb.append(m.relation != null ? m.relation : "").append(" | ")
                    .append(m.name != null ? m.name : "").append(" | ")
                    .append(m.unitAndPosition != null ? m.unitAndPosition : "").append("\n");
        }
        return sb.toString();
    }

    /** 校验并应用手工修改；返回 false 时弹窗已提示，对话框保持打开 */
    private boolean applyEdit(String name, String idCard, String unit, String position,
                              String resumeText, String familyText) {
        String trimmedName = name != null ? name.trim() : "";
        if (!matchByName(trimmedName, currentTargetPerson)) {
            UIComponents.showInfo(this,
                    "档案姓名「" + (trimmedName.isEmpty() ? "（空）" : trimmedName) + "」与当前目标人员「"
                            + currentTargetPerson + "」不一致，保存后档案会挂到错误的人员名下。",
                    "姓名不匹配");
            return false;
        }

        List<String> errors = new ArrayList<>();
        List<ResumeEntry> entries = parseResumeText(resumeText, errors);
        List<FamilyMember> members = parseFamilyText(familyText, errors);
        if (!errors.isEmpty()) {
            UIComponents.showInfo(this,
                    "档案内容有误：\n" + String.join("\n", errors)
                            + "\n\n履历时间支持：2009.09-2013.07、2025.07-今、2025.07至今、2013年7月1日—2015年8月31日",
                    "格式错误");
            return false;
        }

        currentRecord.setName(trimmedName);
        currentRecord.setIdCard(idCard);
        currentRecord.setCurrentUnit(unit);
        currentRecord.setCurrentPosition(position);
        currentRecord.getResumeEntries().clear();
        currentRecord.getResumeEntries().addAll(entries);
        currentRecord.getFamilyMembers().clear();
        currentRecord.getFamilyMembers().addAll(members);

        boolean saved = PersonnelCacheService.save(currentRecord, sourceFileName, true);
        tenureProfile = null;
        updateEditButton();
        render();
        if (!saved) {
            // 之前写缓存失败只打日志，界面上表现为"点了保存却什么都没变"
            UIComponents.showInfo(this,
                    "档案修改已在当前界面生效，但未能写入案件缓存，切换人员或重启后会丢失。\n"
                            + "请确认案件目录存在且可写，然后再保存一次。",
                    "保存到缓存失败");
        }
        return true;
    }

    private static String entryPeriodText(ResumeEntry entry) {
        if (entry.periodText != null && !entry.periodText.isEmpty()) return entry.periodText;
        String start = entry.start != null ? entry.start.toString() : "时间不详";
        if (entry.ongoing) return start + "-今";
        return entry.end != null ? start + "-" + entry.end : start + "-时间不详";
    }

    private static List<ResumeEntry> parseResumeText(String text, List<String> errors) {
        List<ResumeEntry> entries = new ArrayList<>();
        if (text == null) return entries;
        String[] lines = text.split("\\R");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].replace('｜', '|').trim();
            if (line.isEmpty()) continue;
            String[] parts = line.split("\\|", -1);
            String periodText = parts.length > 0 ? parts[0].trim() : "";
            String unit = parts.length > 1 ? parts[1].trim() : "";
            String position = parts.length > 2 ? parts[2].trim() : "";
            if (periodText.isEmpty() && unit.isEmpty() && position.isEmpty()) continue;

            ResumeEntry entry = new ResumeEntry();
            if (!periodText.isEmpty()) {
                PersonnelInfoParser.Period period = PersonnelInfoParser.parsePeriod(periodText);
                if (period == null) {
                    errors.add("履历第 " + (i + 1) + " 行时间无法识别：" + periodText);
                    continue;
                }
                if (period.start != null && period.end != null && period.end.isBefore(period.start)) {
                    errors.add("履历第 " + (i + 1) + " 行结束时间早于起始时间：" + periodText);
                    continue;
                }
                entry.start = period.start;
                entry.end = period.end;
                entry.ongoing = period.ongoing;
                entry.periodText = period.periodText;
            }
            entry.unit = unit;
            entry.position = position;
            entry.rawText = (periodText + " " + unit + " " + position).trim();
            entries.add(entry);
        }
        return entries;
    }

    private static List<FamilyMember> parseFamilyText(String text, List<String> errors) {
        List<FamilyMember> members = new ArrayList<>();
        if (text == null) return members;
        String[] lines = text.split("\\R");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].replace('｜', '|').trim();
            if (line.isEmpty()) continue;
            String[] parts = line.split("\\|", -1);
            FamilyMember member = new FamilyMember();
            member.relation = parts.length > 0 ? parts[0].trim() : "";
            member.name = parts.length > 1 ? parts[1].trim() : "";
            member.unitAndPosition = parts.length > 2 ? parts[2].trim() : "";
            if (member.name.isEmpty()) {
                errors.add("家庭成员第 " + (i + 1) + " 行缺少姓名");
                continue;
            }
            members.add(member);
        }
        return members;
    }

    // ==================== 上传解析 ====================

    private void chooseAndParse() {
        String target = currentTargetPerson != null ? currentTargetPerson.trim() : "";
        if (target.isEmpty()) {
            UIComponents.showInfo(this, "请先在左侧选择目标人员，再上传其对应的人事档案表。",
                    "未选择目标人员");
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择人事档案表");
        chooser.setFileFilter(new FileNameExtensionFilter("Excel 文件 (*.xls, *.xlsx)", "xls", "xlsx"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        java.io.File file = chooser.getSelectedFile();
        if (file == null) return;
        startParse(file, target);
    }

    /** 后台解析 + 进度条，避免 Excel 读取阻塞 EDT */
    private void startParse(java.io.File file, String target) {
        final int version = ++parseVersion;
        uploadBtn.setEnabled(false);
        progressBar.setValue(0);
        progressBar.setString("0%");
        progressLabel.setText("正在解析人事档案…");
        progressPanel.setVisible(true);

        SwingWorker<PersonnelRecord, String> worker = new SwingWorker<PersonnelRecord, String>() {
            @Override
            protected PersonnelRecord doInBackground() {
                return PersonnelInfoParser.parse(file, (percent, message) -> {
                    setProgress(percent);
                    publish(message);
                });
            }

            @Override
            protected void process(List<String> chunks) {
                if (version != parseVersion) return;
                progressBar.setValue(getProgress());
                progressBar.setString(getProgress() + "%");
                if (!chunks.isEmpty()) progressLabel.setText(chunks.get(chunks.size() - 1));
            }

            @Override
            protected void done() {
                // 解析期间切案件/清空过，丢弃本次结果
                if (version != parseVersion) return;
                progressBar.setValue(100);
                progressBar.setString("100%");
                progressPanel.setVisible(false);
                progressLabel.setText(" ");
                uploadBtn.setEnabled(uploadAllowed);

                // 解析期间切换了目标人员，档案不再对应，丢弃
                if (currentTargetPerson == null || !matchByName(target, currentTargetPerson)) return;

                PersonnelRecord record;
                try {
                    record = get();
                } catch (Exception ex) {
                    UIComponents.showInfo(ResumeTimelineTab.this,
                            "解析人事档案失败：" + ex.getMessage(), "解析失败");
                    return;
                }
                if (record == null || (record.getName().isEmpty() && record.getResumeEntries().isEmpty())) {
                    UIComponents.showInfo(ResumeTimelineTab.this,
                            "未能从该文件解析出有效的人事档案内容，请确认表格格式。", "解析失败");
                    return;
                }
                String archiveName = record.getName() != null ? record.getName().trim() : "";
                if (!matchByName(archiveName, target)) {
                    UIComponents.showInfo(ResumeTimelineTab.this,
                            "档案人员「" + (archiveName.isEmpty() ? "（未识别姓名）" : archiveName) + "」与当前目标人员「"
                                    + target + "」不匹配，请重新上传。",
                            "人员不匹配");
                    return;
                }
                currentRecord = record;
                sourceFileName = file.getName();
                tenureProfile = null;
                updateEditButton();
                PersonnelCacheService.save(record, sourceFileName, false);
                render();
            }
        };
        worker.execute();
    }

    /**
     * 姓名匹配：去掉空白与括号注释后精确相等。
     * 不使用 contains，避免"张三"把"张三丰"的档案挂到目标人员名下。
     */
    private static boolean matchByName(String a, String b) {
        String x = stripAnnotation(normName(a));
        String y = stripAnnotation(normName(b));
        if (x.isEmpty() || y.isEmpty()) return false;
        return x.equals(y);
    }

    /** 归一化姓名：去所有空白（含全角空格、零宽字符） */
    private static String normName(String s) {
        if (s == null) return "";
        return s.replaceAll("[\\s\\u3000\\u200B\\u200C\\u200D\\uFEFF]+", "");
    }

    /** 去掉姓名后的括号注释，如"张三（曾用名）" → "张三" */
    private static String stripAnnotation(String s) {
        String stripped = s.replaceAll("[（(][^（()）]*[)）]", "");
        return stripped.isEmpty() ? s : stripped;
    }

    // ==================== 渲染 ====================

    private void showEmptyHint() {
        contentPanel.removeAll();
        showCenter(emptyHintPanel);
    }

    private void renderIfReady() {
        if (currentRecord == null) return;
        render();
    }

    private void render() {
        if (currentRecord == null) {
            showEmptyHint();
            return;
        }
        // 单飞：分析期间只记录“需要重跑”，避免连续输入/切换时并发出多个全量分析
        if (renderInFlight) {
            renderQueued = true;
            return;
        }
        renderInFlight = true;
        final int version = ++renderVersion;

        final PersonnelRecord record = currentRecord;
        final String person = currentTargetPerson;
        final List<TransactionRecord> records = transactions;
        final List<AnomalyDetector.AnomalyTransaction> anomalies = currentAnomalies;
        final List<String> watchSnapshot = new ArrayList<>(watchlist);
        final OverlayMode mode = overlayMode;
        final String keyword = overlayInput != null ? overlayInput.getText() : "";
        final boolean highOnly = highRiskOnly;
        final TenureProfile cachedProfile = tenureProfile;
        final com.bankflow.analysis.TransactionCategoryAnalyzer.Summary classification = categorySummary;
        final List<BankAccountInfo> accounts = accountsForTarget();
        final BigDecimal threshold = largeThreshold();

        if (cachedProfile == null) {
            showAnalyzingHint();
        }

        SwingWorker<RenderResult, Void> worker = new SwingWorker<RenderResult, Void>() {
            @Override
            protected RenderResult doInBackground() {
                TenureProfile profile = cachedProfile != null ? cachedProfile
                        : computeProfile(record, records, person, accounts, threshold);
                TenureAnalyzer.applyClassifiedSalary(profile, person, classification);
                Map<ResumeEntry, SegmentRisk> risks =
                        tenureAnalyzer.assessSegmentRisks(profile, anomalies);
                Map<ResumeEntry, WatchlistHit> watchHits =
                        tenureAnalyzer.summarizeWatchlist(profile, watchSnapshot);
                OverlayResult overlay = tenureAnalyzer.overlay(profile, mode, keyword, anomalies, highOnly);
                return new RenderResult(profile, risks, watchHits, overlay);
            }

            @Override
            protected void done() {
                renderInFlight = false;
                if (renderQueued) {
                    renderQueued = false;
                    render();
                    return;
                }
                if (version != renderVersion) return;
                try {
                    RenderResult result = get();
                    // 档案已被切换/清空（如切到未上传档案的人员）：按正常空态处理，避免空指针
                    if (currentRecord == null) {
                        showEmptyHint();
                        return;
                    }
                    tenureProfile = result.profile;
                    paintResult(result);
                } catch (Exception ex) {
                    showAnalysisError(ex);
                }
            }
        };
        worker.execute();
    }

    /** 后台分析结果一次性回传，EDT 只做组件构建 */
    private static final class RenderResult {
        final TenureProfile profile;
        final Map<ResumeEntry, SegmentRisk> risks;
        final Map<ResumeEntry, WatchlistHit> watchHits;
        final OverlayResult overlay;

        RenderResult(TenureProfile profile, Map<ResumeEntry, SegmentRisk> risks,
                     Map<ResumeEntry, WatchlistHit> watchHits, OverlayResult overlay) {
            this.profile = profile;
            this.risks = risks;
            this.watchHits = watchHits;
            this.overlay = overlay;
        }
    }

    private void paintResult(RenderResult result) {
        // 空档案属于正常空态，不进入渲染与异常链路
        if (currentRecord == null) {
            showEmptyHint();
            return;
        }
        contentPanel.removeAll();
        showCenter(scrollPane);

        contentPanel.add(buildTimelineCard(result.risks, result.watchHits, result.overlay));
        contentPanel.add(vStrut(12));

        if (!currentRecord.getFamilyMembers().isEmpty()) {
            contentPanel.add(buildFamilyCard());
        }

        contentPanel.revalidate();
        contentPanel.repaint();
        if (scrollToTopOnNextPaint) {
            scrollToTopOnNextPaint = false;
            // 聚焦切换后内容高度骤变，沿用旧滚动偏移会落到家庭关系区，渲染完成后回到顶部
            SwingUtilities.invokeLater(() -> scrollPane.getVerticalScrollBar().setValue(0));
        }
    }

    private void showAnalyzingHint() {
        contentPanel.removeAll();
        JLabel loading = new JLabel("正在分析履历与流水…");
        loading.setFont(UIConstants.SMALL_FONT);
        loading.setForeground(UIConstants.TEXT_SECONDARY);
        contentPanel.add(loading);
        contentPanel.revalidate();
        contentPanel.repaint();
        showCenter(scrollPane);
    }

    private void showAnalysisError(Exception ex) {
        contentPanel.removeAll();
        String message = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
        JLabel error = new JLabel("分析失败：" + message);
        error.setFont(UIConstants.SMALL_FONT);
        error.setForeground(UIConstants.DANGER_COLOR);
        contentPanel.add(error);
        contentPanel.revalidate();
        contentPanel.repaint();
        showCenter(scrollPane);
    }

    /**
     * 任期画像计算（在后台线程执行）：仅在档案 / 流水 / 目标人员 / 账户信息变化时重算；
     * 叠加层切换、关键词输入只重跑 {@link TenureAnalyzer#overlay}，不重建统计。
     */
    private TenureProfile computeProfile(PersonnelRecord record, List<TransactionRecord> records,
                                         String person, List<BankAccountInfo> accounts,
                                         BigDecimal threshold) {
        Set<String> ownAccounts = Collections.emptySet();
        Set<String> otherAccounts = Collections.emptySet();
        if (accounts != null && !accounts.isEmpty()) {
            AccountIdentityResolver.Result identity =
                    AccountIdentityResolver.resolve(accounts, record.getIdCard());
            ownAccounts = identity.ownAccounts;
            otherAccounts = identity.otherSameNameAccounts;
        }
        return tenureAnalyzer.analyze(record, records, person, threshold, ownAccounts, otherAccounts);
    }

    /** 取当前目标人员的同名账户列表（Map 以姓名为键，匹配时忽略空白与括号注释） */
    private List<BankAccountInfo> accountsForTarget() {
        if (bankAccountInfoMap == null || bankAccountInfoMap.isEmpty()) return Collections.emptyList();
        List<BankAccountInfo> direct = bankAccountInfoMap.get(currentTargetPerson);
        if (direct != null) return direct;
        for (Map.Entry<String, List<BankAccountInfo>> entry : bankAccountInfoMap.entrySet()) {
            if (matchByName(entry.getKey(), currentTargetPerson)) return entry.getValue();
        }
        return Collections.emptyList();
    }

    private static BigDecimal largeThreshold() {
        double threshold = ConfigUtils.getAnomalyLargeAmountThreshold();
        return threshold > 0 ? BigDecimal.valueOf(threshold) : null;
    }

    /** 履历时间轴 + 叠加层 */
    private JComponent buildTimelineCard(Map<ResumeEntry, SegmentRisk> risks,
                                         Map<ResumeEntry, WatchlistHit> watchHits,
                                         OverlayResult overlay) {
        JPanel card = UIComponents.card();
        card.setLayout(new BorderLayout(0, 8));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));

        List<Segment> segments = tenureProfile.getSegments();
        if (soloEntry != null && tenureProfile.segmentFor(soloEntry) == null) {
            soloEntry = null;
        }

        // 高/极高过滤已下沉到 TenureAnalyzer.overlay，这里只消费可见明细与折叠数
        Map<ResumeEntry, List<OverlayItem>> visibleItems = new LinkedHashMap<>();
        Map<ResumeEntry, Integer> foldedCounts = new LinkedHashMap<>();
        int visibleInRange = 0;
        int foldedTotal = 0;
        for (Segment segment : segments) {
            List<OverlayItem> shown = overlay.segment(segment.entry);
            visibleItems.put(segment.entry, shown);
            int folded = overlay.folded(segment.entry);
            foldedCounts.put(segment.entry, folded);
            visibleInRange += shown.size();
            foldedTotal += folded;
        }
        List<OverlayItem> visibleOutOfRange = overlay.outOfRange;
        int foldedOutOfRange = overlay.foldedOutOfRange;

        maxTenureMonths = 1;
        for (Segment segment : segments) {
            maxTenureMonths = Math.max(maxTenureMonths, tenureMonths(segment.entry));
        }

        List<Segment> ordered = new ArrayList<>(segments);
        ordered.sort(Comparator.comparing((Segment s) -> s.timeUnknown)
                .thenComparing(s -> s.entry.start != null ? s.entry.start : YearMonth.of(9999, 12)));

        String title = "履历时间轴（共 " + segments.size() + " 段";
        if (soloEntry != null) title += "｜只看：" + entryPeriodText(soloEntry);
        title += "｜叠加：" + overlayMode.getLabel()
                + "，任期内 " + visibleInRange + " 笔";
        if (foldedTotal > 0) title += "（仅高/极高，已折叠中/低 " + foldedTotal + " 笔）";
        if (foldedOutOfRange > 0) title += "，区间外另有中/低 " + foldedOutOfRange + " 笔已折叠";
        if (!visibleOutOfRange.isEmpty()) title += "，区间外 " + visibleOutOfRange.size() + " 笔";
        title += "）";

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(UIComponents.sectionHeader(title), BorderLayout.CENTER);
        if (soloEntry != null) {
            JButton reset = UIComponents.textButton("显示全部任期");
            reset.setFont(UIConstants.CAPTION_FONT);
            reset.setToolTipText("退出聚焦，恢复全部任期");
            reset.addActionListener(e -> {
                soloEntry = null;
                scrollToTopOnNextPaint = true;
                render();
            });
            JPanel resetWrap = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
            resetWrap.setOpaque(false);
            resetWrap.add(reset);
            header.add(resetWrap, BorderLayout.EAST);
        }
        card.add(header, BorderLayout.NORTH);

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setOpaque(false);

        if (segments.isEmpty()) {
            JLabel none = new JLabel("暂无履历数据：人事档案中没有可展示的履历条目，请重新上传人事档案表或在「编辑档案」中补充");
            none.setFont(UIConstants.SMALL_FONT);
            none.setForeground(UIConstants.TEXT_SECONDARY);
            body.add(none);
        } else {
            Segment previous = null;
            for (Segment segment : ordered) {
                if (soloEntry != null && segment.entry != soloEntry) continue;
                if (soloEntry == null && previous != null && !segment.timeUnknown) {
                    long gap = gapMonths(previous.entry, segment.entry);
                    if (gap > 0) body.add(buildGapNode(gap));
                }
                body.add(buildTimelineNode(segment, visibleItems.get(segment.entry),
                        foldedCounts.getOrDefault(segment.entry, 0),
                        risks.get(segment.entry), watchHits.get(segment.entry), soloEntry != null));
                if (!segment.timeUnknown) previous = segment;
            }
        }
        // 未落入任何任期的明细单独成段，避免"任期内 0 笔"造成误判
        if (soloEntry == null && (!overlay.outOfRange.isEmpty() || foldedOutOfRange > 0)) {
            Segment outOfRangeSegment = new Segment(null, tenureProfile.getOutOfRangeRecords(),
                    tenureProfile.getOutOfRangeStats(), false);
            body.add(buildOutOfRangeNode(visibleOutOfRange, foldedOutOfRange, outOfRangeSegment));
        }
        // 缺少交易时间的本人流水无法归入任何任期，明确提示，避免统计口径被误读
        int timeMissing = tenureProfile.getTimeMissingCount();
        if (timeMissing > 0) {
            JLabel timeNote = new JLabel("另有 " + timeMissing + " 笔本人流水缺少交易时间，未纳入任期与区间外统计");
            timeNote.setFont(UIConstants.CAPTION_FONT);
            timeNote.setForeground(UIConstants.TEXT_PLACEHOLDER);
            timeNote.setAlignmentX(Component.LEFT_ALIGNMENT);
            timeNote.setBorder(new EmptyBorder(6, 0, 0, 0));
            body.add(timeNote);
        }
        card.add(body, BorderLayout.CENTER);
        return card;
    }

    private JComponent buildTimelineNode(Segment segment, List<OverlayItem> items, int foldedCount,
                                         SegmentRisk risk, WatchlistHit watchHit, boolean solo) {
        ResumeEntry e = segment.entry;
        boolean expanded = solo || expandedEntries.contains(e);
        boolean hasHigh = false;
        for (OverlayItem item : items) {
            if (isHighRisk(item.riskLevel)) {
                hasHigh = true;
                break;
            }
        }

        JPanel node = new JPanel(new BorderLayout(0, 0));
        node.setOpaque(solo);
        node.setBackground(solo ? UIConstants.FOCUS_BG : UIConstants.CARD_BG);
        node.setAlignmentX(Component.LEFT_ALIGNMENT);
        node.setBorder(new EmptyBorder(4, 0, 4, 0));

        Color dotColor = riskDotColor(risk, items);
        node.add(buildRail(dotColor, false), BorderLayout.WEST);

        JPanel right = new JPanel();
        right.setLayout(new BoxLayout(right, BoxLayout.Y_AXIS));
        right.setOpaque(false);

        // 第一层：任期 + 时长条 + 聚焦按钮
        JPanel periodRow = new JPanel(new BorderLayout());
        periodRow.setOpaque(false);
        periodRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        periodRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));

        JPanel periodGroup = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        periodGroup.setOpaque(false);
        String period = e.periodText != null && !e.periodText.isEmpty() ? e.periodText : "（时间不详）";
        JLabel periodLabel = new JLabel(period);
        periodLabel.setFont(UIConstants.SMALL_FONT.deriveFont(Font.BOLD));
        periodLabel.setForeground(UIConstants.TEXT_SECONDARY);
        periodGroup.add(periodLabel);

        JComponent durationBar = buildDurationBar(e);
        if (durationBar != null) {
            periodGroup.add(Box.createHorizontalStrut(8));
            periodGroup.add(durationBar);
        }
        String duration = tenureDurationText(e);
        if (!duration.isEmpty()) {
            JLabel durationLabel = new JLabel(" " + duration);
            durationLabel.setFont(UIConstants.CAPTION_FONT);
            durationLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);
            periodGroup.add(durationLabel);
        }
        periodRow.add(periodGroup, BorderLayout.WEST);

        JButton focusBtn = UIComponents.textButton(solo ? "取消聚焦" : "只看本段");
        focusBtn.setFont(UIConstants.CAPTION_FONT);
        focusBtn.setBorder(new EmptyBorder(2, 8, 2, 8));
        focusBtn.setToolTipText(solo ? "退出聚焦，恢复全部任期" : "仅显示这一段履历");
        focusBtn.addActionListener(e1 -> {
            soloEntry = solo ? null : e;
            scrollToTopOnNextPaint = true;
            render();
        });
        JPanel focusWrap = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        focusWrap.setOpaque(false);
        focusWrap.add(focusBtn);
        periodRow.add(focusWrap, BorderLayout.EAST);
        right.add(periodRow);

        // 第二层：单位/职务 + 核心指标
        JLabel mainLabel = buildNodeTitleLabel(e);
        right.add(mainLabel);

        if (segment.timeUnknown) {
            JLabel unknown = pill("区间不详 · 未统计", UIConstants.RISK_MID_FG, UIConstants.RISK_MID_BG);
            unknown.setAlignmentX(Component.LEFT_ALIGNMENT);
            JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 2));
            row.setOpaque(false);
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            row.add(unknown);
            right.add(row);
        } else {
            right.add(buildStatsPanel(segment.stats, risk, segment));

            // 第三层：风险 / 关注 / 异常摘要 pill
            JPanel pills = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 3));
            pills.setOpaque(false);
            pills.setAlignmentX(Component.LEFT_ALIGNMENT);
            pills.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
            if (risk != null) {
                boolean hasMore = !items.isEmpty() || !segment.firstSeenCounterparties.isEmpty();
                pills.add(buildRiskPill(risk, hasMore, expanded, () -> toggleExpanded(e)));
            }
            if (watchHit != null && !watchHit.isEmpty()) pills.add(buildWatchPill(watchHit));
            // 异常模式的笔数与风险等级已由风险 pill 表达，同一信息不再重复成 pill
            boolean riskCoversOverlay = overlayMode == OverlayMode.ANOMALY
                    && risk != null && risk.anomalyCount > 0;
            if (!items.isEmpty() && !riskCoversOverlay) {
                pills.add(buildOverlayPill(items.size(), hasHigh));
            }
            right.add(pills);

            if (expanded) {
                if (!segment.firstSeenCounterparties.isEmpty()) {
                    right.add(buildFirstSeenLabel(segment.firstSeenCounterparties));
                }
                if (!items.isEmpty() || foldedCount > 0) {
                    String captionText = overlayBadgeText(items.size(), hasHigh);
                    if (foldedCount > 0) {
                        captionText += items.isEmpty()
                                ? "（中/低风险 " + foldedCount + " 笔已折叠，取消「仅看高/极高」可查看）"
                                : "（另有中/低风险 " + foldedCount + " 笔已折叠）";
                    }
                    JLabel caption = new JLabel(captionText);
                    caption.setFont(UIConstants.CAPTION_FONT);
                    caption.setForeground(UIConstants.TEXT_SECONDARY);
                    caption.setAlignmentX(Component.LEFT_ALIGNMENT);
                    caption.setBorder(new EmptyBorder(2, 0, 1, 0));
                    right.add(caption);
                    if (!items.isEmpty()) right.add(buildOverlayDetail(items));
                }
            }
        }

        node.add(right, BorderLayout.CENTER);
        return node;
    }

    private void toggleExpanded(ResumeEntry entry) {
        if (!expandedEntries.add(entry)) expandedEntries.remove(entry);
        render();
    }

    private JLabel buildNodeTitleLabel(ResumeEntry e) {
        StringBuilder main = new StringBuilder("<html>");
        if (!e.unit.isEmpty()) {
            main.append("<span style='font-weight:bold;color:" + Colors.toHex(UIConstants.TEXT_PRIMARY) + ";'>")
                    .append(escapeHtml(e.unit)).append("</span>");
        }
        if (!e.position.isEmpty()) {
            main.append("<span style='color:" + Colors.toHex(UIConstants.PRIMARY_COLOR) + ";'>　").append(escapeHtml(e.position)).append("</span>");
        }
        if (e.unit.isEmpty() && e.position.isEmpty() && !e.rawText.isEmpty()) {
            main.append("<span style='color:" + Colors.toHex(UIConstants.TEXT_PRIMARY) + ";'>").append(escapeHtml(e.rawText)).append("</span>");
        }
        main.append("</html>");
        JLabel label = new JLabel(main.toString());
        label.setFont(UIConstants.LABEL_FONT.deriveFont(Font.BOLD));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        label.setBorder(new EmptyBorder(1, 0, 3, 0));
        return label;
    }

    /** 任期时长条：按最长任期等比缩放，让履历长短一眼可见 */
    private JComponent buildDurationBar(ResumeEntry entry) {
        long months = tenureMonths(entry);
        if (months <= 0) return null;
        int width = 24 + (int) Math.round(96.0 * Math.min(1.0, months / (double) maxTenureMonths));
        JPanel bar = new JPanel();
        bar.setOpaque(true);
        bar.setBackground(UIConstants.PRIMARY_COLOR);
        bar.setPreferredSize(new Dimension(width, 6));
        bar.setMaximumSize(new Dimension(width, 6));
        bar.setToolTipText("任职 " + durationText(months));
        return bar;
    }

    /** 时间轴左侧主干线 + 节点圆点 */
    private JComponent buildRail(Color dotColor, boolean dashed) {
        JPanel rail = new JPanel() {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int x = 13;
                g2.setColor(UIConstants.BORDER_COLOR);
                if (dashed) {
                    g2.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER,
                            10f, new float[]{3f, 3f}, 0f));
                }
                g2.drawLine(x, dashed ? 0 : 14, x, getHeight());
                if (!dashed) {
                    g2.setStroke(new BasicStroke(2f));
                    g2.setColor(Color.WHITE);
                    g2.fillOval(8, 6, 11, 11);
                    g2.setColor(dotColor);
                    g2.fillOval(9, 7, 9, 9);
                } else {
                    g2.setColor(UIConstants.TEXT_DISABLED);
                    g2.drawOval(9, 6, 8, 8);
                }
                g2.dispose();
            }
        };
        rail.setOpaque(false);
        rail.setPreferredSize(new Dimension(34, 0));
        return rail;
    }

    /** 履历空档节点：虚线主干 + 空档月数 */
    private JComponent buildGapNode(long months) {
        JPanel node = new JPanel(new BorderLayout(0, 0));
        node.setOpaque(false);
        node.setAlignmentX(Component.LEFT_ALIGNMENT);
        node.add(buildRail(UIConstants.TEXT_DISABLED, true), BorderLayout.WEST);
        JLabel label = new JLabel("空档 " + durationText(months) + "　无任职记录");
        label.setFont(UIConstants.CAPTION_FONT);
        label.setForeground(UIConstants.TEXT_PLACEHOLDER);
        label.setBorder(new EmptyBorder(2, 0, 6, 0));
        node.add(label, BorderLayout.CENTER);
        return node;
    }

    private Color riskDotColor(SegmentRisk risk, List<OverlayItem> items) {
        if (items == null || items.isEmpty()) return UIConstants.PRIMARY_COLOR;
        if (risk != null && risk.anomalyCount > 0) return riskForeground(risk.level);
        return UIConstants.WARNING_COLOR;
    }

    /** 可点击风险 pill：点击展开/收起本段明细，右侧带箭头指示状态 */
    private JPanel buildRiskPill(SegmentRisk risk, boolean clickable, boolean expanded, Runnable onClick) {
        Color fg = riskForeground(risk.level);
        Color bg = riskBackground(risk.level);
        String shortLevel = risk.level != null ? risk.level.replace("风险", "") : "";
        String text = "风险 " + shortLevel
                + (risk.anomalyCount > 0
                    ? " · 异常 " + risk.anomalyCount + " 笔 · 高/极高 " + risk.highRiskCount + " 笔"
                    : " · 无异常");

        JPanel pill = new JPanel(new BorderLayout(6, 0));
        pill.setOpaque(true);
        pill.setBackground(bg);
        pill.setBorder(new EmptyBorder(3, 8, 3, 8));
        pill.setAlignmentX(Component.LEFT_ALIGNMENT);
        pill.setCursor(clickable ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());

        JLabel label = new JLabel(text);
        label.setFont(UIConstants.CAPTION_FONT.deriveFont(Font.BOLD));
        label.setForeground(fg);
        pill.add(label, BorderLayout.WEST);

        if (clickable) {
            JLabel arrow = new JLabel(expanded ? "▲" : "▼");
            arrow.setFont(UIConstants.CAPTION_FONT.deriveFont(Font.BOLD));
            arrow.setForeground(fg);
            pill.add(arrow, BorderLayout.EAST);
            pill.setToolTipText(expanded ? "点击收起本段明细" : "点击展开本段明细");
            pill.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override public void mouseClicked(java.awt.event.MouseEvent e) { onClick.run(); }
                @Override public void mouseEntered(java.awt.event.MouseEvent e) { pill.setBackground(bg.darker()); repaint(); }
                @Override public void mouseExited(java.awt.event.MouseEvent e) { pill.setBackground(bg); repaint(); }
            });
        } else {
            pill.setToolTipText(String.format(Locale.ROOT, "异常密度 %.1f%%（异常笔数 / 任期流水笔数）",
                    risk.densityPercent));
        }
        return pill;
    }

    private JLabel buildWatchPill(WatchlistHit hit) {
        JLabel pill = pill("关注 " + hit.count + " 笔 · " + fmtWan(hit.amount),
                UIConstants.RISK_SEVERE_FG, UIConstants.RISK_SEVERE_BG);
        pill.setToolTipText("命中关注对象：" + String.join("、", hit.matchedNames));
        return pill;
    }

    private JLabel buildOverlayPill(int count, boolean hasHigh) {
        JLabel pill = pill(overlayPillText(count, hasHigh), hasHigh ? UIConstants.RISK_SEVERE_FG : UIConstants.RISK_HIGH_FG,
                hasHigh ? UIConstants.RISK_SEVERE_BG : UIConstants.RISK_HIGH_BG);
        pill.setToolTipText("当前叠加层：" + overlayMode.getLabel());
        return pill;
    }

    private String overlayPillText(int count, boolean hasHigh) {
        switch (overlayMode) {
            case LARGE:
                return "大额 " + count + " 笔";
            case COUNTERPARTY:
                return "往来 " + count + " 笔";
            case TRADE_TYPE:
                return "交易 " + count + " 笔";
            case ANOMALY:
            default:
                return "异常 " + count + " 笔" + (hasHigh ? " · 高风险" : "");
        }
    }

    private static boolean isHighRisk(String riskLevel) {
        return TenureAnalyzer.isHighRisk(riskLevel);
    }

    private static Color riskForeground(String level) {
        switch (TenureAnalyzer.riskWeight(level)) {
            case 4: return UIConstants.RISK_SEVERE_FG;
            case 3: return UIConstants.RISK_HIGH_FG;
            case 2: return UIConstants.RISK_MID_FG;
            default: return UIConstants.RISK_LOW_FG;
        }
    }

    private static Color riskBackground(String level) {
        switch (TenureAnalyzer.riskWeight(level)) {
            case 4: return UIConstants.RISK_SEVERE_BG;
            case 3: return UIConstants.RISK_HIGH_BG;
            case 2: return UIConstants.RISK_MID_BG;
            default: return UIConstants.RISK_LOW_BG;
        }
    }

    private static JLabel pill(String text, Color fg, Color bg) {
        JLabel label = new JLabel(text);
        label.setOpaque(true);
        label.setBackground(bg);
        label.setForeground(fg);
        label.setFont(UIConstants.CAPTION_FONT.deriveFont(Font.BOLD));
        label.setBorder(new EmptyBorder(3, 8, 3, 8));
        return label;
    }

    private static JLabel linkLabel(String text, Runnable action) {
        JLabel label = new JLabel(text);
        label.setFont(UIConstants.CAPTION_FONT);
        label.setForeground(UIConstants.PRIMARY_COLOR);
        label.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        label.setBorder(new EmptyBorder(3, 4, 3, 0));
        label.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                action.run();
            }
        });
        return label;
    }

    /** 任期内首次出现的对手方（默认展示前 5 个） */
    private JLabel buildFirstSeenLabel(List<String> counterparties) {
        int limit = Math.min(5, counterparties.size());
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < limit; i++) {
            if (i > 0) sb.append("、");
            sb.append(counterparties.get(i));
        }
        if (counterparties.size() > limit) {
            sb.append(" 等 ").append(counterparties.size()).append(" 个");
        }
        String full = "任期内首次出现对手方：" + sb;
        JLabel label = new JLabel(ellipsize(full, availableTextWidth()));
        label.setToolTipText(full);
        label.setFont(UIConstants.CAPTION_FONT);
        label.setForeground(UIConstants.TEXT_SECONDARY);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        label.setBorder(new EmptyBorder(0, 0, 3, 0));
        return label;
    }

    /** 文字可用宽度：视口宽度扣除时间轴轨道、卡片内边距与右侧余量 */
    private int availableTextWidth() {
        int viewportWidth = scrollPane != null ? scrollPane.getViewport().getWidth() : 0;
        return viewportWidth > 0 ? Math.max(240, viewportWidth - 110) : 720;
    }

    /** 超宽文本按实际字体宽度截断并加省略号，完整内容放在 tooltip */
    private String ellipsize(String text, int maxWidth) {
        FontMetrics metrics = getFontMetrics(UIConstants.CAPTION_FONT);
        if (metrics.stringWidth(text) <= maxWidth) return text;
        String suffix = "…";
        int end = text.length();
        while (end > 0 && metrics.stringWidth(text.substring(0, end) + suffix) > maxWidth) {
            end--;
        }
        return text.substring(0, end) + suffix;
    }

    /** 不属于任何履历任期的明细（入职前、离职后、区间空档等） */
    /** 区间外节点：与任期节点一致，支持 KPI 单击下钻与叠加明细展开 */
    private JComponent buildOutOfRangeNode(List<OverlayItem> items, int foldedCount, Segment segment) {
        JPanel node = new JPanel(new BorderLayout(0, 0));
        node.setOpaque(false);
        node.setAlignmentX(Component.LEFT_ALIGNMENT);
        node.setBorder(new EmptyBorder(4, 0, 8, 0));
        node.add(buildRail(UIConstants.TEXT_DISABLED, true), BorderLayout.WEST);

        JPanel right = new JPanel();
        right.setLayout(new BoxLayout(right, BoxLayout.Y_AXIS));
        right.setOpaque(false);

        JPanel titleRow = new JPanel(new BorderLayout());
        titleRow.setOpaque(false);
        titleRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        titleRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));

        JLabel periodLabel = new JLabel("不属于任何履历区间");
        periodLabel.setFont(UIConstants.SMALL_FONT.deriveFont(Font.BOLD));
        periodLabel.setForeground(UIConstants.TEXT_SECONDARY);
        titleRow.add(periodLabel, BorderLayout.WEST);
        right.add(titleRow);

        right.add(buildStatsPanel(segment.stats, null, segment));

        boolean hasHigh = false;
        for (OverlayItem item : items) {
            if (isHighRisk(item.riskLevel)) { hasHigh = true; break; }
        }
        boolean expandable = !items.isEmpty();

        JPanel pills = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 3));
        pills.setOpaque(false);
        pills.setAlignmentX(Component.LEFT_ALIGNMENT);
        pills.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
        Color fg = hasHigh ? UIConstants.RISK_SEVERE_FG : UIConstants.RISK_MID_FG;
        Color bg = hasHigh ? UIConstants.RISK_SEVERE_BG : UIConstants.RISK_MID_BG;
        JLabel infoPill = pill("区间外 " + items.size() + " 笔"
                + (hasHigh ? " · 高风险" : "")
                + (foldedCount > 0 ? " · 已折叠中/低 " + foldedCount + " 笔" : ""), fg, bg);
        if (expandable) {
            JLabel arrow = new JLabel(outOfRangeExpanded ? "▲" : "▼");
            arrow.setFont(UIConstants.CAPTION_FONT.deriveFont(Font.BOLD));
            arrow.setForeground(fg);
            infoPill.add(arrow, BorderLayout.EAST);
            infoPill.setToolTipText(outOfRangeExpanded ? "点击收起区间外明细" : "点击展开区间外明细");
            infoPill.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            infoPill.addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) {
                    outOfRangeExpanded = !outOfRangeExpanded;
                    render();
                }
                @Override public void mouseEntered(MouseEvent e) { infoPill.setBackground(bg.darker()); infoPill.repaint(); }
                @Override public void mouseExited(MouseEvent e) { infoPill.setBackground(bg); infoPill.repaint(); }
            });
        } else {
            infoPill.setToolTipText("该区间无当前叠加层明细");
        }
        pills.add(infoPill);
        right.add(pills);

        if (outOfRangeExpanded && expandable) {
            String captionText = overlayPillText(items.size(), hasHigh)
                    + (foldedCount > 0 ? "（另有中/低风险 " + foldedCount + " 笔已折叠）" : "");
            JLabel caption = new JLabel(captionText);
            caption.setFont(UIConstants.CAPTION_FONT);
            caption.setForeground(UIConstants.TEXT_SECONDARY);
            caption.setAlignmentX(Component.LEFT_ALIGNMENT);
            caption.setBorder(new EmptyBorder(2, 0, 1, 0));
            right.add(caption);
            right.add(buildOverlayDetail(items));
        }

        node.add(right, BorderLayout.CENTER);
        return node;
    }

    private String overlayBadgeText(int count, boolean hasHigh) {
        String keyword = overlayInput != null ? overlayInput.getText().trim() : "";
        switch (overlayMode) {
            case LARGE:
                return "本段 " + count + " 笔大额交易";
            case COUNTERPARTY:
                return "本段 " + count + " 笔与「" + (keyword.isEmpty() ? "指定对手方" : keyword) + "」往来";
            case TRADE_TYPE:
                return "本段 " + count + " 笔「" + (keyword.isEmpty() ? "指定交易类型" : keyword) + "」";
            case ANOMALY:
            default:
                if (highRiskOnly) {
                    return "本段 " + count + " 笔高/极高风险异常";
                }
                return "本段 " + count + " 笔异常交易" + (hasHigh ? "（含高风险）" : "");
        }
    }

    /** 任期画像 KPI 网格：净转入/净转出/工资收入/可疑对手方 + 存现/取现/大额净转入/高风险异常；单击任一指标可下钻到构成流水 */
    private JComponent buildStatsPanel(Stats stats, SegmentRisk risk, Segment segment) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);

        if (stats == null || stats.isEmpty()) {
            JLabel none = new JLabel("任期画像：任期内无本人流水");
            none.setFont(UIConstants.CAPTION_FONT);
            none.setForeground(UIConstants.TEXT_PLACEHOLDER);
            none.setAlignmentX(Component.LEFT_ALIGNMENT);
            panel.add(none);
            panel.setMaximumSize(new Dimension(Integer.MAX_VALUE, panel.getPreferredSize().height));
            return panel;
        }

        JPanel grid = new JPanel(new GridLayout(2, 4, 16, 4));
        grid.setOpaque(false);
        grid.setAlignmentX(Component.LEFT_ALIGNMENT);

        grid.add(buildKpi("净转入", fmtWan(stats.externalIncome), UIConstants.MONEY_IN_FG,
                segment == null ? null : () -> openKpiRecordsDialog("净转入", segment, KpiType.NET_INCOME)));
        grid.add(buildKpi("净转出", fmtWan(stats.externalExpense), UIConstants.MONEY_OUT_FG,
                segment == null ? null : () -> openKpiRecordsDialog("净转出", segment, KpiType.NET_EXPENSE)));
        grid.add(buildKpi("工资收入", fmtWan(stats.salaryIncome), UIConstants.SALARY_FG,
                segment == null ? null : () -> openKpiRecordsDialog("工资收入", segment, KpiType.SALARY)));
        grid.add(buildKpi("可疑对手方", stats.suspiciousCounterpartyCount + " 人", UIConstants.TEXT_PRIMARY,
                segment == null ? null : () -> openSuspiciousCounterpartyDialog(segment)));
        grid.add(buildKpi("存现", fmtWan(stats.cashIn), UIConstants.CASH_FG,
                segment == null ? null : () -> openKpiRecordsDialog("存现", segment, KpiType.CASH_IN)));
        grid.add(buildKpi("取现", fmtWan(stats.cashOut), UIConstants.CASH_FG,
                segment == null ? null : () -> openKpiRecordsDialog("取现", segment, KpiType.CASH_OUT)));
        Color largeNetColor = stats.largeNetInflow.signum() >= 0 ? UIConstants.MONEY_IN_FG : UIConstants.MONEY_OUT_FG;
        grid.add(buildKpi("大额净转入", fmtSignedWan(stats.largeNetInflow), largeNetColor,
                segment == null ? null : () -> openKpiRecordsDialog("大额净转入", segment, KpiType.LARGE_NET)));
        String riskText = risk == null ? "未检测" : risk.highRiskCount + " 笔";
        Color riskColor = risk == null ? UIConstants.TEXT_SECONDARY
                : (risk.highRiskCount > 0 ? UIConstants.RISK_SEVERE_FG : UIConstants.TEXT_PRIMARY);
        grid.add(buildKpi("高风险异常", riskText, riskColor,
                segment == null || risk == null || risk.highRiskCount <= 0 ? null : () -> openHighRiskDialog(segment)));
        panel.add(grid);

        BigDecimal net = stats.externalNetInflow();
        String netSign = net.signum() >= 0 ? "+" : "";
        String salaryPct = stats.externalIncome.compareTo(BigDecimal.ZERO) > 0
                ? String.format("（工资占 %.0f%%）",
                stats.salaryIncome.multiply(BigDecimal.valueOf(100))
                        .divide(stats.externalIncome, 0, java.math.RoundingMode.HALF_UP))
                : "";
        JLabel meta = new JLabel("流水 " + stats.recordCount + " 笔　·　外部净流入 " + netSign + fmtWan(net) + salaryPct);
        meta.setFont(UIConstants.CAPTION_FONT);
        meta.setForeground(UIConstants.TEXT_PLACEHOLDER);
        meta.setAlignmentX(Component.LEFT_ALIGNMENT);
        meta.setBorder(new EmptyBorder(4, 0, 2, 0));
        panel.add(meta);

        panel.setMaximumSize(new Dimension(Integer.MAX_VALUE, panel.getPreferredSize().height));
        return panel;
    }

    /** 单个 KPI：小号说明 + 等宽数字；onOpen 非空时整格可单击下钻 */
    private JComponent buildKpi(String caption, String value, Color color, Runnable onOpen) {
        JPanel cell = new JPanel();
        cell.setLayout(new BoxLayout(cell, BoxLayout.Y_AXIS));
        cell.setOpaque(false);
        cell.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel cap = new JLabel(caption);
        cap.setFont(UIConstants.CAPTION_FONT);
        cap.setForeground(UIConstants.TEXT_PLACEHOLDER);
        cap.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel val = new JLabel(value);
        val.setFont(NUM_FONT);
        val.setForeground(color);
        val.setAlignmentX(Component.LEFT_ALIGNMENT);

        if (onOpen != null) {
            String tip = "单击查看构成该指标的流水，弹窗内双击行可在汇总流水中定位";
            cell.setToolTipText(tip);
            cap.setToolTipText(tip);
            val.setToolTipText(tip);
            cell.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            cap.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            val.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            String plainValue = value;
            MouseAdapter handler = new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) {
                    val.setText("<html><u>" + escapeHtml(plainValue) + "</u></html>");
                }
                @Override public void mouseExited(MouseEvent e) {
                    val.setText(plainValue);
                }
                @Override public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() >= 1 && SwingUtilities.isLeftMouseButton(e)) onOpen.run();
                }
            };
            // 子组件会截获鼠标事件，三处都挂同一 handler，保证点击数字或标题都生效
            cell.addMouseListener(handler);
            cap.addMouseListener(handler);
            val.addMouseListener(handler);
        }

        cell.add(cap);
        cell.add(val);
        return cell;
    }

    /** 任期月数（含首尾月；"至今"按当前月份计算） */
    private static long tenureMonths(ResumeEntry entry) {
        if (entry == null || entry.start == null) return 0;
        YearMonth end = entry.end != null ? entry.end : YearMonth.now();
        if (end.isBefore(entry.start)) return 0;
        return ChronoUnit.MONTHS.between(entry.start, end) + 1;
    }

    /** 两段任期之间的空档月数（上一段结束到下一段开始） */
    private static long gapMonths(ResumeEntry previous, ResumeEntry current) {
        if (previous == null || current == null) return 0;
        if (previous.end == null || current.start == null) return 0;
        return Math.max(0, ChronoUnit.MONTHS.between(previous.end, current.start));
    }

    /** 月数 → "X 年 Y 个月" */
    private static String durationText(long months) {
        if (months <= 0) return "";
        long years = months / 12;
        long rest = months % 12;
        StringBuilder sb = new StringBuilder();
        if (years > 0) sb.append(years).append(" 年");
        if (rest > 0) sb.append(rest).append(" 个月");
        return sb.toString();
    }

    private static String tenureDurationText(ResumeEntry entry) {
        long months = tenureMonths(entry);
        if (months <= 0) return "";
        return durationText(months) + (entry.ongoing ? "（至今）" : "");
    }

    private static String fmtWan(BigDecimal value) {
        BigDecimal v = value != null ? value : BigDecimal.ZERO;
        BigDecimal wan = v.divide(new BigDecimal("10000"), 2, RoundingMode.HALF_UP);
        return WAN_FMT.format(wan) + " 万";
    }

    private static String fmtSignedWan(BigDecimal value) {
        if (value == null || value.signum() == 0) return "0.00 万";
        return (value.signum() > 0 ? "+" : "-") + fmtWan(value.abs());
    }

    /** 叠加明细：每条独立可双击，内联最多 8 条，其余进入"查看全部"弹窗 */
    private JComponent buildOverlayDetail(List<OverlayItem> items) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);

        int shown = 0;
        for (OverlayItem item : items) {
            if (shown >= 8) break;
            panel.add(buildOverlayItemLabel(item, shown));
            shown++;
        }

        int hidden = Math.max(0, items.size() - shown);
        String allText = hidden > 0
                ? "另有 " + hidden + " 笔 · 查看全部（" + items.size() + " 笔）"
                : "查看全部（" + items.size() + " 笔）";
        JLabel all = linkLabel(allText, () -> openOverlayDialog(items));
        all.setToolTipText("打开全部明细，支持关键词、方向、异常类型与风险筛选");
        all.setBorder(new EmptyBorder(3, 4, 1, 0));

        // 固定 26px 行高：避免被 BoxLayout 压成 1px，出现"最下面一行看不清"的问题
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        footer.setOpaque(false);
        footer.setAlignmentX(Component.LEFT_ALIGNMENT);
        footer.setPreferredSize(new Dimension(10, 26));
        footer.setMinimumSize(new Dimension(10, 26));
        footer.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
        footer.add(all);
        panel.add(footer);
        return panel;
    }

    /** 叠加层"查看全部"弹窗：关键词 / 方向 / 异常类型 / 风险筛选，双击穿透 */
    // ==================== KPI 下钻 ====================

    /** KPI 下钻：列出构成该指标的流水，双击任意行在汇总流水中定位 */
    private void openKpiRecordsDialog(String caption, Segment segment, KpiType type) {
        if (tenureProfile == null || segment == null) return;
        List<TransactionRecord> records = TenureAnalyzer.kpiRecords(tenureProfile, segment, type);
        if (records.isEmpty()) {
            JOptionPane.showMessageDialog(this, caption + " 没有可下钻的流水。",
                    "无构成流水", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String scope = segment.entry != null ? entryPeriodText(segment.entry) : "区间外流水";
        openRecordsDialog(caption + " · " + scope, records);
    }

    /** 可疑对手方名单：双击某个对手方，查看其在本任期内的逐笔流水 */
    private void openSuspiciousCounterpartyDialog(Segment segment) {
        if (tenureProfile == null || segment == null) return;
        List<TenureAnalyzer.CounterpartySummary> summaries =
                TenureAnalyzer.suspiciousCounterparties(tenureProfile, segment);
        if (summaries.isEmpty()) {
            JOptionPane.showMessageDialog(this, "本任期没有可疑对手方。",
                    "无疑似往来", JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        final JDialog[] dialogHolder = new JDialog[1];

        JPanel north = new JPanel(new BorderLayout());
        north.setBackground(UIConstants.PAGE_BG);
        north.setBorder(new EmptyBorder(12, 14, 4, 14));
        north.add(UIComponents.sectionHeader("可疑对手方（" + summaries.size() + " 人）"), BorderLayout.WEST);
        JLabel hint = new JLabel("双击某个对手方可查看其逐笔流水");
        hint.setFont(UIConstants.CAPTION_FONT);
        hint.setForeground(UIConstants.TEXT_PLACEHOLDER);
        north.add(hint, BorderLayout.EAST);

        String[] columns = {"对手方", "笔数", "转入", "转出"};
        Object[][] data = new Object[summaries.size()][columns.length];
        for (int i = 0; i < summaries.size(); i++) {
            TenureAnalyzer.CounterpartySummary s = summaries.get(i);
            data[i][0] = s.name;
            data[i][1] = s.count;
            data[i][2] = s.inAmount.signum() > 0 ? AMOUNT_FMT.format(s.inAmount) : "-";
            data[i][3] = s.outAmount.signum() > 0 ? AMOUNT_FMT.format(s.outAmount) : "-";
        }
        javax.swing.table.DefaultTableModel model = new javax.swing.table.DefaultTableModel(data, columns) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable table = new JTable(model);
        table.setAutoCreateRowSorter(false);
        UIComponents.styleTable(table);
        table.setRowHeight(UIConstants.TABLE_ROW_HEIGHT);
        int[] widths = {280, 70, 130, 130};
        for (int i = 0; i < widths.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }
        table.getColumnModel().getColumn(1).setCellRenderer(new UIComponents.ZebraCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                           boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
                setHorizontalAlignment(SwingConstants.CENTER);
                return this;
            }
        });
        table.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(e)) return;
                int row = table.rowAtPoint(e.getPoint());
                if (row < 0 || row >= summaries.size()) return;
                TenureAnalyzer.CounterpartySummary s = summaries.get(row);
                if (filterByCounterpartyCallback != null) {
                    java.time.YearMonth sm = segment.entry != null ? segment.entry.start : null;
                    java.time.YearMonth em = segment.entry != null ? segment.entry.end : null;
                    // 非模态：自动隐藏在 owner 后面，关汇总流水后还能回来继续选
                    dialogHolder[0].setVisible(false);
                    SwingUtilities.invokeLater(() ->
                            filterByCounterpartyCallback.accept(currentTargetPerson, s.name, sm, em));
                } else {
                    openRecordsDialog("可疑对手方 · " + s.name, s.records);
                }
            }
        });

        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBackground(UIConstants.PAGE_BG);
        root.add(north, BorderLayout.NORTH);
        root.add(wrapTableCard(table), BorderLayout.CENTER);
        root.add(buildDialogBottom("共 " + summaries.size() + " 人", () -> dialogHolder[0].dispose()), BorderLayout.SOUTH);

        // 统一弹窗风格：MODELESS 详情 + 中尺寸桶
        dialogHolder[0] = DialogStyle.detail(this, "可疑对手方 · " + summaries.size() + " 人")
                .customSize(560, 840, 400, 620)
                .content(root)
                .open();
    }

    /** 高风险异常 KPI：复用叠加层明细弹窗（仅高/极高；区间外取 outOfRange） */
    private void openHighRiskDialog(Segment segment) {
        if (tenureProfile == null || segment == null) return;
        OverlayResult result = tenureAnalyzer.overlay(
                tenureProfile, OverlayMode.ANOMALY, "", currentAnomalies, true);
        List<OverlayItem> items = segment.entry != null
                ? result.segment(segment.entry) : result.outOfRange;
        if (items.isEmpty()) {
            JOptionPane.showMessageDialog(this, "本任期没有高风险异常流水。",
                    "无高风险异常", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        openOverlayDialog(items);
    }

    /** 流水清单弹窗：时间 / 对手方 / 方向 / 金额 / 摘要，双击行穿透到汇总流水 */
    private void openRecordsDialog(String title, List<TransactionRecord> records) {
        if (records == null || records.isEmpty()) {
            JOptionPane.showMessageDialog(this, "该指标下没有可定位的流水。",
                    "无构成流水", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        List<TransactionRecord> rows = new ArrayList<>(records);
        rows.sort((a, b) -> {
            if (a.time == null) return b.time == null ? 0 : 1;
            if (b.time == null) return -1;
            return b.time.compareTo(a.time);
        });

        final JDialog[] dialogHolder = new JDialog[1];

        JPanel north = new JPanel(new BorderLayout());
        north.setBackground(UIConstants.PAGE_BG);
        north.setBorder(new EmptyBorder(12, 14, 4, 14));
        north.add(UIComponents.sectionHeader(title + "（共 " + rows.size() + " 笔）"), BorderLayout.WEST);
        JLabel hint = new JLabel("双击任意行可在汇总流水中定位");
        hint.setFont(UIConstants.CAPTION_FONT);
        hint.setForeground(UIConstants.TEXT_PLACEHOLDER);
        north.add(hint, BorderLayout.EAST);

        String[] columns = {"时间", "对手方", "方向", "金额(元)", "摘要"};
        Object[][] data = new Object[rows.size()][columns.length];
        BigDecimal inTotal = BigDecimal.ZERO;
        BigDecimal outTotal = BigDecimal.ZERO;
        int inCount = 0;
        int outCount = 0;
        for (int i = 0; i < rows.size(); i++) {
            TransactionRecord t = rows.get(i);
            BigDecimal amount = t.amount != null ? t.amount.abs() : BigDecimal.ZERO;
            boolean inflow = TransactionClassifier.isInflow(t);
            boolean outflow = TransactionClassifier.isOutflow(t);
            if (inflow) {
                inTotal = inTotal.add(amount);
                inCount++;
            } else if (outflow) {
                outTotal = outTotal.add(amount);
                outCount++;
            }
            data[i][0] = t.time != null ? t.time.format(TIME_FMT) : "时间未知";
            data[i][1] = t.counterparty != null ? t.counterparty : "";
            data[i][2] = inflow ? "进" : (outflow ? "出" : (t.debitCredit != null ? t.debitCredit : ""));
            data[i][3] = amount.signum() > 0 ? AMOUNT_FMT.format(amount) : "";
            data[i][4] = t.summaryClean != null && !t.summaryClean.isEmpty()
                    ? t.summaryClean : (t.summary != null ? t.summary : "");
        }
        javax.swing.table.DefaultTableModel model = new javax.swing.table.DefaultTableModel(data, columns) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable table = new JTable(model);
        table.setAutoCreateRowSorter(false);
        UIComponents.styleTable(table);
        table.setRowHeight(UIConstants.TABLE_ROW_HEIGHT);
        int[] widths = {150, 200, 50, 120, 260};
        for (int i = 0; i < widths.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }
        // 方向：进=绿、出=红；金额跟随方向着色
        table.getColumnModel().getColumn(2).setCellRenderer(new UIComponents.ZebraCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                           boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
                setHorizontalAlignment(SwingConstants.CENTER);
                if (!isSelected) {
                    String dc = value == null ? "" : value.toString();
                    setForeground("进".equals(dc) ? UIConstants.MONEY_IN_FG
                            : ("出".equals(dc) ? UIConstants.MONEY_OUT_FG : UIConstants.TEXT_PLACEHOLDER));
                }
                return this;
            }
        });
        table.getColumnModel().getColumn(3).setCellRenderer(new UIComponents.ZebraCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                           boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
                setHorizontalAlignment(SwingConstants.RIGHT);
                if (!isSelected) {
                    String dc = String.valueOf(t.getModel().getValueAt(row, 2));
                    setForeground("进".equals(dc) ? UIConstants.MONEY_IN_FG : UIConstants.MONEY_OUT_FG);
                }
                return this;
            }
        });
        boolean canPenetrate = penetrateCallback != null;
        table.setCursor(canPenetrate ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                : Cursor.getDefaultCursor());
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(e) || !canPenetrate) return;
                int row = table.rowAtPoint(e.getPoint());
                if (row < 0 || row >= rows.size()) return;
                List<String> original = rows.get(row).originalRow;
                if (original == null || original.isEmpty()) {
                    JOptionPane.showMessageDialog(dialogHolder[0], "该条无原始行，无法定位到汇总流水。",
                            "无法定位", JOptionPane.WARNING_MESSAGE);
                    return;
                }
                // 模态弹窗阻塞其他窗口获得焦点，必须先 dispose 再延迟穿透
                dialogHolder[0].dispose();
                SwingUtilities.invokeLater(() -> penetrateCallback.accept(original));
            }
        });

        BigDecimal net = inTotal.subtract(outTotal);
        String summaryText = "进 " + inCount + " 笔 ¥" + AMOUNT_FMT.format(inTotal)
                + "　·　出 " + outCount + " 笔 ¥" + AMOUNT_FMT.format(outTotal)
                + "　·　净额 " + (net.signum() >= 0 ? "+" : "-") + "¥" + AMOUNT_FMT.format(net.abs());

        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBackground(UIConstants.PAGE_BG);
        root.add(north, BorderLayout.NORTH);
        root.add(wrapTableCard(table), BorderLayout.CENTER);
        root.add(buildDialogBottom(summaryText, () -> dialogHolder[0].dispose()), BorderLayout.SOUTH);

        // 统一弹窗风格：APPLICATION_MODAL 表单 + 中尺寸桶
        // 注意：模态弹窗的 open() 会阻塞到关闭才返回，必须先 build→赋值→setVisible，否则双击穿透和底部关闭回调拿到 null
        dialogHolder[0] = DialogStyle.form(this, title + "（" + rows.size() + " 笔）")
                .customSize(600, 860, 440, 640)
                .content(root)
                .build();
        dialogHolder[0].setVisible(true);
    }

    /** 弹窗表格卡片：圆角边框 + 统一滚轮步长 */
    private JComponent wrapTableCard(JTable table) {
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(UIConstants.CARD_BG);
        scroll.getVerticalScrollBar().setUnitIncrement(16);

        JPanel card = new JPanel(new BorderLayout());
        card.setBackground(UIConstants.CARD_BG);
        card.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_LG),
                new EmptyBorder(6, 8, 6, 8)));
        card.add(scroll, BorderLayout.CENTER);

        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setBackground(UIConstants.PAGE_BG);
        wrap.setBorder(new EmptyBorder(0, 14, 0, 14));
        wrap.add(card, BorderLayout.CENTER);
        return wrap;
    }

    /** 弹窗底部：左侧统计、右侧关闭 */
    private JComponent buildDialogBottom(String summaryText, Runnable closeAction) {
        JLabel summary = new JLabel(summaryText);
        summary.setFont(UIConstants.CAPTION_FONT.deriveFont(Font.BOLD));
        summary.setForeground(UIConstants.TEXT_SECONDARY);

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setBackground(UIConstants.PAGE_BG);
        bottom.setBorder(new EmptyBorder(8, 14, 12, 14));
        bottom.add(summary, BorderLayout.WEST);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton close = UIComponents.secondaryButton("关闭");
        close.addActionListener(e -> closeAction.run());
        buttons.add(close);
        bottom.add(buttons, BorderLayout.EAST);
        return bottom;
    }

    private void openOverlayDialog(List<OverlayItem> items) {
        if (items == null || items.isEmpty()) return;

        // dialog 引用在 lambda 中捕获（DialogStyle 返回后赋值）
        final JDialog[] dialogHolder = new JDialog[1];

        // ==================== 顶部：标题 + 筛选卡片 ====================
        JPanel north = new JPanel();
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        north.setBackground(UIConstants.PAGE_BG);
        north.setBorder(new EmptyBorder(12, 14, 8, 14));

        JPanel titleRow = new JPanel(new BorderLayout());
        titleRow.setOpaque(false);
        titleRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        titleRow.add(UIComponents.sectionHeader("叠加明细（共 " + items.size() + " 笔）"), BorderLayout.WEST);

        JLabel hint = new JLabel("双击任意行可在汇总流水中定位");
        hint.setFont(UIConstants.CAPTION_FONT);
        hint.setForeground(UIConstants.TEXT_PLACEHOLDER);
        titleRow.add(hint, BorderLayout.EAST);
        titleRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, titleRow.getPreferredSize().height));
        north.add(titleRow);
        north.add(Box.createVerticalStrut(8));

        JComboBox<String> sortCombo = new JComboBox<>(new String[]{"时间倒序", "金额从大到小", "金额从小到大"});
        JComboBox<String> directionCombo = new JComboBox<>(new String[]{"全部", "进", "出"});
        JTextField keywordField = new JTextField(10);
        keywordField.setToolTipText("匹配交易对手或标签（如“拆分”“现金”“大额”），输入即时筛选");

        // 类型 / 风险选项从当前明细动态提取，避免不同叠加模式下出现无意义的空选项
        Set<String> typeSet = new LinkedHashSet<>();
        Set<String> riskSet = new LinkedHashSet<>();
        for (OverlayItem item : items) {
            String badge = item.badge != null ? item.badge.trim() : "";
            if (!badge.isEmpty()) {
                for (String part : badge.split("·")) {
                    String value = part.trim();
                    if (value.isEmpty() || "异常".equals(value)) continue;
                    if (item.riskLevel != null && value.equals(item.riskLevel.trim())) continue;
                    typeSet.add(value);
                }
            }
            if (item.riskLevel != null && !item.riskLevel.trim().isEmpty()) {
                riskSet.add(item.riskLevel.trim());
            }
        }
        List<String> typeOptions = new ArrayList<>();
        typeOptions.add("全部");
        typeOptions.addAll(typeSet);
        List<String> riskOptions = new ArrayList<>(riskSet);
        riskOptions.sort(Comparator.comparingInt(TenureAnalyzer::riskWeight).reversed());
        riskOptions.add(0, "全部");

        JComboBox<String> typeCombo = new JComboBox<>(typeOptions.toArray(new String[0]));
        JComboBox<String> riskCombo = new JComboBox<>(riskOptions.toArray(new String[0]));
        String typeLabelText = overlayMode == OverlayMode.ANOMALY ? "异常类型" : "类型";
        boolean showType = typeSet.size() > 1;
        boolean showRisk = riskSet.size() > 0;

        styleFilterControl(sortCombo, 112);
        styleFilterControl(directionCombo, 76);
        styleFilterControl(typeCombo, 120);
        styleFilterControl(riskCombo, 86);
        styleFilterControl(keywordField, 150);

        JPanel filterRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
        filterRow.setOpaque(false);
        filterRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        filterRow.add(formLabel("关键词"));
        filterRow.add(keywordField);
        filterRow.add(formLabel("方向"));
        filterRow.add(directionCombo);
        if (showType) {
            filterRow.add(formLabel(typeLabelText));
            filterRow.add(typeCombo);
        }
        if (showRisk) {
            filterRow.add(formLabel("风险"));
            filterRow.add(riskCombo);
        }
        filterRow.add(formLabel("排序"));
        filterRow.add(sortCombo);
        JButton resetBtn = UIComponents.textButton("重置");
        filterRow.add(resetBtn);

        JPanel filterCard = UIComponents.card();
        filterCard.setLayout(new BorderLayout());
        filterCard.setAlignmentX(Component.LEFT_ALIGNMENT);
        filterCard.add(filterRow, BorderLayout.CENTER);
        filterCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, filterCard.getPreferredSize().height));
        north.add(filterCard);

        // ==================== 中部：表格卡片 ====================
        String[] columns = {"时间", "金额(元)", "方向", "对方", "标签", "风险", "现金"};
        javax.swing.table.DefaultTableModel model = new javax.swing.table.DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable table = new JTable(model);
        table.setAutoCreateRowSorter(false);
        UIComponents.styleTable(table);
        table.setRowHeight(UIConstants.TABLE_ROW_HEIGHT);
        int[] widths = {142, 112, 56, 180, 140, 92, 56};
        for (int i = 0; i < widths.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }

        final List<OverlayItem> filtered = new ArrayList<>();

        // 金额：右对齐 + 万元千分位以外的原始金额 + 进绿出红
        table.getColumnModel().getColumn(1).setCellRenderer(new UIComponents.ZebraCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                           boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
                setHorizontalAlignment(SwingConstants.RIGHT);
                setFont(UIConstants.TABLE_BOLD_FONT);
                setBorder(new EmptyBorder(0, 12, 0, 16));
                if (!isSelected && row >= 0 && row < filtered.size()) {
                    setForeground(directionColor(filtered.get(row).debitCredit));
                }
                return this;
            }
        });
        // 方向：进绿出红
        table.getColumnModel().getColumn(2).setCellRenderer(new UIComponents.ZebraCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                           boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
                setHorizontalAlignment(SwingConstants.CENTER);
                setFont(UIConstants.TABLE_BOLD_FONT);
                if (!isSelected && row >= 0 && row < filtered.size()) {
                    setForeground(directionColor(filtered.get(row).debitCredit));
                }
                return this;
            }
        });
        // 风险：按等级着色
        table.getColumnModel().getColumn(5).setCellRenderer(new UIComponents.ZebraCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                           boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
                setHorizontalAlignment(SwingConstants.CENTER);
                String level = value == null ? "" : value.toString();
                if (!isSelected) {
                    setForeground(level.isEmpty() ? UIConstants.TEXT_PLACEHOLDER : riskForeground(level));
                }
                return this;
            }
        });
        // 现金：紫色标记
        table.getColumnModel().getColumn(6).setCellRenderer(new UIComponents.ZebraCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                           boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
                setHorizontalAlignment(SwingConstants.CENTER);
                if (!isSelected) {
                    setForeground("是".equals(value) ? UIConstants.CASH_FG : UIConstants.TEXT_PLACEHOLDER);
                }
                return this;
            }
        });

        JScrollPane tableScroll = new JScrollPane(table);
        tableScroll.setBorder(null);
        tableScroll.getViewport().setBackground(UIConstants.CARD_BG);
        tableScroll.getVerticalScrollBar().setUnitIncrement(16);

        JPanel tableCard = new JPanel(new BorderLayout());
        tableCard.setBackground(UIConstants.CARD_BG);
        tableCard.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_LG),
                new EmptyBorder(6, 8, 6, 8)));
        tableCard.add(tableScroll, BorderLayout.CENTER);

        JPanel center = new JPanel(new BorderLayout());
        center.setBackground(UIConstants.PAGE_BG);
        center.setBorder(new EmptyBorder(0, 14, 0, 14));
        center.add(tableCard, BorderLayout.CENTER);

        // ==================== 底部：汇总 + 关闭 ====================
        JLabel summary = new JLabel();
        summary.setFont(UIConstants.CAPTION_FONT.deriveFont(Font.BOLD));
        summary.setForeground(UIConstants.TEXT_SECONDARY);

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setBackground(UIConstants.PAGE_BG);
        bottom.setBorder(new EmptyBorder(8, 14, 12, 14));
        bottom.add(summary, BorderLayout.WEST);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton close = UIComponents.secondaryButton("关闭");
        close.addActionListener(e -> dialogHolder[0].dispose());
        buttons.add(close);
        bottom.add(buttons, BorderLayout.EAST);

        Runnable rebuild = () -> {
            String keyword = keywordField.getText().trim().toLowerCase(Locale.ROOT);
            int directionIndex = directionCombo.getSelectedIndex();
            String selectedType = typeCombo.getSelectedIndex() > 0
                    ? String.valueOf(typeCombo.getSelectedItem()) : "";
            String selectedRisk = showRisk && riskCombo.getSelectedIndex() > 0
                    ? String.valueOf(riskCombo.getSelectedItem()) : "";

            filtered.clear();
            for (OverlayItem item : items) {
                if (directionIndex == 1 && !containsDirection(item, "进")) continue;
                if (directionIndex == 2 && !containsDirection(item, "出")) continue;
                if (!selectedType.isEmpty()
                        && (item.badge == null || !item.badge.contains(selectedType))) continue;
                if (!selectedRisk.isEmpty()
                        && (item.riskLevel == null || !item.riskLevel.trim().equals(selectedRisk))) continue;
                if (!keyword.isEmpty()) {
                    String counterparty = item.counterparty != null
                            ? item.counterparty.toLowerCase(Locale.ROOT) : "";
                    String badge = item.badge != null ? item.badge.toLowerCase(Locale.ROOT) : "";
                    if (!counterparty.contains(keyword) && !badge.contains(keyword)) continue;
                }
                filtered.add(item);
            }

            int sortIndex = sortCombo.getSelectedIndex();
            if (sortIndex == 1) {
                filtered.sort((a, b) -> nullSafeAmount(b).compareTo(nullSafeAmount(a)));
            } else if (sortIndex == 2) {
                filtered.sort((a, b) -> nullSafeAmount(a).compareTo(nullSafeAmount(b)));
            } else {
                filtered.sort((a, b) -> {
                    if (a.time == null) return b.time == null ? 0 : 1;
                    if (b.time == null) return -1;
                    return b.time.compareTo(a.time);
                });
            }

            TimingLogger.start("resume.overlay.prepare");
            List<Object[]> rows = new ArrayList<>(filtered.size());
            BigDecimal total = BigDecimal.ZERO;
            int cashCount = 0;
            for (OverlayItem item : filtered) {
                total = total.add(nullSafeAmount(item));
                if (item.cash) cashCount++;
                rows.add(new Object[]{
                        item.time != null ? item.time.format(TIME_FMT) : "",
                        item.amount != null ? AMOUNT_FMT.format(item.amount) : "",
                        item.debitCredit != null ? item.debitCredit : "",
                        item.counterparty != null ? item.counterparty : "",
                        item.badge != null ? item.badge : "",
                        item.riskLevel != null ? item.riskLevel : "",
                        item.cash ? "是" : "否"
                });
            }
            TimingLogger.stop("resume.overlay.prepare");

            // 循环里夹带的汇总文案抽成灌入前的独立副作用，数值口径不变
            summary.setText("共 " + filtered.size() + " 笔　·　合计 " + AMOUNT_FMT.format(total)
                    + " 元　·　现金 " + cashCount + " 笔");

            TimingLogger.start("resume.overlay.fill");
            TableFiller.fill(model, rows, () -> {
                TimingLogger.stop("resume.overlay.fill");
                // 首次绘制近似打点：紧随其后的 EDT 任务通常已过一轮重绘
                TimingLogger.start("resume.overlay.firstPaint");
                SwingUtilities.invokeLater(() -> TimingLogger.stop("resume.overlay.firstPaint"));
            });
        };

        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    int row = table.getSelectedRow();
                    if (row >= 0 && row < filtered.size() && penetrateCallback != null) {
                        OverlayItem item = filtered.get(row);
                        if (item.hasOriginalRow()) {
                            // 先关闭模态弹窗，否则汇总流水被弹窗挡住/无法获得焦点
                            dialogHolder[0].dispose();
                            SwingUtilities.invokeLater(() -> penetrateCallback.accept(item.originalRow));
                        }
                    }
                }
            }
        });

        resetBtn.addActionListener(e -> {
            sortCombo.setSelectedIndex(0);
            directionCombo.setSelectedIndex(0);
            typeCombo.setSelectedIndex(0);
            if (showRisk) riskCombo.setSelectedIndex(0);
            keywordField.setText("");
            rebuild.run();
        });
        sortCombo.addActionListener(e -> rebuild.run());
        directionCombo.addActionListener(e -> rebuild.run());
        typeCombo.addActionListener(e -> rebuild.run());
        if (showRisk) riskCombo.addActionListener(e -> rebuild.run());
        keywordField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                rebuild.run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                rebuild.run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                rebuild.run();
            }
        });

        rebuild.run();

        // 统一弹窗风格：APPLICATION_MODAL 表单 + 大尺寸桶（820~960 宽 / 480~680 高）
        JPanel root = new JPanel(new BorderLayout(0, 0));
        root.setBackground(UIConstants.PAGE_BG);
        root.add(north, BorderLayout.NORTH);
        root.add(center, BorderLayout.CENTER);
        root.add(bottom, BorderLayout.SOUTH);

        dialogHolder[0] = DialogStyle.form(this, "叠加明细 · 共 " + items.size() + " 笔")
                .customSize(820, 960, 480, 680)
                .content(root)
                .build();
        dialogHolder[0].setVisible(true);
    }

    private static void styleFilterControl(JComponent control, int width) {
        control.setFont(UIConstants.SMALL_FONT);
        control.setPreferredSize(new Dimension(width, 28));
    }

    private static JLabel formLabel(String text) {
        JLabel label = new JLabel(text);
        label.setFont(UIConstants.CAPTION_FONT);
        label.setForeground(UIConstants.TEXT_SECONDARY);
        return label;
    }

    private static Color directionColor(String debitCredit) {
        if (TransactionClassifier.isInflow(debitCredit)) return UIConstants.MONEY_IN_FG;
        if (TransactionClassifier.isOutflow(debitCredit)) return UIConstants.MONEY_OUT_FG;
        return UIConstants.TEXT_PRIMARY;
    }

    private static boolean containsDirection(OverlayItem item, String direction) {
        String dc = item.debitCredit != null ? item.debitCredit : "";
        if (dc.isEmpty()) return false;
        if ("进".equals(direction)) return TransactionClassifier.isInflow(dc);
        if ("出".equals(direction)) return TransactionClassifier.isOutflow(dc);
        return dc.contains(direction);
    }

    private static BigDecimal nullSafeAmount(OverlayItem item) {
        return item.amount != null ? item.amount : BigDecimal.ZERO;
    }

    /** 单条明细：主行对方、副行时间/方向/标签，金额右对齐并按进绿出红着色 */
    private JComponent buildOverlayItemLabel(OverlayItem item, int index) {
        final Color stripe = index % 2 == 0 ? UIConstants.CARD_BG : UIConstants.TABLE_ROW_ALT_BG;
        JPanel row = new JPanel(new BorderLayout(10, 0));
        row.setOpaque(true);
        row.setBackground(stripe);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setMinimumSize(new Dimension(10, 42));
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 46));
        row.setBorder(BorderFactory.createCompoundBorder(
                new MatteBorder(0, 0, 1, 0, UIConstants.BORDER_LIGHT),
                new EmptyBorder(3, 8, 3, 8)));

        JPanel left = new JPanel();
        left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));
        left.setOpaque(false);

        JPanel mainRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        mainRow.setOpaque(false);
        mainRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        String counterparty = item.counterparty != null && !item.counterparty.trim().isEmpty()
                ? item.counterparty.trim() : "（无对方）";
        JLabel cpLabel = new JLabel(counterparty);
        cpLabel.setFont(UIConstants.SMALL_FONT.deriveFont(Font.BOLD));
        cpLabel.setForeground(UIConstants.TEXT_PRIMARY);
        mainRow.add(cpLabel);
        if (item.cash) mainRow.add(pill("现金", UIConstants.CASH_FG, UIConstants.CASH_BG));

        JPanel subRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        subRow.setOpaque(false);
        subRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        if (item.time != null) {
            JLabel time = new JLabel(item.time.format(TIME_FMT));
            time.setFont(UIConstants.CAPTION_FONT);
            time.setForeground(UIConstants.TEXT_PLACEHOLDER);
            subRow.add(time);
        }
        if (item.debitCredit != null && !item.debitCredit.trim().isEmpty()) {
            subRow.add(directionPill(item.debitCredit.trim()));
        }
        if (item.badge != null && !item.badge.isEmpty()) {
            JLabel badge = new JLabel(item.badge);
            badge.setFont(UIConstants.CAPTION_FONT.deriveFont(Font.BOLD));
            badge.setForeground(Color.decode(itemColor(item)));
            subRow.add(badge);
        }

        left.add(mainRow);
        left.add(subRow);
        row.add(left, BorderLayout.CENTER);

        JLabel amount = new JLabel(item.amount != null ? AMOUNT_FMT.format(item.amount) + " 元" : "—");
        amount.setFont(NUM_FONT.deriveFont(Font.BOLD, 13f));
        amount.setForeground(directionColor(item.debitCredit));
        amount.setHorizontalAlignment(SwingConstants.RIGHT);
        row.add(amount, BorderLayout.EAST);

        boolean canPenetrate = penetrateCallback != null && item.hasOriginalRow();
        row.setToolTipText(canPenetrate
                ? "双击在汇总流水中定位该笔交易"
                : "该条无原始行，无法定位到汇总流水");
        row.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                row.setBackground(UIConstants.TABLE_HOVER_BG);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                row.setBackground(stripe);
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e) && canPenetrate) {
                    penetrateCallback.accept(item.originalRow);
                }
            }
        });
        if (canPenetrate) row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return row;
    }

    /** 方向徽标：进=绿底、出=红底；无法识别时退回灰色文字 */
    private static JLabel directionPill(String debitCredit) {
        String dc = debitCredit != null ? debitCredit : "";
        boolean inflow = TransactionClassifier.isInflow(dc);
        boolean outflow = TransactionClassifier.isOutflow(dc);
        if (!inflow && !outflow) {
            JLabel plain = new JLabel(dc);
            plain.setFont(UIConstants.CAPTION_FONT);
            plain.setForeground(UIConstants.TEXT_PLACEHOLDER);
            return plain;
        }
        JLabel label = pill(inflow ? "进" : "出", inflow ? UIConstants.MONEY_IN_FG : UIConstants.MONEY_OUT_FG,
                inflow ? UIConstants.MONEY_IN_BG : UIConstants.MONEY_OUT_BG);
        label.setBorder(new EmptyBorder(1, 7, 1, 7));
        label.setToolTipText(inflow ? "资金流入" : "资金流出");
        return label;
    }

    private String itemColor(OverlayItem item) {
        if (TenureAnalyzer.isHighRisk(item.riskLevel)) return Colors.toHex(UIConstants.DANGER_COLOR);
        if (overlayMode == OverlayMode.ANOMALY) return Colors.toHex(UIConstants.STATE_WARN_FG);
        if (overlayMode == OverlayMode.LARGE) return Colors.toHex(UIConstants.DANGER_COLOR);
        return Colors.toHex(UIConstants.PRIMARY_COLOR);
    }

    /** 家庭成员卡片 + 流水碰撞 */
    private JComponent buildFamilyCard() {
        JPanel card = UIComponents.card();
        card.setLayout(new BorderLayout(0, 8));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(UIComponents.sectionHeader("家庭主要成员和重要社会关系"), BorderLayout.NORTH);

        // 网格等高卡片：同行卡片高度一致，文字不再被裁切
        JPanel body = new JPanel(new GridLayout(0, 2, 10, 10));
        body.setOpaque(false);
        for (FamilyMember fm : currentRecord.getFamilyMembers()) {
            body.add(buildFamilyMemberCard(fm));
        }
        card.add(body, BorderLayout.CENTER);
        return card;
    }

    private JComponent buildFamilyMemberCard(FamilyMember fm) {
        final Color baseBg = UIConstants.SECTION_BG;
        JPanel c = new JPanel();
        c.setLayout(new BoxLayout(c, BoxLayout.Y_AXIS));
        c.setOpaque(true);
        c.setBackground(baseBg);
        c.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(UIConstants.BORDER_LIGHT),
                new EmptyBorder(8, 12, 8, 12)));

        JPanel titleRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        titleRow.setOpaque(false);
        titleRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel nameL = new JLabel(fm.name);
        nameL.setFont(UIConstants.SUBTITLE_FONT);
        nameL.setForeground(UIConstants.TEXT_PRIMARY);
        titleRow.add(nameL);
        if (fm.relation != null && !fm.relation.isEmpty()) {
            titleRow.add(pill(fm.relation, UIConstants.PRIMARY_COLOR, UIConstants.PRIMARY_LIGHT));
        }
        c.add(titleRow);

        StringBuilder meta = new StringBuilder();
        if (fm.gender != null && !fm.gender.isEmpty()) meta.append(escapeHtml(fm.gender)).append("　");
        if (fm.birth != null && !fm.birth.isEmpty()) meta.append(escapeHtml(fm.birth)).append("　");
        if (fm.politicalStatus != null && !fm.politicalStatus.isEmpty()) {
            meta.append(escapeHtml(fm.politicalStatus.replace("\n", " ")));
        }
        if (fm.unitAndPosition != null && !fm.unitAndPosition.isEmpty()) {
            if (meta.length() > 0) meta.append("<br/>");
            meta.append(escapeHtml(fm.unitAndPosition.replace("\n", " ")));
        }
        if (meta.length() > 0) {
            JLabel metaL = new JLabel("<html><div style='width:280px;font-size:11px;color:" + Colors.toHex(UIConstants.TEXT_SECONDARY) + ";'>"
                    + meta + "</div></html>");
            metaL.setFont(UIConstants.CAPTION_FONT);
            metaL.setAlignmentX(Component.LEFT_ALIGNMENT);
            metaL.setBorder(new EmptyBorder(2, 0, 0, 0));
            c.add(metaL);
        }

        // 碰撞：只统计"档案本人"流水（TenureProfile.ownRecords 已按姓名过滤），
        // 对手方用归一化后精确相等，避免"李娜"误匹配"李娜娜"。
        String memberName = normName(fm.name);
        int count = 0;
        BigDecimal sum = BigDecimal.ZERO;
        TransactionRecord firstMatch = null;
        if (!memberName.isEmpty() && tenureProfile != null) {
            for (TransactionRecord t : tenureProfile.getOwnRecords()) {
                if (!memberName.equals(stripAnnotation(normName(t.counterparty)))) continue;
                count++;
                if (t.amount != null) sum = sum.add(t.amount.abs());
                if (firstMatch == null && t.getOriginalRow() != null) firstMatch = t;
            }
        }
        if (count > 0) {
            JPanel hitRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 4));
            hitRow.setOpaque(false);
            hitRow.setAlignmentX(Component.LEFT_ALIGNMENT);
            hitRow.add(pill("与流水交易 " + count + " 笔 · " + AMOUNT_FMT.format(sum) + " 元",
                    UIConstants.RISK_SEVERE_FG, UIConstants.RISK_SEVERE_BG));
            c.add(hitRow);
        }

        final TransactionRecord target = firstMatch;
        c.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                c.setBackground(UIConstants.TABLE_HOVER_BG);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                c.setBackground(baseBg);
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)
                        && target != null && penetrateCallback != null) {
                    penetrateCallback.accept(target.getOriginalRow());
                }
            }
        });
        if (target != null && penetrateCallback != null) {
            c.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            c.setToolTipText("双击在汇总流水中定位与「" + fm.name + "」的第一笔交易");
        }
        return c;
    }

    private static Box.Filler vStrut(int h) {
        return (Box.Filler) Box.createVerticalStrut(h);
    }

    /** 内容面板始终铺满视口宽度：避免聚焦后内容变高时把面板横向撑出视口 */
    private static class ScrollableStackPanel extends JPanel implements Scrollable {
        ScrollableStackPanel() {
            super();
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 80;
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }

        @Override
        public void setBounds(int x, int y, int w, int h) {
            Container parent = getParent();
            if (parent != null && parent.getWidth() > 0) {
                x = 0;
                w = parent.getWidth();
            }
            super.setBounds(x, y, w, h);
        }
    }
}
