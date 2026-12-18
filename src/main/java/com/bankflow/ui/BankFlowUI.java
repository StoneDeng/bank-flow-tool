package com.bankflow.ui;
import com.bankflow.analysis.result.AnalysisResultStore;
import com.bankflow.config.ConfigUtils;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.ui.visualization.VisualizationPanel;
import com.bankflow.ui.theme.UIComponents;
import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.event.*;
import java.io.File;
import java.util.*;

/**
 * 银行流水分析工具主界面
 * 提供完整的案件分析工作流：选择案件目录、加载人员名称、执行全量分析、可视化展示、导出Excel报告
 */
public class BankFlowUI extends JFrame implements AnalysisView {
    private static final BankFlowLogger log = BankFlowLogger.getLogger(BankFlowUI.class);

    private static final String CONFIG_LAST_INPUT_PATH = "ut.last.input.path";
    private static final String CONFIG_LAST_OUTPUT_PATH = "ut.last.output.path";

    private JTextField inputDirField;
    private File selectedCaseDir;  // 用户选择的案件根目录
    private JProgressBar mainProgressBar;
    private JLabel progressDetailsLabel;
    private DefaultListModel<String> personListModel;
    private JList<String> personList;
    private JScrollPane personScrollPanel;
    // 「分析主体」分组标题条（目标人员/目标企业），引用保留用于吸顶位置计算
    private JPanel personGroupHeader;
    private JPanel companyGroupHeader;
    // 吸顶标题条：分组标题滚出视口顶部后固定显示在滚动区顶端（人员→企业自动切换）
    private JPanel stickyGroupHeader;
    private JLabel stickyGroupTitle;
    private JLabel stickyGroupCount;
    private boolean stickyGroupShown;
    private JLabel personCountLabel;

    // 左侧「目标企业」分组（同样来自本方账户持有人）
    private DefaultListModel<String> companyListModel;
    private JList<String> companyList;
    private JLabel personGroupCount;
    private JLabel companyGroupCount;
    private JButton loadNameBtn;
    private JButton startBtn, settingsBtn;
    private JButton appendFlowBtn;

    private ProgressLogPanel progressLogPanel;
    private AnalysisSettingsDialog settingsDialog;


    // 颜色常量已统一到 UIConstants，不再本地定义

    // 分析参数（通过设置弹窗修改）
    private double largeAmountThreshold = ConfigUtils.getAnomalyLargeAmountThreshold();
    private double cashTransactionThreshold = ConfigUtils.getCashAnomalyThreshold();
    private int splittingTimeThreshold = ConfigUtils.getSplittingWindowMinutes();
    private double splittingAmountThreshold = ConfigUtils.getSplittingAmountThreshold();
    private int traceDepth = Integer.parseInt(ConfigUtils.getProperty("fundflow.trace.depth", "3"));
    private double anchorThreshold = ConfigUtils.getFundFlowAnchorThreshold();
    private int frequentTransactionThreshold = ConfigUtils.getFrequentTransactionThreshold();

    private VisualizationPanel visualizationPanel;

    private Map<String, JCheckBox> nameCheckBoxMap = new HashMap<>();
    private boolean isNameLoaded = false;
    private java.util.List<String> loadedNames = new java.util.ArrayList<>();

    /** 人工纠正的主体分型结果：true=企业，false=个人；仅本次会话有效 */
    private final Map<String, Boolean> entityOverrides = new HashMap<>();

    private AnalysisController analysisController;

    /** 打点用：本次运行内主体切换序号（仅用于日志判断"首次点击"，不影响行为） */
    private long subjectSwitchSeq = 0;

    static {
        System.setProperty("org.apache.poi.openxml4j.util.ZipSecureFile.maxEntrySize", "0");
        System.setProperty("org.apache.poi.openxml4j.util.ZipSecureFile.maxTextSize", "0");
        System.setProperty("poi.event.maxRecords", "1000000");
        System.setProperty("org.apache.poi.util.IOUtils.bufferSize", "8192");
        // 银行导出的 xlsx（建行批量查询、征信报告等）styles.xml 压缩比极高，
        // 会触发 POI 的 zip bomb 误报（MIN_INFLATE_RATIO 默认 0.01，实测建行 0.009965）。
        // 全局放宽压缩比限制，须在打开任何 Workbook 之前设置
        org.apache.poi.openxml4j.util.ZipSecureFile.setMinInflateRatio(0);
    }

    public BankFlowUI() {
        initUI();
        initComponentReferences();
        initKeyboardShortcuts();
        setupPanelCallbacks();

        analysisController = new AnalysisController(this);
        
        // 设置名称加载完成后的回调：自动开始全量分析
        analysisController.setOnNamesLoadedCallback(this::autoStartAnalysis);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                saveLastPathsToConfig();
                System.exit(0);
            }
        });
    }

    private void setupPanelCallbacks() {
        if (progressLogPanel != null) {
            progressLogPanel.setCancelCallback(() -> {
                if (analysisController != null) {
                    analysisController.cancelAnalysis();
                }
            });
        }
    }

    private void initKeyboardShortcuts() {
        KeyStroke ctrlO = KeyStroke.getKeyStroke(KeyEvent.VK_O, KeyEvent.CTRL_DOWN_MASK);
        getRootPane().registerKeyboardAction(e -> selectInputPath(), ctrlO, JComponent.WHEN_IN_FOCUSED_WINDOW);

        KeyStroke esc = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0);
        getRootPane().registerKeyboardAction(e -> {
            if (analysisController != null) {
                analysisController.cancelAnalysis();
            }
        }, esc, JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    private void initUI() {
        setTitle("纪检监察初核辅助工具");

        Dimension screenSize = Toolkit.getDefaultToolkit().getScreenSize();
        int screenWidth = screenSize.width;
        int screenHeight = screenSize.height;
        int windowWidth = Math.min((int) (screenWidth * 0.9), 1800);
        int windowHeight = Math.min((int) (screenHeight * 0.85), 1000);
        setSize(windowWidth, windowHeight);
        setLocationRelativeTo(null);

        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        getContentPane().setBackground(UIConstants.APP_BACKGROUND);
        // 隐藏的路径存储（UI不再显示输入框，点击"加载数据"时弹目录选择框）
        String savedPath = ConfigUtils.getProperty(CONFIG_LAST_INPUT_PATH, System.getProperty("user.home"));
        inputDirField = new JTextField(savedPath);
        setLayout(new BorderLayout(0, 0));
        // 底部 2px：进度条卡片贴近窗口下边缘（上方间距由 ProgressLogPanel 的 12px 控制）
        ((JPanel) getContentPane()).setBorder(new EmptyBorder(10, 10, 2, 10));

        JSplitPane mainSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
        mainSplit.setDividerSize(4);
        mainSplit.setContinuousLayout(true);
        mainSplit.setMinimumSize(new Dimension(260, 0));
        mainSplit.setResizeWeight(0.15);
        mainSplit.setBorder(null);
        mainSplit.setBackground(UIConstants.APP_BACKGROUND);
        // 分隔条与页面背景同色（视觉上只是留白）
        javax.swing.plaf.basic.BasicSplitPaneDivider divider =
                ((javax.swing.plaf.basic.BasicSplitPaneUI) mainSplit.getUI()).getDivider();
        divider.setBackground(UIConstants.APP_BACKGROUND);
        divider.setBorder(null);

        JPanel leftPanel = new JPanel(new BorderLayout(0, 8));
        leftPanel.setOpaque(false);
        leftPanel.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 4));

        // ---- 线索目录卡片 ----
        JPanel inputCard = UIComponents.card();
        // 标题行与按钮行间距 12px（标题自带下边距 8 + 此处 4）
        inputCard.setLayout(new BorderLayout(0, UIConstants.SPACING_XS));
        // 内部上下边距 12px（左右维持卡片标准 20px）
        inputCard.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_LG),
                BorderFactory.createEmptyBorder(12, UIConstants.SPACING_LG, 12, UIConstants.SPACING_LG)));

        // 标题栏：左侧"线索目录" + 右侧设置按钮
        settingsBtn = UIComponents.textButton("设置");
        // 工具栏按钮不参与焦点遍历：否则窗口启动时默认焦点落在这里，会画出一圈蓝色焦点环
        settingsBtn.setFocusable(false);
        settingsBtn.setFont(UIConstants.SMALL_FONT);
        settingsBtn.setToolTipText("参数设置");
        settingsBtn.addActionListener(e -> showSettingsDialog());
        JPanel inputHeader = new JPanel(new BorderLayout());
        inputHeader.setOpaque(false);
        inputHeader.add(UIComponents.sectionHeader("线索目录"), BorderLayout.WEST);
        inputHeader.add(settingsBtn, BorderLayout.EAST);
        inputCard.add(inputHeader, BorderLayout.NORTH);

        // 加载数据 + 追加流水（居中，加载在前）
        loadNameBtn = createPrimaryButton("加载数据");
        loadNameBtn.addActionListener(e -> loadNameList());

        appendFlowBtn = createSecondaryButton("追加流水");
        appendFlowBtn.setToolTipText("追加新银行流水文件，合并到已有数据后重新分析");
        appendFlowBtn.addActionListener(e -> appendFlowData());

        JPanel loadBtnPanel = new JPanel(new GridLayout(1, 2, UIConstants.SPACING_SM, 0));
        loadBtnPanel.setOpaque(false);
        loadBtnPanel.add(loadNameBtn);
        loadBtnPanel.add(appendFlowBtn);
        inputCard.add(loadBtnPanel, BorderLayout.SOUTH);
        // 限制线索目录卡片高度，把更多空间留给目标人员列表
        inputCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, 130));
        leftPanel.add(inputCard, BorderLayout.NORTH);

        // ---- 分析主体卡片：目标人员 / 关联企业 两组 ----
        JPanel personSection = UIComponents.card();
        personSection.setLayout(new BorderLayout(0, UIConstants.SPACING_SM));
        // 内部上下边距 12px（左右维持卡片标准 20px）
        personSection.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_LG),
                BorderFactory.createEmptyBorder(12, UIConstants.SPACING_LG, 12, UIConstants.SPACING_LG)));
        // 标题行：左侧标题 + 右侧操作提示（小字灰）
        JPanel personHeader = new JPanel(new BorderLayout());
        personHeader.setOpaque(false);
        personHeader.add(UIComponents.sectionHeader("分析主体"), BorderLayout.WEST);
        personCountLabel = new JLabel("右键可调整主体分组");
        personCountLabel.setFont(UIConstants.CAPTION_FONT);
        personCountLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);
        personHeader.add(personCountLabel, BorderLayout.EAST);
        personSection.add(personHeader, BorderLayout.NORTH);

        personListModel = new DefaultListModel<>();
        personList = new JList<>(personListModel);
        personList.setFont(UIConstants.LABEL_FONT);
        personList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        personList.setOpaque(false);
        personList.setFixedCellHeight(UIConstants.LIST_CELL_HEIGHT);
        personList.setCellRenderer(new PersonListCellRenderer());
        personList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                String selectedName = personList.getSelectedValue();
                if (selectedName != null) {
                    companyList.clearSelection();
                    switchToSubject(selectedName);
                }
            }
        });
        // 列表 hover 高亮
        personList.addMouseMotionListener(new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                int idx = personList.locationToIndex(e.getPoint());
                Object old = personList.getClientProperty("hoverRow");
                int oldIdx = old instanceof Integer ? (Integer) old : -1;
                if (idx != oldIdx) {
                    personList.putClientProperty("hoverRow", idx);
                    personList.repaint();
                }
            }
        });
        personList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseExited(MouseEvent e) {
                personList.putClientProperty("hoverRow", -1);
                personList.repaint();
            }
        });

        // 目标企业列表：同样来自本方账户持有人，只是按主体类型拆到第二个分组
        companyListModel = new DefaultListModel<>();
        companyList = new JList<>(companyListModel);
        companyList.setFont(UIConstants.LABEL_FONT);
        companyList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        companyList.setOpaque(false);
        companyList.setFixedCellHeight(UIConstants.LIST_CELL_HEIGHT);
        companyList.setCellRenderer(new PersonListCellRenderer());
        companyList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                String selectedName = companyList.getSelectedValue();
                if (selectedName != null) {
                    personList.clearSelection();
                    switchToSubject(selectedName);
                }
            }
        });
        companyList.addMouseMotionListener(new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                int idx = companyList.locationToIndex(e.getPoint());
                Object old = companyList.getClientProperty("hoverRow");
                int oldIdx = old instanceof Integer ? (Integer) old : -1;
                if (idx != oldIdx) {
                    companyList.putClientProperty("hoverRow", idx);
                    companyList.repaint();
                }
            }
        });
        companyList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseExited(MouseEvent e) {
                companyList.putClientProperty("hoverRow", -1);
                companyList.repaint();
            }
        });

        personGroupCount = new JLabel("0 人");
        companyGroupCount = new JLabel("0 家");

        installEntityMenu(personList, true);
        installEntityMenu(companyList, false);

        JPanel groupStack = new GroupStackPanel();
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.weightx = 1.0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.anchor = GridBagConstraints.NORTHWEST;

        gbc.gridy = 0;
        personGroupHeader = createGroupHeader("目标人员", personGroupCount);
        groupStack.add(personGroupHeader, gbc);

        gbc.gridy = 1;
        groupStack.add(personList, gbc);

        gbc.gridy = 2;
        gbc.insets = new Insets(UIConstants.SPACING_SM, 0, 0, 0);
        companyGroupHeader = createGroupHeader("目标企业", companyGroupCount);
        groupStack.add(companyGroupHeader, gbc);

        gbc.gridy = 3;
        gbc.insets = new Insets(0, 0, 0, 0);
        groupStack.add(companyList, gbc);

        personScrollPanel = new JScrollPane(groupStack);
        personScrollPanel.getViewport().setOpaque(false);
        personScrollPanel.setOpaque(false);
        personScrollPanel.setBorder(null);
        personScrollPanel.getVerticalScrollBar().setUnitIncrement(16);

        // 吸顶标题条：样式与 createGroupHeader 一致，装在滚动区列头上，默认高度 0（隐藏）
        stickyGroupHeader = new JPanel(new BorderLayout(UIConstants.SPACING_SM, 0));
        stickyGroupHeader.setBackground(UIConstants.TABLE_HEADER_BG);
        stickyGroupHeader.setBorder(new EmptyBorder(0, 14, 0, 14));
        stickyGroupTitle = new JLabel();
        stickyGroupTitle.setFont(UIConstants.CHINESE_FONT.deriveFont(Font.BOLD, 12f));
        stickyGroupTitle.setForeground(UIConstants.TEXT_PRIMARY);
        stickyGroupCount = new JLabel();
        stickyGroupCount.setFont(UIConstants.CAPTION_FONT);
        stickyGroupCount.setForeground(UIConstants.TEXT_PLACEHOLDER);
        stickyGroupCount.setHorizontalAlignment(SwingConstants.RIGHT);
        stickyGroupHeader.add(stickyGroupTitle, BorderLayout.WEST);
        stickyGroupHeader.add(stickyGroupCount, BorderLayout.EAST);
        stickyGroupHeader.setPreferredSize(new Dimension(0, 0));
        personScrollPanel.getViewport().addChangeListener(e -> updateStickyGroupHeader());

        // 默认提示
        JLabel defaultTip = new JLabel("  未加载，点击上方「加载数据」读取人员列表");
        defaultTip.setFont(UIConstants.CAPTION_FONT);
        defaultTip.setForeground(UIConstants.TEXT_PLACEHOLDER);
        defaultTip.setBorder(new EmptyBorder(6, 8, 6, 8));
        personScrollPanel.setColumnHeaderView(defaultTip);

        JPanel personBottomPanel = new JPanel(new BorderLayout());
        personBottomPanel.setOpaque(false);
        personBottomPanel.setBorder(new EmptyBorder(UIConstants.SPACING_XS, 0, 0, 0));

        // 查看汇总流水按钮（不可聚焦：否则关闭弹窗焦点落回按钮时会画蓝色焦点环，与「设置」按钮同款处理）
        JButton summaryFlowBtn = UIComponents.textButton("查看汇总流水 ›");
        summaryFlowBtn.setFont(UIConstants.CAPTION_FONT);
        summaryFlowBtn.setFocusable(false);
        summaryFlowBtn.addActionListener(e -> {
            if (visualizationPanel != null) {
                visualizationPanel.showSummaryFlowDialog();
            }
        });
        personBottomPanel.add(summaryFlowBtn, BorderLayout.EAST);

        personSection.add(personScrollPanel, BorderLayout.CENTER);
        personSection.add(personBottomPanel, BorderLayout.SOUTH);

        leftPanel.add(personSection, BorderLayout.CENTER);

        mainSplit.setLeftComponent(leftPanel);

        // 右侧：白色卡片承载可视化页签
        JPanel rightPanel = new JPanel(new BorderLayout());
        rightPanel.setOpaque(false);
        rightPanel.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 0));

        visualizationPanel = new VisualizationPanel();
        visualizationPanel.setOpaque(false);
        visualizationPanel.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));
        // 将“生成Excel”和“打开目录”按钮的回调设置到汇总流水页签
        visualizationPanel.setSummaryGenerateCallback(() -> generateReportManual());
        visualizationPanel.setSummaryOpenDirCallback(() -> openOutputDir());
        visualizationPanel.bindRelatedPersonSummaryFlow();
        // 关联企业/关联自然人/股东企业面板双击 → 跳转到对应分析主体
        visualizationPanel.setNavigateSubjectCallback(this::navigateToSubject);
        // 交易分类手动调整保存/清空后就地刷新当前主体分类，不重读流水
        visualizationPanel.setManualCategoryChangedCallback(this::refreshManualCategoryInMemory);

        // 可视化页签直接铺在右侧，不再套白色圆角卡片（避免外圈白边与内边距占位）
        rightPanel.add(visualizationPanel, BorderLayout.CENTER);

        mainSplit.setRightComponent(rightPanel);

        add(mainSplit, BorderLayout.CENTER);

        progressLogPanel = new ProgressLogPanel();
        add(progressLogPanel, BorderLayout.SOUTH);

        mainSplit.setDividerLocation(260);
    }

    @Override
    public void updateNameList(Set<String> uniqueNames) {
        // 已在EDT线程调用，无需invokeLater
        personListModel.clear();
        companyListModel.clear();
        loadedNames.clear();
        nameCheckBoxMap.clear();
        
        if (uniqueNames == null || uniqueNames.isEmpty()) {
            isNameLoaded = false;
        } else {
            // 清除未加载提示，换装吸顶分组标题
            if (personScrollPanel.getColumnHeader().getView() != stickyGroupHeader) {
                personScrollPanel.setColumnHeaderView(stickyGroupHeader);
            }
            java.util.List<String> sorted = new java.util.ArrayList<>(uniqueNames);
            java.util.Collections.sort(sorted);
            loadedNames.addAll(sorted);
            for (String name : sorted) {
                // 按本方账户持有人分型：企业归入「目标企业」，其余归入「目标人员」
                if (classifyAsOrganization(name)) {
                    if (!companyListModel.contains(name)) companyListModel.addElement(name);
                } else if (!personListModel.contains(name)) {
                    // 去重检查，防止重复添加
                    personListModel.addElement(name);
                }
            }

            isNameLoaded = true;
        }
        
        updateListSizes();
        personScrollPanel.revalidate();
        personScrollPanel.repaint();
        // 布局完成后刷新吸顶标题（列表重建后分组标题坐标已变）
        SwingUtilities.invokeLater(this::updateStickyGroupHeader);
        pushTargetPersonNames();

        // 名单为空时右侧回到引导态，避免一排空页签
        if (visualizationPanel != null) {
            visualizationPanel.setEmptyState(personListModel.getSize() == 0 && companyListModel.getSize() == 0);
        }
    }

    /** 把左栏「目标人员」名单推给可视化页签（时间碰撞页签的人员候选） */
    private void pushTargetPersonNames() {
        if (visualizationPanel == null) return;
        java.util.List<String> names = new java.util.ArrayList<>();
        for (int i = 0; i < personListModel.getSize(); i++) {
            names.add(personListModel.getElementAt(i));
        }
        visualizationPanel.setTargetPersonNames(names);
    }

    /** 切换右侧分析视图到指定分析主体（人员或企业） */
    private void switchToSubject(String name) {
        final long clickT0 = System.nanoTime();
        final long seq = ++subjectSwitchSeq;
        log.info("[TIMING] click.subject.begin seq=" + seq + " first=" + (seq == 1) + " name=" + name);
        if (analysisController == null) {
            logSubjectSwitch(name, seq, clickT0, "skip.noController");
            return;
        }
        if (analysisController.getResultStore().getPersonAnalysisMap().isEmpty()) {
            logSubjectSwitch(name, seq, clickT0, "skip.noResults");
            return;
        }
        // 无分析结果的主体不切换：否则会沿用上一个主体的数据，界面张冠李戴
        if (!analysisController.getResultStore().getPersonAnalysisMap().containsKey(name)) {
            logSubjectSwitch(name, seq, clickT0, "skip.notSubject");
            JOptionPane.showMessageDialog(this,
                    "「" + name + "」不在本案银行流水的本方账户持有人中，无分析数据可查看。",
                    "无分析数据", JOptionPane.WARNING_MESSAGE);
            return;
        }
        long loadT0 = System.nanoTime();
        boolean organization = classifyAsOrganization(name);
        // 顺序很关键：先把数据落到 store，再静默替换画像页签组件，最后一次性渲染。
        // 原顺序（先换组件并刷新、后加载数据）会让新页签先用旧主体的数据绘制一帧，
        // 表现为「企业→人员」切换时人物画像里短暂显示上一个主体的家庭成员。
        analysisController.getResultStore().loadPersonAnalysis(name);
        long loadMs = (System.nanoTime() - loadT0) / 1_000_000;
        long orgT0 = System.nanoTime();
        if (visualizationPanel != null) {
            visualizationPanel.setSubjectOrganizationQuiet(organization);
        }
        long orgMs = (System.nanoTime() - orgT0) / 1_000_000;
        // UI 层的右键纠正优先于 loadPersonAnalysis 的启发式判定，分析层以此为准
        analysisController.getResultStore().setCurrentSubjectOrganization(organization);
        log.info("[TIMING] click.subject.load=" + loadMs + "ms org=" + orgMs + "ms seq=" + seq + " name=" + name);
        analysisController.renderCurrentSubject();
        logSubjectSwitch(name, seq, clickT0, "ok");
    }

    /** 打点：主体切换总耗时与结果（纯日志，不参与任何业务判断） */
    private void logSubjectSwitch(String name, long seq, long clickT0, String outcome) {
        long ms = (System.nanoTime() - clickT0) / 1_000_000;
        int personCount = analysisController != null
                ? analysisController.getResultStore().getPersonAnalysisMap().size() : 0;
        log.info("[TIMING] click.subject=" + ms + "ms seq=" + seq + " first=" + (seq == 1)
                + " outcome=" + outcome + " personResults=" + personCount + " name=" + name);
    }

    /**
     * 从关联面板双击跳转到指定分析主体：
     * 仅当该主体是本案本方账户持有人（左侧列表中有对应分析结果）时才切换，
     * 切换后统一落到「综合概览」；仅出现在登记信息中的股东企业等无本方流水的主体
     * 不做切换，直接提示无数据，避免沿用上一个主体的分析结果造成张冠李戴。
     */
    public void navigateToSubject(String name) {
        if (name == null || name.trim().isEmpty()) return;
        String target = name.trim();

        if (selectSubjectInList(personListModel, personList, target)
                || selectSubjectInList(companyListModel, companyList, target)) {
            // 等主体数据切换完成后再落回综合概览，避免先展示上一个主体的概览内容
            SwingUtilities.invokeLater(() -> visualizationPanel.selectOverviewTab());
            return;
        }

        JOptionPane.showMessageDialog(this,
                "「" + target + "」不在本案银行流水的本方账户持有人中，无分析数据可跳转。",
                "无法跳转", JOptionPane.WARNING_MESSAGE);
    }

    /** 在指定分组列表中定位并选中主体；命中返回 true */
    private boolean selectSubjectInList(DefaultListModel<String> model, JList<String> list, String name) {
        int idx = indexOfSubject(model, name);
        if (idx < 0) return false;
        list.setSelectedIndex(idx);
        list.ensureIndexIsVisible(idx);
        return true;
    }

    private int indexOfSubject(DefaultListModel<String> model, String name) {
        String target = name.trim();
        for (int i = 0; i < model.size(); i++) {
            String v = model.get(i);
            if (v != null && v.trim().equals(target)) return i;
        }
        // 登记信息中的名称可能与流水本方名称存在空格/全角差异，退化为清洗名比对
        String targetClean = com.bankflow.model.CompanyRegistration.cleanName(target);
        for (int i = 0; i < model.size(); i++) {
            String v = model.get(i);
            if (v != null && com.bankflow.model.CompanyRegistration.cleanName(v).equals(targetClean)) {
                return i;
            }
        }
        return -1;
    }

    /** 主体分型：优先取人工纠正结果，其次用名称启发式 */
    private boolean classifyAsOrganization(String name) {
        Boolean override = entityOverrides.get(name);
        if (override != null) return override;
        return com.bankflow.util.EntityClassifier.isOrganization(name);
    }

    /** 给列表装右键菜单：把选中的分析主体移到另一个分组 */
    private void installEntityMenu(JList<String> list, boolean currentlyPerson) {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem moveItem = new JMenuItem(currentlyPerson ? "移至目标企业" : "移至目标人员");
        moveItem.addActionListener(e -> moveSelectedSubject(list, currentlyPerson));
        menu.add(moveItem);

        MouseAdapter popupHandler = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { maybeShow(e); }
            @Override public void mouseReleased(MouseEvent e) { maybeShow(e); }

            private void maybeShow(MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int idx = list.locationToIndex(e.getPoint());
                if (idx < 0) return;
                list.setSelectedIndex(idx);
                menu.show(list, e.getX(), e.getY());
            }
        };
        list.addMouseListener(popupHandler);
    }

    /** 把选中主体移到另一分组，并记住本次纠正 */
    private void moveSelectedSubject(JList<String> list, boolean fromPerson) {
        String name = list.getSelectedValue();
        if (name == null) return;
        // 纠正值语义 = 「是否按企业处理」：从人员组移出 → 企业(true)，从企业组移出 → 人员(false)。
        // 这里曾写成 !fromPerson，导致移入「目标人员」的企业仍被判定为企业，第 3 个页签依旧是「企业画像分析」。
        entityOverrides.put(name, fromPerson);
        if (fromPerson) {
            personListModel.removeElement(name);
            insertSorted(companyListModel, name);
        } else {
            companyListModel.removeElement(name);
            insertSorted(personListModel, name);
        }
        updateListSizes();
        personScrollPanel.revalidate();
        personScrollPanel.repaint();
        // 布局完成后刷新吸顶标题（列表重建后分组标题坐标已变）
        SwingUtilities.invokeLater(this::updateStickyGroupHeader);
        pushTargetPersonNames();
    }

    /** 按字典序插入，保持分组内排序稳定 */
    private void insertSorted(DefaultListModel<String> model, String name) {
        if (model.contains(name)) return;
        java.util.List<String> items = java.util.Collections.list(model.elements());
        int idx = 0;
        while (idx < items.size() && items.get(idx).compareTo(name) <= 0) idx++;
        model.add(idx, name);
    }

    /** 分组标题条：左侧标题、右侧计数，浅灰底与列表区分层 */
    private JPanel createGroupHeader(String title, JLabel countLabel) {
        JPanel header = new JPanel(new BorderLayout(UIConstants.SPACING_SM, 0));
        header.setBackground(UIConstants.TABLE_HEADER_BG);
        header.setBorder(new EmptyBorder(0, 14, 0, 14));
        header.setAlignmentX(Component.LEFT_ALIGNMENT);
        header.setPreferredSize(new Dimension(0, UIConstants.LIST_CELL_HEIGHT));
        header.setMaximumSize(new Dimension(Integer.MAX_VALUE, UIConstants.LIST_CELL_HEIGHT));

        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(UIConstants.CHINESE_FONT.deriveFont(Font.BOLD, 12f));
        titleLabel.setForeground(UIConstants.TEXT_PRIMARY);

        countLabel.setFont(UIConstants.CAPTION_FONT);
        countLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);
        countLabel.setHorizontalAlignment(SwingConstants.RIGHT);

        header.add(titleLabel, BorderLayout.WEST);
        header.add(countLabel, BorderLayout.EAST);
        return header;
    }

    /**
     * 更新「分析主体」分组标题吸顶状态：
     * 「目标人员」标题完全滚出视口顶部后，吸顶条固定显示该分组；滚到「目标企业」区域后切换为企业标题。
     * 必须等标题"完全滚出"才吸顶，否则流内标题下半截仍可见，会与吸顶条重复显示两个标题。
     */
    private void updateStickyGroupHeader() {
        if (stickyGroupHeader == null || stickyGroupHeader.getParent() == null) return;
        int viewY = personScrollPanel.getViewport().getViewPosition().y;
        int headerH = personGroupHeader.getHeight();
        if (headerH <= 0) headerH = UIConstants.LIST_CELL_HEIGHT;
        int personOutY = personGroupHeader.getY() + headerH;
        int companyOutY = companyGroupHeader.getY() + companyGroupHeader.getHeight();

        String title;
        String count;
        if (companyOutY <= viewY) {
            title = "目标企业";
            count = companyGroupCount.getText();
        } else if (personOutY <= viewY) {
            title = "目标人员";
            count = personGroupCount.getText();
        } else {
            if (stickyGroupShown) {
                stickyGroupShown = false;
                stickyGroupHeader.setPreferredSize(new Dimension(0, 0));
                // 必须重排列头视口本身：revalidate 滚动面板不会重算列头高度，
                // 吸顶条会残留占位，与流内标题形成"两个标题"
                stickyGroupHeader.getParent().revalidate();
                stickyGroupHeader.getParent().repaint();
            }
            return;
        }

        boolean needShow = !stickyGroupShown;
        boolean needText = !title.equals(stickyGroupTitle.getText())
                || !count.equals(stickyGroupCount.getText());
        stickyGroupTitle.setText(title);
        stickyGroupCount.setText(count);
        if (needShow) {
            stickyGroupShown = true;
            stickyGroupHeader.setPreferredSize(new Dimension(0, UIConstants.LIST_CELL_HEIGHT));
        }
        if (needShow || needText) {
            stickyGroupHeader.getParent().revalidate();
            stickyGroupHeader.getParent().repaint();
        }
    }

    /** 列表高度随条目数自适应（外层滚动条统一滚动，避免嵌套滚动）；行高必须与渲染一致，否则条目多时尾部被截 */
    private void updateListSizes() {
        int cell = UIConstants.LIST_CELL_HEIGHT;
        int personHeight = Math.max(cell, personListModel.getSize() * cell);
        personList.setPreferredSize(new Dimension(0, personHeight));
        personList.setMaximumSize(new Dimension(Integer.MAX_VALUE, personHeight));

        int companyHeight = Math.max(cell, companyListModel.getSize() * cell);
        companyList.setPreferredSize(new Dimension(0, companyHeight));
        companyList.setMaximumSize(new Dimension(Integer.MAX_VALUE, companyHeight));

        if (personGroupCount != null) {
            personGroupCount.setText(personListModel.getSize() + " 人");
        }
        if (companyGroupCount != null) {
            companyGroupCount.setText(companyListModel.getSize() + " 家");
        }
    }

    @Override
    public void updateCollisionResult(com.bankflow.analysis.CollisionAnalyzer.CollisionResult result) {
        SwingUtilities.invokeLater(() -> {
            if (result != null) {
                visualizationPanel.updateCollisionResult(result);
            }
        });
    }

    /**
     * 更新碰撞分析结果，同时传入原始流水数据用于深度分析
     */
    @Override
    public void updateCollisionResult(com.bankflow.analysis.CollisionAnalyzer.CollisionResult result,
                                       java.util.List<java.util.List<String>> rawData, java.util.List<String> headers,
                                       java.util.List<com.bankflow.model.TransactionRecord> transactions) {
        SwingUtilities.invokeLater(() -> {
            if (result != null) {
                visualizationPanel.updateCollisionResult(result, rawData, headers, transactions);
            }
        });
    }

    /**
     * 全量分析完成后预加载汇总流水数据（无需等待用户点击具体人员）
     */
    @Override
    public void updateSummaryFlowData(java.util.List<java.util.List<String>> rawData, java.util.List<String> headers,
                                      java.util.List<com.bankflow.model.TransactionRecord> transactions) {
        SwingUtilities.invokeLater(() -> {
            visualizationPanel.preloadSummaryFlow(rawData, headers, transactions);
        });
    }

    @Override
    public void updateAnomalyRiskMap(java.util.Map<Integer, String> anomalyRowRiskMap) {
        SwingUtilities.invokeLater(() -> {
            visualizationPanel.setAnomalyRowRiskMap(anomalyRowRiskMap);
        });
    }

    /** 左侧分组容器：宽度跟随视口，保证分组标题条始终铺满 */
    private static class GroupStackPanel extends JPanel implements Scrollable {
        GroupStackPanel() { super(new GridBagLayout()); setOpaque(false); }

        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle r, int o, int d) { return 16; }
        @Override public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return 60; }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    /** 人物列表单元格渲染器：现代飞书风格——浅蓝选中底+左侧蓝色指示条+hover浅灰 */
    private static class PersonListCellRenderer extends DefaultListCellRenderer {

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value,
                int index, boolean isSelected, boolean cellHasFocus) {
            JLabel label = (JLabel) super.getListCellRendererComponent(
                    list, value, index, isSelected, cellHasFocus);
            label.setFont(UIConstants.CHINESE_FONT.deriveFont(
                    isSelected ? Font.BOLD : Font.PLAIN, 13f));
            label.setBorder(BorderFactory.createEmptyBorder(0, 14, 0, 12));

            Object hoverObj = list.getClientProperty("hoverRow");
            int hoverRow = hoverObj instanceof Integer ? (Integer) hoverObj : -1;

            if (isSelected) {
                label.setOpaque(true);
                label.setBackground(UIConstants.PRIMARY_LIGHT);
                label.setForeground(UIConstants.PRIMARY_COLOR);
                // 左侧 3px 蓝色指示条
                label.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(0, 3, 0, 0, UIConstants.PRIMARY_COLOR),
                        BorderFactory.createEmptyBorder(0, 11, 0, 12)));
            } else if (index == hoverRow) {
                label.setOpaque(true);
                label.setBackground(UIConstants.HOVER_BG);
                label.setForeground(UIConstants.TEXT_PRIMARY);
            } else {
                label.setOpaque(false);
                label.setForeground(UIConstants.TEXT_PRIMARY);
            }
            return label;
        }
    }

    private void loadNameList() {
        // 1. 先选银行类型
        String[] bankTypes = {"大数据查询", "建设银行批量查询", "工商银行批量查询", "招商银行批量查询", "北京银行批量查询", "农业银行批量查询"};
        String selectedBank = (String) JOptionPane.showInputDialog(this,
                "请选择流水来源的银行类型：", "银行类型选择",
                JOptionPane.QUESTION_MESSAGE, null, bankTypes, bankTypes[0]);
        if (selectedBank == null) return;

        // 2. 根据类型选路径
        File caseDir = null;
        File bankFlowFile;
        String savedPath = inputDirField.getText().trim();

        if ("大数据查询".equals(selectedBank)) {
            // 大数据查询：批次列表对话框选多个案件根目录 → 逐个找银行流水子目录
            java.util.List<File> caseDirs = BatchDirChooserDialog.showDialog(this, savedPath);
            if (caseDirs == null || caseDirs.isEmpty()) return;

            // 解压后常多包一层壳：沿唯一子目录链下探到真正的案件根，保证流水与多源数据都能被扫到
            for (int i = 0; i < caseDirs.size(); i++) {
                File resolved = resolveCaseRoot(caseDirs.get(i));
                if (!resolved.equals(caseDirs.get(i))) {
                    log.info("批次目录存在解压外壳，已下探为案件根：" + resolved.getAbsolutePath());
                    caseDirs.set(i, resolved);
                }
            }

            java.util.List<File> flowDirs = new ArrayList<>();
            for (File dir : caseDirs) {
                File flow = findBankFlowSubDir(dir);
                if (flow == null) {
                    JOptionPane.showMessageDialog(this,
                        "批次目录 " + dir.getName() + " 下未找到银行流水子目录（需包含\"银行流水\"关键词）",
                        "未找到银行流水目录", JOptionPane.WARNING_MESSAGE);
                    return;
                }
                flowDirs.add(flow);
            }
            for (File flow : flowDirs) {
                log.info("自动定位银行流水目录：" + flow.getAbsolutePath());
            }

            // 记录所有批次案件根目录（多源扫描/名称回填跨批次合并）
            selectedCaseDir = caseDirs.get(0);
            analysisController.setCaseDirs(caseDirs);

            // 多路径统一输入框展示（分号分隔）
            StringBuilder pathText = new StringBuilder();
            for (File dir : caseDirs) {
                if (pathText.length() > 0) pathText.append(";");
                pathText.append(dir.getAbsolutePath());
            }
            inputDirField.setText(pathText.toString());

            java.util.List<String> flowDirPaths = new ArrayList<>();
            for (File flow : flowDirs) {
                flowDirPaths.add(flow.getAbsolutePath());
            }
            log.info("银行类型：" + selectedBank + ", 批次数：" + flowDirPaths.size());
            analysisController.loadNameList(flowDirPaths, selectedBank);
            return;
        } else {
            // 建设银行/工商银行/招商银行/北京银行/农业银行批量查询：直接选文件或目录
            JFileChooser chooser = new JFileChooser();
            chooser.setDialogTitle("选择银行流水文件或目录");
            chooser.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
            if (!savedPath.isEmpty()) {
                File f = new File(savedPath);
                if (f.exists()) chooser.setCurrentDirectory(f);
            }
            chooser.setFileFilter(new javax.swing.filechooser.FileFilter() {
                @Override
                public boolean accept(File f) {
                    return f.isDirectory()
                            || f.getName().toLowerCase().endsWith(".xlsx")
                            || f.getName().toLowerCase().endsWith(".xls")
                            || f.getName().toLowerCase().endsWith(".csv");
                }
                @Override
                public String getDescription() {
                    return "Excel/CSV文件 (*.xlsx, *.xls, *.csv)";
                }
            });
            int result = chooser.showOpenDialog(this);
            if (result != JFileChooser.APPROVE_OPTION) return;
            bankFlowFile = chooser.getSelectedFile();
            inputDirField.setText(bankFlowFile.getAbsolutePath());
        }

        // 保存线索目录引用（大数据类型才有；同样处理解压外壳）
        if (caseDir != null) {
            File resolvedCaseDir = resolveCaseRoot(caseDir);
            if (!resolvedCaseDir.equals(caseDir)) {
                log.info("线索目录存在解压外壳，已下探为案件根：" + resolvedCaseDir.getAbsolutePath());
                caseDir = resolvedCaseDir;
            }
            selectedCaseDir = caseDir;
            analysisController.setCaseDir(caseDir);
        }

        log.info("银行类型：" + selectedBank + ", 路径：" + bankFlowFile.getAbsolutePath());

        analysisController.loadNameList(bankFlowFile.getAbsolutePath(), selectedBank);
    }

    /**
     * 解压后常多包一层壳：本层没有银行流水目录、且只有一个子目录时下探（最多2层）。
     * 下探到真正的案件根后，银行流水与多源数据（人物/关系/资产/账户信息）都能被正确扫描。
     */
    private File resolveCaseRoot(File dir) {
        File current = dir;
        for (int i = 0; i < 2; i++) {
            if (findBankFlowSubDirShallow(current, 1) != null) {
                return current; // 本层就有银行流水目录，视为案件根
            }
            File[] subs = current.listFiles(File::isDirectory);
            if (subs != null && subs.length == 1) {
                log.info("[resolveCaseRoot] 本层无流水目录且仅有一个子目录，疑似解压外壳，下探: " + subs[0].getAbsolutePath());
                current = subs[0];
            } else {
                break;
            }
        }
        return current;
    }

    /**
     * 在线索目录下查找银行流水子目录
     * 匹配关键词：目录名同时包含"银行"和"流水"，或包含"银行业金融机构交易流水"
     */
    private File findBankFlowSubDir(File caseDir) {
        // 第一层：现有匹配规则
        File found = findBankFlowSubDirShallow(caseDir, 1);
        if (found != null) {
            return found;
        }
        // 降级：下探一层（大数据解压后常多包一层壳），第二层命中即返回第一个
        File[] subDirs = caseDir.listFiles(File::isDirectory);
        if (subDirs == null) {
            return null;
        }
        for (File subDir : subDirs) {
            File deep = findBankFlowSubDirShallow(subDir, 2);
            if (deep != null) {
                log.info("[findBankFlowSubDir] 第二层命中: " + deep.getAbsolutePath());
                return deep;
            }
        }
        log.info("[findBankFlowSubDir] 两层均未找到匹配的子目录");
        return null;
    }

    /** 单层目录内的银行流水子目录匹配（精确优先，降级"银行"+"流水"） */
    private File findBankFlowSubDirShallow(File dir, int level) {
        File[] subDirs = dir.listFiles(File::isDirectory);
        if (subDirs == null) {
            log.info("[findBankFlowSubDir] 第" + level + "层目录下无子目录: " + dir.getAbsolutePath());
            return null;
        }

        log.info("[findBankFlowSubDir] 第" + level + "层目录: " + dir.getAbsolutePath() + "，子目录数: " + subDirs.length);

        // 优先精确匹配
        for (File subDir : subDirs) {
            String name = subDir.getName();
            log.info("[findBankFlowSubDir] 检查子目录: " + name);
            if (name.contains("银行业金融机构交易流水") || name.contains("银行流水")) {
                log.info("[findBankFlowSubDir] 精确匹配成功: " + name);
                return subDir;
            }
        }
        // 降级：包含"银行"且包含"流水"
        for (File subDir : subDirs) {
            String name = subDir.getName();
            if (name.contains("银行") && name.contains("流水")) {
                log.info("[findBankFlowSubDir] 降级匹配成功: " + name);
                return subDir;
            }
        }
        log.info("[findBankFlowSubDir] 第" + level + "层未找到匹配的子目录");
        return null;
    }

    private java.util.List<String> getSelectedNames() {
        // 人物列表模式下，返回所有已加载的名称
        return new java.util.ArrayList<>(loadedNames);
    }


    /**
     * 追加流水：选择新Excel文件/目录，合并到已有数据后重新分析
     */
    private void appendFlowData() {
        // 1. 先选银行类型
        String[] bankTypes = {"大数据查询", "建设银行批量查询", "工商银行批量查询", "招商银行批量查询", "北京银行批量查询", "农业银行批量查询"};
        String selectedBank = (String) JOptionPane.showInputDialog(this,
                "请选择流水来源的银行类型：", "银行类型选择",
                JOptionPane.QUESTION_MESSAGE, null, bankTypes, bankTypes[0]);
        if (selectedBank == null) return;

        // 2. 根据类型选路径
        JFileChooser chooser = new JFileChooser();
        String currentPath = inputDirField.getText().trim();
        if (!currentPath.isEmpty()) {
            File currentFile = new File(currentPath);
            if (currentFile.exists()) chooser.setCurrentDirectory(currentFile);
        }

        if ("大数据查询".equals(selectedBank)) {
            chooser.setDialogTitle("选择要追加的流水目录");
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        } else {
            chooser.setDialogTitle("选择要追加的流水文件或目录");
            chooser.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
            chooser.setFileFilter(new javax.swing.filechooser.FileFilter() {
                @Override
                public boolean accept(File f) {
                    return f.isDirectory()
                            || f.getName().toLowerCase().endsWith(".xlsx")
                            || f.getName().toLowerCase().endsWith(".xls")
                            || f.getName().toLowerCase().endsWith(".csv");
                }
                @Override
                public String getDescription() {
                    return "Excel/CSV文件或目录 (*.xlsx, *.xls, *.csv)";
                }
            });
        }
        int result = chooser.showOpenDialog(this);
        if (result != JFileChooser.APPROVE_OPTION) return;
        String appendPath = chooser.getSelectedFile().getAbsolutePath();

        int confirm = com.bankflow.ui.theme.UIComponents.showConfirm(this,
                "将追加 " + appendPath + " 的流水到已有数据，并重新分析。\n继续？",
                "追加流水确认");
        if (confirm != JOptionPane.OK_OPTION) {
            return;
        }

        analysisController.appendDataAndAnalyze(
                appendPath,
                selectedBank,
                String.valueOf(largeAmountThreshold),
                String.valueOf(cashTransactionThreshold),
                String.valueOf(splittingTimeThreshold),
                String.valueOf(splittingAmountThreshold),
                String.valueOf(traceDepth),
                String.valueOf(anchorThreshold),
                String.valueOf(frequentTransactionThreshold)
        );
    }

    /**
     * 名称加载完成后自动开始全量分析
     */
    private void autoStartAnalysis() {
        try {
            log.info("[autoStartAnalysis] 开始全量分析，参数: largeAmount=" + largeAmountThreshold
                    + ", cash=" + cashTransactionThreshold + ", traceDepth=" + traceDepth);
            analysisController.runAnalysisForAllPersons(
                    String.valueOf(largeAmountThreshold),
                    String.valueOf(cashTransactionThreshold),
                    String.valueOf(splittingTimeThreshold),
                    String.valueOf(splittingAmountThreshold),
                    String.valueOf(traceDepth),
                    String.valueOf(anchorThreshold),
                    String.valueOf(frequentTransactionThreshold)
            );
        } catch (Exception e) {
            log.warning("[autoStartAnalysis] 启动分析失败: " + e.getClass().getName() + " - " + e.getMessage());
            log.warning("启动分析失败：" + e.getMessage());
        }
    }

    /**
     * 手工分类调整后：用内存中已有的分类结果就地改判并刷新，
     * 不重读 Excel、不走解析缓存；只刷新当前可见页签的分类相关展示。
     */
    private void refreshManualCategoryInMemory(java.util.List<com.bankflow.model.TransactionRecord> records,
                                               String sub) {
        if (analysisController == null) return;
        if (!analysisController.refreshCurrentPersonCategory(records, sub)) {
            log.warning("[manual-category] 当前主体无法就地刷新分类，请重新分析");
            return;
        }
        AnalysisResultStore store = analysisController.getResultStore();
        visualizationPanel.refreshCategoryDerived(store.getCategorySummary(), store.getIncomeGapResult(),
                store.getConcentrationRate(), store.getConcernResult());
    }

    private void selectInputPath() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("选择案件根目录");
        String currentPath = inputDirField.getText().trim();
        if (!currentPath.isEmpty()) {
            File currentFile = new File(currentPath);
            if (currentFile.exists()) {
                chooser.setCurrentDirectory(currentFile);
            }
        }
        int result = chooser.showOpenDialog(this);
        if (result == JFileChooser.APPROVE_OPTION) {
            inputDirField.setText(chooser.getSelectedFile().getAbsolutePath());
        }
    }

    /** 汇总流水弹窗可见时以其为对话框 owner，避免模态框把主窗口带到前台盖住弹窗 */
    private java.awt.Window getSummaryDialogOwner() {
        return (visualizationPanel != null && visualizationPanel.getBankFlowAnalysisTab() != null)
                ? visualizationPanel.getBankFlowAnalysisTab().getSummaryOwnerWindow() : this;
    }

    private void openOutputDir() {
        String generatedPath = (analysisController != null) ? analysisController.getLastGeneratedPath() : null;
        if (generatedPath == null || generatedPath.isEmpty()) {
            JOptionPane.showMessageDialog(getSummaryDialogOwner(), "尚未生成Excel，请先点击「生成Excel」！", "提示", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        File dir = new File(generatedPath).getParentFile();
        if (dir != null && dir.exists()) {
            try {
                Desktop.getDesktop().open(dir);
                log.info("已打开输出目录：" + dir.getAbsolutePath());
                if (!progressDetailsLabel.getText().contains("正在")) {
                    progressDetailsLabel.setText("已打开输出目录：" + dir.getAbsolutePath());
                }
            } catch (Exception e) {
                String errorMsg = "打开目录失败：" + e.getMessage();
                JOptionPane.showMessageDialog(this, errorMsg, "错误", JOptionPane.ERROR_MESSAGE);
                log.warning(errorMsg);
                if (!progressDetailsLabel.getText().contains("正在")) {
                    progressDetailsLabel.setText(errorMsg);
                }
            }
        } else {
            String errorMsg = "目录不存在！";
            JOptionPane.showMessageDialog(this, errorMsg, "错误", JOptionPane.ERROR_MESSAGE);
            log.warning(errorMsg);
            if (!progressDetailsLabel.getText().contains("正在")) {
                progressDetailsLabel.setText(errorMsg);
            }
        }
    }


    private void initComponentReferences() {
        if (progressLogPanel != null) {
            mainProgressBar = progressLogPanel.getProgressBar();
            progressDetailsLabel = progressLogPanel.getStatusLabel();
        }
    }

    /** 弹出分析参数设置对话框 */
    private void showSettingsDialog() {
        if (settingsDialog == null) {
            settingsDialog = new AnalysisSettingsDialog(this);
        }
        settingsDialog.setVisible(true);
        if (settingsDialog.isConfirmed()) {
            largeAmountThreshold = settingsDialog.getLargeAmountThreshold();
            cashTransactionThreshold = settingsDialog.getCashTransactionThreshold();
            splittingTimeThreshold = settingsDialog.getSplittingTimeThreshold();
            splittingAmountThreshold = settingsDialog.getSplittingAmountThreshold();
            frequentTransactionThreshold = settingsDialog.getFrequentTransactionThreshold();
            traceDepth = settingsDialog.getTraceDepth();
            anchorThreshold = settingsDialog.getAnchorThreshold();
            persistAnalysisSettings();
            log.info("分析参数已更新");
        }
    }

    /** 把设置弹窗确认的阈值写回 application.properties，下次启动读回 */
    private void persistAnalysisSettings() {
        try {
            ConfigUtils.setProperty(com.bankflow.config.AppConfig.ANOMALY_LARGE_AMOUNT_THRESHOLD,
                    String.valueOf((long) largeAmountThreshold));
            ConfigUtils.setProperty(com.bankflow.config.AppConfig.CASH_ANOMALY_THRESHOLD,
                    String.valueOf((long) cashTransactionThreshold));
            ConfigUtils.setProperty(com.bankflow.config.AppConfig.SPLITTING_WINDOW_MINUTES,
                    String.valueOf(splittingTimeThreshold));
            ConfigUtils.setProperty(com.bankflow.config.AppConfig.SPLITTING_AMOUNT_THRESHOLD,
                    String.valueOf((long) splittingAmountThreshold));
            ConfigUtils.setProperty(com.bankflow.config.AppConfig.FREQUENT_TRANSACTION_THRESHOLD,
                    String.valueOf(frequentTransactionThreshold));
            ConfigUtils.setProperty(com.bankflow.config.AppConfig.FUND_FLOW_ANCHOR_THRESHOLD,
                    String.valueOf((long) anchorThreshold));
            ConfigUtils.setProperty("fundflow.trace.depth", String.valueOf(traceDepth));
        } catch (java.io.IOException e) {
            log.warn("分析参数保存到 application.properties 失败: " + e.getMessage());
        }
    }

    /** 手动生成Excel：弹窗让用户选择保存位置 */
    private void generateReportManual() {
        if (analysisController == null) return;

        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择Excel保存位置");
        String lastDirPath = ConfigUtils.getProperty(CONFIG_LAST_OUTPUT_PATH, System.getProperty("user.home"));
        File lastDir = new File(lastDirPath);
        if (lastDir.isDirectory()) {
            chooser.setCurrentDirectory(lastDir);
        }
        String defaultName = "银行流水汇总_" + new java.text.SimpleDateFormat("yyyyMMdd_HHmmss").format(new java.util.Date()) + ".xlsx";
        chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), defaultName));
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Excel文件 (*.xlsx)", "xlsx"));
        if (chooser.showSaveDialog(getSummaryDialogOwner()) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        String savePath = chooser.getSelectedFile().getAbsolutePath();
        if (!savePath.toLowerCase().endsWith(".xlsx")) {
            savePath = savePath + ".xlsx";
        }
        File targetFile = new File(savePath);
        if (targetFile.exists()) {
            int overwrite = com.bankflow.ui.theme.UIComponents.showConfirm(getSummaryDialogOwner(),
                    "文件已存在，是否覆盖？\n" + savePath, "覆盖确认");
            if (overwrite != JOptionPane.OK_OPTION) return;
        }
        // 记住保存目录，下次弹窗默认定位到此处
        File parentDir = targetFile.getParentFile();
        if (parentDir != null) {
            try {
                ConfigUtils.setProperty(CONFIG_LAST_OUTPUT_PATH, parentDir.getAbsolutePath());
            } catch (Exception ex) {
                log.warning("保存输出目录配置失败：" + ex.getMessage());
            }
        }
        // EDT 上先快照当前表格视图的可见行（筛选/排序后顺序），导出只写这些行
        int[] visibleModelRows = visualizationPanel.snapshotSummaryVisibleRowsForExport();
        analysisController.generateReportManual(targetFile.getAbsolutePath(), visibleModelRows);
    }

    private void saveLastPathsToConfig() {
        try {
            String inputPath = inputDirField.getText().trim();
            if (!inputPath.isEmpty()) {
                ConfigUtils.setProperty(CONFIG_LAST_INPUT_PATH, inputPath);
            }
        } catch (Exception e) {
            log.warning("保存路径配置失败：" + e.getMessage());
        }
    }


    private JButton createPrimaryButton(String text) {
        return UIComponents.primaryButton(text);
    }

    private JButton createSecondaryButton(String text) {
        return UIComponents.secondaryButton(text);
    }


    public void updateProgress(int progress, String message) {
        SwingUtilities.invokeLater(() -> {
            mainProgressBar.setValue(progress);
            progressDetailsLabel.setText(message);
            if (progressLogPanel != null) {
                progressLogPanel.updateProgress(progress, message);
            }
        });
    }

    @Override
    public void setProgressIndeterminate(boolean indeterminate) {
        SwingUtilities.invokeLater(() -> {
            mainProgressBar.setIndeterminate(indeterminate);
            if (progressLogPanel != null) {
                progressLogPanel.setProgressIndeterminate(indeterminate);
            }
        });
    }

    @Override
    public void appendLog(String message) {
        // 日志已通过 Logger 写入文件，UI 不再重复显示
    }

    @Override
    public void setStartButtonEnabled(boolean enabled) {
        // 开始分析按钮已移除，此方法保留但无操作
    }

    @Override
    public void setGenerateReportEnabled(boolean enabled) {
        SwingUtilities.invokeLater(() -> {
            if (visualizationPanel != null) {
                visualizationPanel.setSummaryGenerateButtonEnabled(enabled);
            }
        });
    }

    @Override
    public void setLoadNameButtonEnabled(boolean enabled) {
        SwingUtilities.invokeLater(() -> {
            loadNameBtn.setEnabled(enabled);
            // 禁用即代表后台正在处理（加载名单 / 分析），右侧显示加载态
            if (visualizationPanel != null) visualizationPanel.setAnalyzing(!enabled);
        });
    }

    @Override
    public void setAppendFlowButtonEnabled(boolean enabled) {
        SwingUtilities.invokeLater(() -> {
            appendFlowBtn.setEnabled(enabled);
        });
    }

    @Override
    public void setResumeUploadEnabled(boolean enabled) {
        SwingUtilities.invokeLater(() -> {
            if (visualizationPanel != null) visualizationPanel.setResumeUploadEnabled(enabled);
        });
    }

    @Override
    public void setStatusText(String text) {
        if (progressLogPanel != null) {
            progressLogPanel.setStatusText(text);
        } else {
            SwingUtilities.invokeLater(() -> progressDetailsLabel.setText(text));
        }
    }

    /**
     * 页签数据推送隔离：单个页签抛异常只记日志、继续推送后续页签，
     * 避免一处故障（如空指针）导致后面的页签全部拿不到数据而空白。
     */
    private static void pushTab(String tabName, Runnable push) {
        com.bankflow.util.TimingLogger.start("click.tab." + tabName);
        try {
            push.run();
        } catch (Throwable t) {
            log.warn("页签数据推送失败（已跳过，不影响其它页签）: " + tabName, t);
        } finally {
            com.bankflow.util.TimingLogger.stop("click.tab." + tabName);
        }
    }

    @Override
    public void setVisualizationData(AnalysisResultStore store) {
        Runnable apply = () -> {
            final long panelT0 = System.nanoTime();
            if (store == null || store.getTotalIncome() == null) {
                visualizationPanel.clearCharts();
                com.bankflow.util.TimingLogger.record("click.panel",
                        (System.nanoTime() - panelT0) / 1_000_000, "outcome=empty");
                return;
            }

            // 各分析主体留存的分类结果：家庭资产页非主体成员工资直接读本人这份（不重跑分类）
            java.util.Map<String, com.bankflow.analysis.TransactionCategoryAnalyzer.Summary> personSummaries =
                    new java.util.LinkedHashMap<>();
            java.util.Map<String, com.bankflow.analysis.result.PersonAnalysis> personSnapshots = store.getPersonSnapshots();
            if (personSnapshots != null) {
                for (java.util.Map.Entry<String, com.bankflow.analysis.result.PersonAnalysis> e : personSnapshots.entrySet()) {
                    if (e.getValue() != null && e.getValue().getCategorySummary() != null) {
                        personSummaries.put(e.getKey(), e.getValue().getCategorySummary());
                    }
                }
            }
            visualizationPanel.setPersonCategorySummaries(personSummaries);

            // 交易类型统计大类口径：分析层已算好，界面只透传，不在页签里重算
            pushTab("交易类型统计-大类口径", () -> visualizationPanel.setCategorySummary(
                    store.getCategorySummary()));
            pushTab("图表总览", () -> visualizationPanel.updateCharts(
                    store.getTotalIncome(),
                    store.getTotalExpense(),
                    store.getAnomalyTypeCountMap(),
                    store.getTotalTransactionCount(),
                    store.getLargeAmountCount(),
                    store.getTotalAnomalyCount(),
                    store.getHighRiskTransactionCount(),
                    store.getConcentrationRate(),
                    store.getConcernResult(),
                    store.getTargetPerson(),
                    store.getIncomeStatsMap(),
                    store.getExpenseStatsMap(),
                    store.getAccountProfileDataList(),
                    store.getLargeAmountTotal(),
                    store.getCashAnomalyTotal(),
                    store.getWithdrawAnomalyTotal(),
                    store.getRelationships(),
                    store.getFundPaths(),
                    store.getAnomalyTransactions(),
                    store.getHeaders(),
                    store.getDeduplicatedData(),
                    store.getDeduplicatedTransactions(),
                    store.getMultiSourceRelationships(),
                    store.getSubjectTransactions(),
                    store.getIncomeGapResult()
            ));

            // 多个页签共享的取值（纯 getter，不含计算），先于各推送取好
            String targetPerson = store.getTargetPerson();
            java.util.List<com.bankflow.model.PropertyRecord> allProps = store.getPropertyRecords();
            java.util.List<com.bankflow.model.VehicleRecord> allVehs = store.getVehicleRecords();

            // 传递银行账户信息（定向查询数据）到账户画像
            pushTab("账户画像-银行账户", () -> {
                if (store.getBankAccountInfoMap() != null && !store.getBankAccountInfoMap().isEmpty()) {
                    visualizationPanel.setBankAccountInfoMap(store.getBankAccountInfoMap());
                }
            });

            // 传递企业登记信息（统一社会信用代码定向查询）到综合概览信息卡
            pushTab("综合概览-企业登记", () -> visualizationPanel.setCompanyRegistrations(store.getCompanyRegistrationMap()));

            // 更新人物列表页签（左侧只用银行流水人物，Phase 1结果）
            pushTab("人物列表", () -> {
                java.util.List<String> bankFlowNames = store.getUniqueNames() != null
                        ? new java.util.ArrayList<>(store.getUniqueNames())
                        : store.getSelectedNames();
                visualizationPanel.updatePersonList(bankFlowNames);
            });

            // 设置关联人数据（人物列表页签右侧）- 每次都更新，避免切换人员时显示旧数据
            pushTab("关联人", () -> {
                java.util.Map<String, java.util.List<com.bankflow.model.CounterpartyRelation>> counterpartyRelations = store.getCounterpartyRelations();
                visualizationPanel.setCounterpartyRelations(counterpartyRelations != null ? counterpartyRelations : new java.util.HashMap<>());
            });

            // 直接传入预计算的碰撞分析结果（全局数据，不依赖当前选中人员）
            pushTab("碰撞分析", () -> {
                if (store.getCollisionResult() != null) {
                    visualizationPanel.updateCollisionResult(store.getCollisionResult());
                }
            });

            // 显示当前人员的关联人列表
            pushTab("关联人显示", () -> {
                if (targetPerson != null && !targetPerson.isEmpty()) {
                    visualizationPanel.showPersonCounterparties(targetPerson);
                }
            });

            // 设置全量目标人员信息（用于关联人详情弹窗）
            pushTab("人员信息", () -> {
                java.util.List<com.bankflow.model.PersonInfo> allPersons = store.getAllPersons();
                if (allPersons != null && !allPersons.isEmpty()) {
                    java.util.Map<String, com.bankflow.model.PersonInfo> personsMap = new java.util.LinkedHashMap<>();
                    java.util.Map<String, com.bankflow.model.PersonInfo> personsByIdCard = new java.util.LinkedHashMap<>();
                    for (com.bankflow.model.PersonInfo p : allPersons) {
                        personsMap.put(p.getName(), p);
                        if (p.getIdCard() != null && !p.getIdCard().isEmpty()) {
                            personsByIdCard.put(p.getIdCard(), p);
                        }
                    }
                    visualizationPanel.setAllPersonsMap(personsMap);
                    visualizationPanel.setAllPersonsByIdCard(personsByIdCard);
                }
            });
            
            // 提取家庭成员映射表（仅目标人员的家庭关系）
            pushTab("家庭关系", () -> {
                java.util.List<com.bankflow.model.RelationshipInfo> allRels = store.getMultiSourceRelationships();
                if (allRels != null && targetPerson != null && !targetPerson.isEmpty()) {
                    java.util.Map<String, String> familyMap = new java.util.LinkedHashMap<>();
                    String normalizedTarget = targetPerson.trim();
                    for (com.bankflow.model.RelationshipInfo rel : allRels) {
                        if ("家庭关系".equals(rel.getRelationshipType())) {
                            String fromPerson = rel.getFromPerson() != null ? rel.getFromPerson().trim() : "";
                            if (normalizedTarget.equals(fromPerson)) {
                                String toPerson = rel.getToPerson() != null ? rel.getToPerson().trim() : "";
                                if (!toPerson.isEmpty()) {
                                    String specific = rel.getDetails() != null ? String.valueOf(rel.getDetails().get("关系")) : "";
                                    if (specific.isEmpty() || "null".equals(specific)) specific = "家庭成员";
                                    familyMap.put(toPerson, specific);
                                    log.info("[家庭关系映射] " + toPerson + " → " + specific);
                                }
                            }
                        }
                    }
                    if (!familyMap.isEmpty()) {
                        log.info("[家庭关系] 构建完成: " + familyMap.size() + " 个家庭成员");
                        visualizationPanel.setFamilyMemberMap(familyMap);
                    } else {
                        log.info("[家庭关系] 无目标人员的家庭关系数据");
                        visualizationPanel.setFamilyMemberMap(new java.util.LinkedHashMap<>());
                    }
                } else {
                    log.info("[家庭关系] 跳过: allRels=" + (allRels != null ? allRels.size() : "null") + ", targetPerson=" + targetPerson);
                    visualizationPanel.setFamilyMemberMap(new java.util.LinkedHashMap<>());
                }
            });

            // 更新人物画像分析页签
            // 使用 targetPerson（用户选定的目标人员）作为主体
            pushTab("人物画像", () -> {
                java.util.List<String> subjectList = targetPerson != null && !targetPerson.isEmpty()
                    ? java.util.Collections.singletonList(targetPerson)
                    : new java.util.ArrayList<>();
                // 过滤家庭关系：只传当前目标人员的家庭关系（fromPerson == targetPerson）
                java.util.List<com.bankflow.model.RelationshipInfo> familyRels = store.getMultiSourceRelationships();
                if (familyRels != null && targetPerson != null && !targetPerson.isEmpty()) {
                    java.util.List<com.bankflow.model.RelationshipInfo> filteredFamilyRels = new java.util.ArrayList<>();
                    for (com.bankflow.model.RelationshipInfo rel : familyRels) {
                        if ("家庭关系".equals(rel.getRelationshipType()) && targetPerson.equals(rel.getFromPerson())) {
                            filteredFamilyRels.add(rel);
                        }
                    }
                    familyRels = filteredFamilyRels;
                }
                // 传递全部房产/车辆数据，由 FamilyAssetTab 按选中人员自行过滤
                visualizationPanel.setDataSourceStatuses(store.getDataSourceStatusMap());
                visualizationPanel.updateFamilyAssetPanel(subjectList, allProps, allVehs, familyRels,
                        store.getTaxIncomeRecords());
            });

            // 传递地址碰撞分析数据（按目标人员过滤）
            pushTab("地址碰撞", () -> {
                java.util.List<com.bankflow.analysis.AddressAnalyzer.AddressCollisionResult> filteredCollisions = store.getAddressCollisions();
            java.util.List<com.bankflow.model.PropertyRecord> targetProps = new java.util.ArrayList<>();
            java.util.List<com.bankflow.analysis.AddressAnalyzer.AddressEntry> targetAddresses = new java.util.ArrayList<>();
            if (targetPerson != null && !targetPerson.isEmpty()) {
                // 碰撞：只保留包含目标人员的
                if (filteredCollisions != null) {
                    java.util.List<com.bankflow.analysis.AddressAnalyzer.AddressCollisionResult> fc = new java.util.ArrayList<>();
                    for (com.bankflow.analysis.AddressAnalyzer.AddressCollisionResult c : filteredCollisions) {
                        if (c.personNames.contains(targetPerson)) fc.add(c);
                    }
                    filteredCollisions = fc;
                }
                // 房产：只保留目标人员的
                if (allProps != null) {
                    for (com.bankflow.model.PropertyRecord p : allProps) {
                        if (targetPerson.equals(p.getOwnerName())) targetProps.add(p);
                    }
                }
                // 各源地址：从 PersonInfo 中提取目标人员的地址属性
                java.util.List<com.bankflow.model.PersonInfo> personsList = store.getAllPersons();
                boolean personFound = false;
                if (personsList != null) {
                    log.info("[地址提取] allPersons.size()=" + personsList.size() + ", targetPerson='" + targetPerson + "'");
                    for (com.bankflow.model.PersonInfo person : personsList) {
                        if (targetPerson.equals(person.getName())) {
                            personFound = true;
                            java.util.Map<String, Object> attrs = person.getAttributes();
                            log.info("[地址提取] 找到匹配PersonInfo, dataSources=" + person.getDataSources()
                                    + ", attributes.keys=" + (attrs != null ? attrs.keySet() : "null"));
                            if (attrs != null) {
                                for (java.util.Map.Entry<String, Object> attr : attrs.entrySet()) {
                                    String key = attr.getKey();
                                    Object valueObj = attr.getValue();
                                    if (valueObj == null) continue;
                                    
                                    // 支持 List<String> 和 String 两种类型
                                    java.util.List<String> values = new java.util.ArrayList<>();
                                    if (valueObj instanceof java.util.List) {
                                        @SuppressWarnings("unchecked")
                                        java.util.List<Object> list = (java.util.List<Object>) valueObj;
                                        for (Object item : list) {
                                            if (item != null) values.add(item.toString());
                                        }
                                    } else {
                                        String str = valueObj.toString();
                                        if (!str.trim().isEmpty()) values.add(str);
                                    }
                                    
                                    if (key.contains("地址") || key.contains("住址") || key.contains("住所") || key.contains("户籍")) {
                                        for (String value : values) {
                                            // 清洗结构化地址拼接产生的字面量"null"残留
                                            String addrValue = value.trim().replaceAll("(?i)null", "").trim();
                                            if (addrValue.isEmpty()) continue;
                                            String addressType = com.bankflow.analysis.AddressAnalyzer.inferAddressType(key);
                                            // 来源按字段名直接映射（字段名=各解析器固定契约），复用 AddressAnalyzer 统一逻辑
                                            String source = com.bankflow.analysis.AddressAnalyzer.inferSourceFromAttributeKey(key, person.getDataSources());
                                            targetAddresses.add(new com.bankflow.analysis.AddressAnalyzer.AddressEntry(targetPerson, addrValue, source, addressType));
                                        }
                                    }
                                }
                            }
                            break;
                        }
                    }
                }
                log.info("[地址提取] personFound=" + personFound + ", targetAddresses.size()=" + targetAddresses.size());
                // 机动车地址：住所地址 + 暂住地址
                if (allVehs != null) {
                    for (com.bankflow.model.VehicleRecord v : allVehs) {
                        if (!targetPerson.equals(v.getOwnerName())) continue;
                        if (v.getAddress() != null && !v.getAddress().trim().isEmpty()) {
                            targetAddresses.add(new com.bankflow.analysis.AddressAnalyzer.AddressEntry(
                                    targetPerson, v.getAddress().trim(), "公安部机动车", "机动车住所地址"));
                        }
                        if (v.getTemporaryAddress() != null && !v.getTemporaryAddress().trim().isEmpty()) {
                            targetAddresses.add(new com.bankflow.analysis.AddressAnalyzer.AddressEntry(
                                    targetPerson, v.getTemporaryAddress().trim(), "公安部机动车", "机动车暂住地址"));
                        }
                    }
                }
            }
            visualizationPanel.setAddressCollisionData(filteredCollisions, targetProps, targetAddresses);
            });
            // 传递车牌碰撞分析数据：明细展示全部来源，碰撞按目标主体过滤
            pushTab("车牌碰撞", () -> {
                java.util.List<com.bankflow.analysis.PlateCollisionAnalyzer.PlateCollisionResult> plateCollisions =
                        store.getPlateCollisions();
                java.util.List<com.bankflow.analysis.PlateCollisionAnalyzer.PlateEntry> plateEntries =
                        store.getPlateEntries();
                if (targetPerson != null && !targetPerson.isEmpty()) {
                    String targetKey = targetPerson.replaceAll("[\\s\\u00a0\\u3000]", "");
                    java.util.List<com.bankflow.analysis.PlateCollisionAnalyzer.PlateCollisionResult> fc =
                            new java.util.ArrayList<>();
                    if (plateCollisions != null) {
                        for (com.bankflow.analysis.PlateCollisionAnalyzer.PlateCollisionResult c : plateCollisions) {
                            for (String name : c.personNames) {
                                if (name.replaceAll("[\\s\\u00a0\\u3000]", "").equals(targetKey)) {
                                    fc.add(c);
                                    break;
                                }
                            }
                        }
                    }
                    plateCollisions = fc;
                }
                // 上表与碰撞表均按当前目标人员过滤，三个来源都保留
                visualizationPanel.setPlateCollisionData(plateCollisions, plateEntries);
            });
            // 人企任职索引：全量分析时已构建，切主体时按名称查表
            pushTab("人企任职索引", () -> {
                visualizationPanel.setAffiliationIndex(
                        store.getAffiliationByPerson(), store.getAffiliationByCompany());
                visualizationPanel.setShareholderIndex(store.getShareholderByCompany());
            });

            // 更新概览页签的资产摘要（按当前分析主体过滤）
            // 企业主体时口径切换为法定代表人：企业本身多为壳，资产沉淀在法人/实控人身上
            pushTab("资产摘要", () -> {
            String legalRepName = null;
            boolean legalRepInCase = false;
            String assetOwner = targetPerson;
            if (targetPerson != null && classifyAsOrganization(targetPerson)) {
                com.bankflow.model.CompanyRegistration reg = store.getCompanyRegistrationMap()
                        .get(com.bankflow.model.CompanyRegistration.cleanName(targetPerson));
                if (reg != null && reg.getLegalRep() != null && !reg.getLegalRep().trim().isEmpty()) {
                    legalRepName = reg.getLegalRep().trim();
                    java.util.List<com.bankflow.model.PersonInfo> legalRepCheck = store.getAllPersons();
                    if (legalRepCheck != null) {
                        for (com.bankflow.model.PersonInfo pi : legalRepCheck) {
                            if (legalRepName.equals(pi.getName())) { legalRepInCase = true; break; }
                        }
                    }
                    if (legalRepInCase) assetOwner = legalRepName;
                }
            }
            int propCount = 0;
            int vehCount = 0;
            java.math.BigDecimal totalArea = java.math.BigDecimal.ZERO;
            java.util.Set<String> seenUnits = new java.util.HashSet<>();
            if (allProps != null && assetOwner != null && !assetOwner.isEmpty()) {
                for (com.bankflow.model.PropertyRecord p : allProps) {
                    if (assetOwner.equals(p.getOwnerName())) {
                        // 同一单元被房地产权/预告登记重复记录时只算一套
                        if (!seenUnits.add(p.unitKey())) continue;
                        propCount++;
                        if (p.getArea() != null) totalArea = totalArea.add(p.getArea());
                    }
                }
            }
            if (allVehs != null && assetOwner != null && !assetOwner.isEmpty()) {
                for (com.bankflow.model.VehicleRecord v : allVehs) {
                    if (assetOwner.equals(v.getOwnerName())) {
                        vehCount++;
                    }
                }
            }
            visualizationPanel.updateFamilyAssetSummary(propCount, totalArea, vehCount, legalRepName, legalRepInCase);
            });
            com.bankflow.util.TimingLogger.record("click.panel",
                    (System.nanoTime() - panelT0) / 1_000_000, "outcome=ok target=" + targetPerson);
        };
        // 切换主体时本方法已在 EDT 上，直接同步执行：若再 invokeLater，
        // 中间会插入一帧"页签已换、数据还是旧主体"的绘制，造成可见的闪烁
        if (SwingUtilities.isEventDispatchThread()) {
            apply.run();
        } else {
            SwingUtilities.invokeLater(apply);
        }
    }

    @Override
    public void setAnalysisController(AnalysisController controller) {
        this.analysisController = controller;
    }

    public static void main(String[] args) {
        com.bankflow.util.TimingLogger.start("main.startup");
        SwingUtilities.invokeLater(() -> {
            com.bankflow.util.TimingLogger.stop("main.startup");
            com.bankflow.util.TimingLogger.start("ui.init");
            try {
                com.bankflow.ui.theme.AppTheme.setup();
            } catch (Exception e) {
                log.warn("主题加载失败，回退到系统外观", e);
                try {
                    UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
                } catch (Exception ex) {
                    log.warn("无法设置外观", ex);
                }
            }
            BankFlowUI ui = new BankFlowUI();
            // 窗口首次显示时输出 firstPaint
            ui.addComponentListener(new java.awt.event.ComponentAdapter() {
                @Override
                public void componentShown(java.awt.event.ComponentEvent e) {
                    com.bankflow.util.TimingLogger.stop("ui.init");
                    com.bankflow.util.TimingLogger.stop("firstPaint");
                    ui.removeComponentListener(this);
                }
            });
            com.bankflow.util.TimingLogger.start("firstPaint");
            ui.setVisible(true);
        });
    }
}
