package com.bankflow.ui;

import com.bankflow.analysis.FundFlowAnalyzer;
import com.bankflow.annotation.AnnotationRecord;
import com.bankflow.annotation.AnnotationService;
import com.bankflow.config.ColumnNameConfig;
import com.bankflow.model.BankAccountInfo;
import com.bankflow.risk.RiskLevel;
import com.bankflow.ui.UIConstants;
import com.bankflow.ui.theme.Colors;
import com.bankflow.ui.theme.DialogStyle;
import com.bankflow.util.ColumnIndexFinder;
import com.bankflow.util.ColumnIndices;
import com.bankflow.analysis.trace.SummaryFlowTraceService;
import com.bankflow.analysis.trace.TraceColumns;
import com.bankflow.analysis.trace.TraceResult;
import com.bankflow.util.TimingLogger;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.border.EmptyBorder;
import javax.swing.border.TitledBorder;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableColumn;
import javax.swing.RowSorter.SortKey;
import javax.swing.table.TableRowSorter;
import javax.swing.SwingConstants;
import java.awt.*;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.NumberFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.IntPredicate;
import java.util.stream.Collectors;

import static com.bankflow.ui.visualization.TabUIHelper.*;

/**
 * 汇总流水面板 - 管理汇总流水数据展示、筛选、高亮、核查标注及资金追踪
 * （从 BankFlowAnalysisTab 提取，作为独立弹窗使用）
 */
public class SummaryFlowPanel extends JPanel {

    // ======== 汇总流水 ========
    private JFrame summaryFlowDialog; // 汇总流水窗口（使用JFrame以支持最大化）
    private JTable summaryFlowTable;
    private JScrollPane summaryMainScroll; // 汇总流水主表格滚动区
    private SummaryTableModel summaryFlowTableModel;
    private TableRowSorter<SummaryTableModel> summarySorter;
    private int summaryHighlightRow = -1; // 穿透高亮的行号（-1表示无）
    private int summaryLastClickedModelRow = -1; // 用户最后点击的行（独立于表格选中状态，防止点击筛选框后丢失）
    private Map<Integer, String> anomalyRowRiskMap = new HashMap<>(); // 汇总流水异常行风险等级Map（行号→最高风险等级）
    private JPanel anomalyLegendPanel; // 异常交易颜色图例面板
    // 筛选组件
    private JTextField summaryKeywordField, summaryMinAmountField, summaryMaxAmountField;
    private JTextField summaryStartDateField, summaryEndDateField;
    private int summaryAmountColIndex = -1; // 金额列索引
    private int summaryTimeColIndex = -1;    // 时间列索引
    private int summaryDebitCreditColIndex = -1; // 借贷标志列索引
    private int summaryNameColIndex = -1;    // 姓名列索引（可见列）
    private int summaryCounterpartyAcctColIndex = -1; // 对方账号列索引（可见列）
    private int summaryCounterpartyNameColIndex = -1; // 对方名称列索引（可见列，用于提取理财产品代码）
    private int summaryAccountColIndex = -1;          // 本人账号列索引（可见列）
    private int summaryCardColIndex = -1;             // 本方卡号列索引（可见列，与账号列互补匹配）
    private int summaryPreviousAccountColIndex = -1;  // 曾用账号列索引（原始列索引，非可见列，因该列被隐藏）
    private int summaryTradeSummaryColIndex = -1; // 交易摘要列索引（可见列）
    private int summaryTradeTypeColIndex = -1;   // 交易类型列索引（可见列）
    // 资金追踪用的原始列索引（与 deduplicatedData 表头一致，不随隐藏列变化）
    private int rawNameColIndex = -1;
    private int rawAccountColIndex = -1;
    private int rawCardColIndex = -1;
    private int rawCounterpartyAcctColIndex = -1;
    private int rawCounterpartyNameColIndex = -1;
    private int rawTimeColIndex = -1;
    private int rawAmountColIndex = -1;
    private int rawTradeSummaryColIndex = -1;
    private int rawTradeTypeColIndex = -1;
    private int rawDebitCreditColIndex = -1;
    private JLabel summaryStatsLabel; // 筛选金额统计标签（高亮条件行）
        
    // 资金追踪状态
    private Set<Integer> tracePathRows = new HashSet<>();      // 追踪路径中的行（全部步骤）
    private int traceStartRow = -1;                            // 追踪起始行
    private String traceDirection = null;                      // "forward" 或 "backward"
    private JLabel tracePathLabel;                             // 路径摘要标签
    private List<Integer> traceSortedPath = new ArrayList<>(); // 按时间排序的路径步骤
    private int traceCurrentStepIndex = 0;                     // 当前步骤索引（Enter键推进）
    private int lastStepCandidateCount = 0;                   // 上一步的候选数（多分支标注）
    private boolean traceHasLoop = false;                      // 路径中是否检测到账号循环
    private Set<Integer> previousAccountMatchedRows = new HashSet<>(); // 通过曾用账号匹配到的行（用于UI显示账号变更提示）
    private SwingWorker<Void, Void> traceWorker;                 // 资金追踪后台任务（新追踪/数据重建时取消）
    private SummaryFlowTraceService traceService;                // 资金追踪服务（按数据版本重建，内部缓存匹配索引）
    private int traceServiceVersion = -1;                        // 服务对应的数据版本号
    private TraceColumns traceColumns;                           // 追踪用原始列索引
    private SwingWorker<Void, Object[][]> summaryLoadWorker;     // 汇总流水分批加载任务（切换数据时取消）
    private JPanel summaryFilterContainer;                      // 筛选区容器（供追踪标签显隐时调整 vgap）
    // Excel风格列筛选行
    private JPanel summaryColumnFilterPanel;
    private List<JComponent> summaryColumnFilterComponents = new ArrayList<>();
    // 列宽同步监听器需跟随 ColumnModel 变化重新挂载（数据重建会替换 ColumnModel）
    private javax.swing.table.TableColumnModel summarySyncedColumnModel = null;
    private final javax.swing.event.TableColumnModelListener summaryColumnSyncListener = new javax.swing.event.TableColumnModelListener() {
        @Override public void columnAdded(javax.swing.event.TableColumnModelEvent e) { syncColumnFilterPositions(); }
        @Override public void columnRemoved(javax.swing.event.TableColumnModelEvent e) { syncColumnFilterPositions(); }
        @Override public void columnMoved(javax.swing.event.TableColumnModelEvent e) { syncColumnFilterPositions(); }
        @Override public void columnMarginChanged(javax.swing.event.ChangeEvent e) { syncColumnFilterPositions(); }
        @Override public void columnSelectionChanged(javax.swing.event.ListSelectionEvent e) { }
    };
    private java.awt.Window summaryFocusListenerOwner = null; // 已挂焦点监听的窗口，避免重复累积
    private boolean summaryHighlightActive = false; // 顶部高亮条件是否激活
    private int summaryHighlightNavIndex = -1; // 高亮定位当前命中序号（-1未定位）
    private String summaryHighlightCondKey = null; // 上次高亮条件指纹（条件不变时再次触发=跳下一处）
    private String summaryFilterCondKey = null;    // 上次列筛选条件指纹（全空/未变时跳过重装 RowFilter）
    private Set<Integer> summarySourceRowFilter = null; // 关系行穿透：只显示这些原始行号（null=不启用）
    // 汇总流水操作按钮（回调由外部设置）
    private JButton summaryGenerateBtn;
    private JButton summaryOpenDirBtn;
    private Runnable generateCallback;
    private Runnable openDirCallback;

    // 核查标注：模型行 -> 标注缓存（doUpdateSummaryFlow 末尾重建，渲染时直接取用避免拼指纹）
    private AnnotationRecord[] summaryRowAnnotations = new AnnotationRecord[0];
    // 数据版本号：每次 update() 递增，供后台的标注重建任务检查，防止旧结果覆盖新数据
    private volatile int summaryDataVersion = 0;
    // 标注变更版本号：后台重建期间用户手动改过标注时递增，旧缓存结果作废重算
    private volatile int annotationMutationVersion = 0;
    // 金额统计版本号：每次请求递增，后台算完后仅版本未变才允许贴到 EDT
    private volatile int summaryStatsVersion = 0;
    // 金额统计请求指纹：同一口径（数据版本/行数/可见数/列/高亮条件）重复调用不重复计算
    private volatile String summaryStatsPendingKey = null;

    // 标注指纹重建专用后台线程（单线程串行，避免多次切换时并发跑多份 947k 行）
    private static final ExecutorService ANNOTATION_REBUILD_EXECUTOR =
            Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "annotation-rebuild");
                t.setDaemon(true);
                // 原 MIN_PRIORITY 在 4 线程分析 + 扫描同时跑时会被压到残渣（实测慢 10.2×）
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });

    // 汇总金额统计专用单线程：与标注重建分开，避免统计排在 30s 标注重建之后再等一次
    private static final ExecutorService SUMMARY_STATS_EXECUTOR =
            Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "summary-stats");
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });

    // 数据
    private List<List<String>> deduplicatedData;
    private List<String> dataHeaders;

    static final class SummaryTableModel extends AbstractTableModel {
        private List<List<String>> data = Collections.emptyList();
        private List<String> headers = Collections.emptyList();
        private int[] visibleColumns = new int[0];

        void setData(List<List<String>> data, List<String> headers, int[] visibleColumns) {
            this.data = data != null ? data : Collections.emptyList();
            this.headers = headers != null ? headers : Collections.emptyList();
            this.visibleColumns = visibleColumns != null ? visibleColumns : new int[0];
            fireTableStructureChanged();
        }

        void clear() {
            setData(Collections.emptyList(), Collections.emptyList(), new int[0]);
        }

        @Override
        public int getRowCount() {
            return Math.max(0, data.size() - 1);
        }

        @Override
        public int getColumnCount() {
            return visibleColumns.length;
        }

        @Override
        public String getColumnName(int column) {
            return column >= 0 && column < headers.size() ? headers.get(column) : super.getColumnName(column);
        }

        @Override
        public Object getValueAt(int row, int column) {
            if (row < 0 || row >= getRowCount() || column < 0 || column >= visibleColumns.length) return "";
            List<String> sourceRow = data.get(row + 1);
            if (sourceRow == null) return "";
            int sourceColumn = visibleColumns[column];
            if (sourceColumn < 0 || sourceColumn >= sourceRow.size()) return "";
            String value = sourceRow.get(sourceColumn);
            return value != null ? value : "";
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    }

    // ======== 以下为从 BankFlowAnalysisTab 原文提取的代码 ========
    public SummaryFlowPanel() {
        setLayout(new BorderLayout(10, 0));
        // 底部内边距收紧：底部就是"异常行字体色"图例行，10px 显空
        setBorder(new EmptyBorder(10, 10, 4, 10));
        setBackground(PAGE_BG);

        // ======== 顶部操作栏（无内部标题，外层窗口标题已显示"汇总流水"） ========
        JPanel topBar = new JPanel(new BorderLayout());
        topBar.setBackground(PAGE_BG);

        // 左侧：异常风险字体色图例
        JPanel topLeftPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        topLeftPanel.setOpaque(false);
        topLeftPanel.add(createTopBarLegendPanel());
        topBar.add(topLeftPanel, BorderLayout.WEST);

        JPanel topRightPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        topRightPanel.setOpaque(false);

        JLabel countLabel = new JLabel("共 0 笔");
        countLabel.setFont(SMALL_FONT);
        countLabel.setForeground(TEXT_SECONDARY);
        topRightPanel.add(countLabel);

        // 核查标注统计：已核查 N｜关注 N｜重点 N｜排除 N
        JLabel annotationStatsLabel = new JLabel("");
        annotationStatsLabel.setFont(SMALL_FONT);
        annotationStatsLabel.setForeground(TEXT_SECONDARY);
        annotationStatsLabel.setVisible(false);
        topRightPanel.add(annotationStatsLabel);

        summaryGenerateBtn = com.bankflow.ui.theme.UIComponents.primaryButton("生成 Excel");
        summaryGenerateBtn.setFont(SMALL_FONT);
        summaryGenerateBtn.setEnabled(false);
        summaryGenerateBtn.addActionListener(e -> { if (generateCallback != null) generateCallback.run(); });
        topRightPanel.add(summaryGenerateBtn);

        summaryOpenDirBtn = com.bankflow.ui.theme.UIComponents.secondaryButton("打开目录");
        summaryOpenDirBtn.setFont(SMALL_FONT);
        summaryOpenDirBtn.addActionListener(e -> { if (openDirCallback != null) openDirCallback.run(); });
        topRightPanel.add(summaryOpenDirBtn);

        topBar.add(topRightPanel, BorderLayout.EAST);
        add(topBar, BorderLayout.NORTH);

        // ======== 筛选区（现代浅灰单行一栏，无分组标题） ========
        // 默认 vgap=0：NORTH 的追踪摘要标签隐藏时不会多出一条空行；显示追踪时再动态加回
        summaryFilterContainer = new JPanel(new BorderLayout(0, 0));
        summaryFilterContainer.setOpaque(false);
        // 独立构造：不依赖 createFilterGroup，避免 TabUIHelper 共享方法变动影响这里。
        // 外层 BorderLayout + 内层 FlowLayout：统计标签固定在行尾（EAST），
        // 窗口再窄也不会被 FlowLayout 挤到下一行
        JPanel filterGroupPanel = new JPanel(new BorderLayout(8, 0));
        filterGroupPanel.setBackground(UIConstants.SECTION_BG);
        filterGroupPanel.setBorder(BorderFactory.createCompoundBorder(
            new com.bankflow.ui.theme.RoundedLineBorder(BORDER_LIGHT, UIConstants.RADIUS_SM),
            BorderFactory.createEmptyBorder(4, UIConstants.SPACING_MD, 4, UIConstants.SPACING_MD)
        ));
        JPanel filterPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        filterPanel.setOpaque(false);
        filterGroupPanel.add(filterPanel, BorderLayout.CENTER);

        // 筛选金额统计标签（纯文字，固定在高亮条件行行尾，不换行、无底色）
        summaryStatsLabel = new JLabel("");
        summaryStatsLabel.setFont(SMALL_FONT);
        summaryStatsLabel.setForeground(UIConstants.PROFILE_BLUE_FG);
        summaryStatsLabel.setVisible(false);
        filterGroupPanel.add(summaryStatsLabel, BorderLayout.EAST);

        filterPanel.add(new JLabel("关键词：") {{ setFont(LABEL_FONT); }});
        summaryKeywordField = new JTextField(12);
        summaryKeywordField.setFont(LABEL_FONT);
        filterPanel.add(summaryKeywordField);

        filterPanel.add(new JLabel("金额(元)：") {{ setFont(LABEL_FONT); }});
        summaryMinAmountField = new JTextField(7);
        summaryMinAmountField.setFont(LABEL_FONT);
        filterPanel.add(summaryMinAmountField);
        filterPanel.add(new JLabel("~") {{ setFont(LABEL_FONT); }});
        summaryMaxAmountField = new JTextField(7);
        summaryMaxAmountField.setFont(LABEL_FONT);
        filterPanel.add(summaryMaxAmountField);

        filterPanel.add(new JLabel("时间：") {{ setFont(LABEL_FONT); }});
        summaryStartDateField = new JTextField(9);
        summaryStartDateField.setFont(LABEL_FONT);
        summaryStartDateField.setToolTipText("格式：yyyy-MM-dd");
        filterPanel.add(summaryStartDateField);
        filterPanel.add(new JLabel("~") {{ setFont(LABEL_FONT); }});
        summaryEndDateField = new JTextField(9);
        summaryEndDateField.setFont(LABEL_FONT);
        summaryEndDateField.setToolTipText("格式：yyyy-MM-dd");
        filterPanel.add(summaryEndDateField);

        JButton filterBtn = com.bankflow.ui.theme.UIComponents.primaryButton("高亮定位");
        filterBtn.setFont(SMALL_FONT);
        filterBtn.setToolTipText("按关键词/金额/时间高亮匹配行并定位；Enter跳下一处，Backspace跳上一处（循环）");
        filterBtn.addActionListener(e -> applySummaryHighlightAndLocate());
        filterPanel.add(filterBtn);

        // 任意高亮输入框回车即触发：条件变化定位第一处，条件不变跳下一处
        java.awt.event.ActionListener highlightEnter = e -> applySummaryHighlightAndLocate();
        summaryKeywordField.addActionListener(highlightEnter);
        summaryMinAmountField.addActionListener(highlightEnter);
        summaryMaxAmountField.addActionListener(highlightEnter);
        summaryStartDateField.addActionListener(highlightEnter);
        summaryEndDateField.addActionListener(highlightEnter);

        JButton clearBtn = com.bankflow.ui.theme.UIComponents.textButton("清除条件");
        clearBtn.setFont(SMALL_FONT);
        clearBtn.addActionListener(e -> clearSummaryFilters());
        filterPanel.add(clearBtn);

        summaryFilterContainer.add(filterGroupPanel, BorderLayout.CENTER);

        // 追踪路径摘要标签（位于高亮条件框上方）
        tracePathLabel = new JLabel("");
        tracePathLabel.setFont(SMALL_FONT);
        tracePathLabel.setForeground(UIConstants.PROFILE_BLUE_FG);
        tracePathLabel.setOpaque(true);
        tracePathLabel.setBackground(UIConstants.TAG_BLUE_BG);
        tracePathLabel.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        setTracePathLabelVisible(false);
        summaryFilterContainer.add(tracePathLabel, BorderLayout.NORTH);

        add(summaryFilterContainer, BorderLayout.SOUTH);

        // ======== 表格区（圆角卡片，与其他页签统一） ========
        JPanel tableContainer = new JPanel(new BorderLayout(0, 0));
        tableContainer.setBackground(CARD_BG);
        tableContainer.setBorder(new com.bankflow.ui.theme.RoundedLineBorder(BORDER_LIGHT, UIConstants.RADIUS_MD));

        // 表格
        summaryFlowTableModel = new SummaryTableModel();
        // 表头由外部 headerPanel 统一管理（表头在上、列筛选行紧贴其下）。
        // 若不阻止，JTable.addNotify() 会调用 configureEnclosingScrollPane()，
        // 内部执行 scroll.setColumnHeaderView(getTableHeader()) 把表头抢进主 JScrollPane，
        // 导致 headerPanel 顶部空出一条与表头等高的空白带、表头反而落到列筛选行下方。
        summaryFlowTable = new JTable(summaryFlowTableModel) {
            @Override
            protected void configureEnclosingScrollPane() {
                // 禁止 JScrollPane 接管表头，保持表头留在 headerPanel 中
            }
        };
        com.bankflow.ui.theme.UIComponents.styleTable(summaryFlowTable);
        summaryFlowTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        summaryFlowTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);

        summarySorter = new TableRowSorter<SummaryTableModel>(summaryFlowTableModel) {
            @Override
            public void toggleSortOrder(int column) {
                java.util.List<SortKey> keys = new java.util.ArrayList<>(getSortKeys());
                int index = -1;
                for (int i = 0; i < keys.size(); i++) {
                    if (keys.get(i).getColumn() == column) {
                        index = i;
                        break;
                    }
                }
                if (index == -1) {
                    keys.add(0, new SortKey(column, SortOrder.ASCENDING));
                } else if (keys.get(index).getSortOrder() == SortOrder.ASCENDING) {
                    keys.set(index, new SortKey(column, SortOrder.DESCENDING));
                } else {
                    keys.remove(index); // 降序状态下再次点击 → 取消排序，恢复原始顺序
                }
                setSortKeys(keys);
            }
        };
        summaryFlowTable.setRowSorter(summarySorter);

        // 默认渲染器：交替行色 + 穿透高亮 + 异常交易风险等级高亮 + 条件高亮
        summaryFlowTable.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value,
                    boolean isSelected, boolean hasFocus, int row, int column) {
                Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                int modelRow = summaryFlowTable.convertRowIndexToModel(row);
                applySummaryRowStyle(c, modelRow, isSelected);
                return c;
            }
        });

        // 右键菜单
        setupSummaryContextMenu();

        // Excel风格列筛选行
        summaryColumnFilterPanel = new JPanel();
        summaryColumnFilterPanel.setLayout(null);
        summaryColumnFilterPanel.setBackground(UIConstants.PAGE_BG);
        summaryColumnFilterPanel.setPreferredSize(new Dimension(0, 28));

        // 主表格JScrollPane（先声明，供headerPanel引用）
        JScrollPane scroll = new JScrollPane(summaryFlowTable);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(Color.WHITE);
        scroll.setBackground(CARD_BG);
        summaryMainScroll = scroll;
        // 视口高度变化时无需处理：表格底部按常规截断显示（与其他表格一致）

        // 表头+筛选行放入独立面板，重写getPreferredSize返回表格列总宽度，确保筛选行能跟随水平滚动
        JTableHeader colHeader = summaryFlowTable.getTableHeader();
        JPanel headerPanel = new JPanel(new BorderLayout()) {
            @Override
            public Dimension getPreferredSize() {
                // 使用表格列总宽度，确保headerScroll可以水平滚动
                int w = summaryFlowTable.getColumnModel().getTotalColumnWidth();
                int h = colHeader.getPreferredSize().height;
                return new Dimension(Math.max(w, 100), h + 28);
            }
        };
        headerPanel.add(colHeader, BorderLayout.CENTER);
        headerPanel.add(summaryColumnFilterPanel, BorderLayout.SOUTH);

        // 表头区域用独立JScrollPane包裹（隐藏滚动条，由主表格驱动滚动）
        JScrollPane headerScroll = new JScrollPane(headerPanel);
        headerScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        headerScroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_NEVER);
        headerScroll.setBorder(null);

        // 同步水平滚动：表格滚动 → 表头同步
        scroll.getHorizontalScrollBar().addAdjustmentListener(e ->
            headerScroll.getHorizontalScrollBar().setValue(e.getValue()));

        // 上方表头区域 + 下方表格区域
        JPanel tableScrollPane = new JPanel(new BorderLayout(0, 0));
        tableScrollPane.add(headerScroll, BorderLayout.NORTH);
        tableScrollPane.add(scroll, BorderLayout.CENTER);

        tableContainer.add(tableScrollPane, BorderLayout.CENTER);

        add(tableContainer, BorderLayout.CENTER);
        putClientProperty("countLabel", countLabel);
        putClientProperty("annotationStatsLabel", annotationStatsLabel);
    }

    /**
     * 应用汇总流水列筛选（仅列筛选行条件，不再包含顶部高亮条件）
     */
    private void applySummaryFilter() {
        if (summarySorter == null) return;

        String condKey = summaryFilterCondKey(summaryColumnFilterComponents, tracePathRows);
        boolean bySourceRows = summarySourceRowFilter != null && !summarySourceRowFilter.isEmpty();
        if (bySourceRows) {
            List<Integer> rows = new ArrayList<>(summarySourceRowFilter);
            Collections.sort(rows);
            condKey = (condKey.isEmpty() ? "" : condKey + "|") + "src:" + rows;
            if (!condKey.equals(summaryFilterCondKey) || summarySorter.getRowFilter() == null) {
                summarySorter.setRowFilter(buildSummaryRowFilter(summaryColumnFilterComponents,
                        tracePathRows, summarySourceRowFilter));
            }
            summaryFilterCondKey = condKey;
        } else {
            installSummaryFilter(summarySorter, summaryColumnFilterComponents, tracePathRows,
                    condKey, summaryFilterCondKey);
            summaryFilterCondKey = condKey;
        }

        updateSummaryCountLabel();
        // 追踪激活时不执行 scrollToSummaryTargetRow，由 scrollToCurrentTraceStep 处理焦点
        if (tracePathRows.isEmpty()) {
            scrollToSummaryTargetRow();
        }
        // 金额统计已改为后台计算（requestSummaryStats 由 updateSummaryCountLabel 触发），此处不再重复排队
    }

    /**
     * 条件指纹：追踪路径优先；否则按各列筛选控件的值拼接。
     * 全空（无追踪且所有输入框为空/下拉为"全部"）时返回空串，调用方据此跳过安装 RowFilter。
     */
    static String summaryFilterCondKey(List<JComponent> components, Set<Integer> traceRows) {
        if (traceRows != null && !traceRows.isEmpty()) {
            List<Integer> rows = new ArrayList<>(traceRows);
            Collections.sort(rows);
            return "trace|" + rows;
        }
        StringBuilder sb = new StringBuilder();
        boolean any = false;
        if (components != null) {
            for (JComponent comp : components) {
                String value = "";
                if (comp instanceof JTextField) {
                    value = ((JTextField) comp).getText().trim();
                } else if (comp instanceof JComboBox) {
                    Object selected = ((JComboBox<?>) comp).getSelectedItem();
                    value = selected == null ? "" : selected.toString();
                    if ("--全部--".equals(value) || "--All--".equals(value)) value = "";
                }
                if (!value.isEmpty()) any = true;
                sb.append(value.length()).append(':').append(value).append('|');
            }
        }
        return any ? sb.toString() : "";
    }

    /**
     * 安装/移除列筛选，返回 true 表示本次真正调用了 setRowFilter（便于测试与诊断）。
     * 全空条件且当前无过滤器时直接返回，避免 94 万行 × 17 列的全量 getValueAt（实测约 13s）。
     */
    static <M extends AbstractTableModel> boolean installSummaryFilter(TableRowSorter<M> sorter,
                                        List<JComponent> components, Set<Integer> traceRows,
                                        String condKey, String lastCondKey) {
        if (condKey == null || condKey.isEmpty()) {
            if (sorter.getRowFilter() != null) {
                sorter.setRowFilter(null); // 有条件→无条件的唯一一次全量恢复
                return true;
            }
            return false; // 本来就是无筛选状态，setRowFilter(null) 也会早退，这里直接跳过
        }
        if (condKey.equals(lastCondKey) && sorter.getRowFilter() != null) {
            return false; // 条件没变且过滤器已装，无需重复安装（数据重建时 sorter 会自行 refilter）
        }
        sorter.setRowFilter(buildSummaryRowFilter(components, traceRows));
        return true;
    }

    /** 按当前列筛选值与追踪路径构造 RowFilter（逻辑与原匿名类完全一致） */
    static <M extends AbstractTableModel> RowFilter<M, Integer> buildSummaryRowFilter(List<JComponent> components,
                                                                      Set<Integer> traceRows) {
        return buildSummaryRowFilter(components, traceRows, null);
    }

    /** 同上，额外按原始明细行号集合过滤（关系行穿透用，名称不参与匹配） */
    static <M extends AbstractTableModel> RowFilter<M, Integer> buildSummaryRowFilter(List<JComponent> components,
                                                                      Set<Integer> traceRows,
                                                                      Set<Integer> sourceRows) {
        return new RowFilter<M, Integer>() {
            @Override
            public boolean include(Entry<? extends M, ? extends Integer> entry) {
                int modelRow = entry.getIdentifier();
                M model = entry.getModel();

                // 关系行穿透：只显示该对手方对应的原始明细行
                if (sourceRows != null && !sourceRows.isEmpty() && !sourceRows.contains(modelRow)) {
                    return false;
                }

                // 追踪路径过滤：追踪激活时只显示路径中的行
                if (traceRows != null && !traceRows.isEmpty() && !traceRows.contains(modelRow)) {
                    return false;
                }

                // 列筛选行条件（AND组合）
                for (int c = 0; c < components.size() && c < model.getColumnCount(); c++) {
                    JComponent comp = components.get(c);
                    Object cellVal = model.getValueAt(modelRow, c);
                    String cellStr = (cellVal != null) ? cellVal.toString().trim() : "";

                    if (comp instanceof JTextField) {
                        String filterText = ((JTextField) comp).getText().trim();
                        if (!filterText.isEmpty()) {
                            // 引号包裹时精确匹配，否则模糊匹配
                            if (filterText.startsWith("\"") && filterText.endsWith("\"") && filterText.length() >= 2) {
                                String exact = filterText.substring(1, filterText.length() - 1);
                                if (!cellStr.equals(exact)) return false;
                            } else if (!cellStr.toLowerCase().contains(filterText.toLowerCase())) {
                                return false;
                            }
                        }
                    } else if (comp instanceof JComboBox) {
                        String selected = (String) ((JComboBox<?>) comp).getSelectedItem();
                        if (selected != null && !selected.equals("--全部--") && !selected.isEmpty()) {
                            if (!cellStr.contains(selected)) return false;
                        }
                    }
                }

                return true;
            }
        };
    }

    /**
     * 筛选/高亮后滚动到用户最近点击/导航的行
     * 使用 invokeLater 确保在表格视图更新完成后再滚动
     */
    private void scrollToSummaryTargetRow() {
        int targetModelRow = summaryLastClickedModelRow;
        if (targetModelRow < 0 || targetModelRow >= summaryFlowTableModel.getRowCount()) return;
        SwingUtilities.invokeLater(() -> {
            int viewRow = summaryFlowTable.convertRowIndexToView(targetModelRow);
            if (viewRow >= 0) {
                summaryFlowTable.scrollRectToVisible(summaryFlowTable.getCellRect(viewRow, 0, true));
                summaryFlowTable.setRowSelectionInterval(viewRow, viewRow);
                summaryFlowTable.requestFocusInWindow();
            }
        });
    }

    /**
     * 应用顶部高亮条件：检查是否有高亮条件，更新标志并刷新渲染器
     */
    private void applySummaryHighlight() {
        String keyword = summaryKeywordField.getText().trim();
        String minAmt = summaryMinAmountField.getText().trim();
        String maxAmt = summaryMaxAmountField.getText().trim();
        String startDate = summaryStartDateField.getText().trim();
        String endDate = summaryEndDateField.getText().trim();
        summaryHighlightActive = !keyword.isEmpty() || !minAmt.isEmpty() || !maxAmt.isEmpty()
                || !startDate.isEmpty() || !endDate.isEmpty();
        updateSummaryCountLabel();
        summaryFlowTable.repaint();
    }

    /**
     * 更新右上角笔数标签：总数 + 列筛选后可见数 + 高亮命中数
     */
    private void updateSummaryCountLabel() {
        JLabel countLabel = (JLabel) this.getClientProperty("countLabel");
        if (countLabel == null) return;
        int total = summaryFlowTableModel.getRowCount();
        int visible = summaryFlowTable.getRowCount();
        StringBuilder sb = new StringBuilder("共 ").append(total).append(" 笔");
        if (visible < total) sb.append("，筛选后 ").append(visible).append(" 笔");
        if (summaryHighlightActive) {
            int hits = 0;
            for (int vr = 0; vr < visible; vr++) {
                if (isSummaryRowMatch(summaryFlowTable.convertRowIndexToModel(vr))) hits++;
            }
            sb.append("，命中高亮 ").append(hits).append(" 笔");
            if (summaryHighlightNavIndex >= 0 && hits > 0) {
                sb.append("（第 ").append(summaryHighlightNavIndex + 1).append("/").append(hits)
                  .append(" 处，Enter/Backspace 跳转）");
            }
        }
        countLabel.setText(sb.toString());
        requestSummaryStats();
    }

    /**
     * 请求刷新筛选金额统计标签（只算一次、移出 EDT）：
     * EDT 侧只快照「可见行 → 模型行」映射与高亮条件，后台累加收入/支出/净额，
     * 回 EDT 时校验版本与 model 行数，过期结果直接丢弃。
     */
    private void requestSummaryStats() {
        if (summaryStatsLabel == null || summaryFlowTableModel == null || summaryFlowTable == null) return;
        if (summaryAmountColIndex < 0 || summaryDebitCreditColIndex < 0) {
            summaryStatsLabel.setVisible(false);
            return;
        }
        final int total = summaryFlowTableModel.getRowCount();
        final int visible = summaryFlowTable.getRowCount();
        if (visible == 0 || total == 0) {
            summaryStatsLabel.setVisible(false);
            return;
        }
        final boolean highlight = summaryHighlightActive;
        final HighlightCond cond = highlight ? captureHighlightCond() : null;
        final int[] modelRows = snapshotVisibleModelRows(visible, total);
        // 口径指纹：数据版本 + 行数 + 可见数 + 列索引 + 列筛选条件 + 高亮条件
        // （仅按可见数去重会漏掉「不同筛选、同一可见数」的情况，导致贴出上一口径的金额）
        final String key = summaryDataVersion + "|" + total + "|" + visible + "|"
                + summaryAmountColIndex + "|" + summaryDebitCreditColIndex + "|"
                + (summaryFilterCondKey == null ? "-" : summaryFilterCondKey) + "|"
                + (highlight ? cond.key() : "-");
        if (key.equals(summaryStatsPendingKey)) return; // 同一口径已算过/正在算，不重复
        summaryStatsPendingKey = key;
        final int version = ++summaryStatsVersion;
        final int amountCol = summaryAmountColIndex;
        final int dcCol = summaryDebitCreditColIndex;
        final int timeCol = summaryTimeColIndex;
        final SummaryTableModel model = summaryFlowTableModel;
        SUMMARY_STATS_EXECUTOR.execute(() -> {
            TimingLogger.start("summary.stats");
            double income = 0, expense = 0;
            boolean stale = false;
            try {
                for (int vr = 0; vr < visible; vr++) {
                    if (version != summaryStatsVersion) { stale = true; break; }
                    int modelRow = (modelRows == null) ? vr : modelRows[vr];
                    // 高亮激活时只统计匹配行，口径与原来的 EDT 同步实现一致
                    if (highlight && !isSummaryRowMatch(model, modelRow, amountCol, timeCol, cond)) continue;
                    Object dcVal = model.getValueAt(modelRow, dcCol);
                    Object amtVal = model.getValueAt(modelRow, amountCol);
                    if (dcVal == null || amtVal == null) continue;
                    String dc = dcVal.toString().trim();
                    double amt = parseAmountDouble(amtVal.toString());
                    if (Double.isNaN(amt)) continue;
                    if (dc.contains("进")) {
                        income += amt;
                    } else if (dc.contains("出")) {
                        expense += amt;
                    }
                }
            } catch (RuntimeException e) {
                stale = true; // 数据正在被替换，本次结果不可用
            }
            TimingLogger.stop("summary.stats", "rows=" + visible + " total=" + total
                    + (highlight ? " highlight=1" : "") + (stale ? " stale" : ""));
            if (stale || version != summaryStatsVersion) {
                if (key.equals(summaryStatsPendingKey)) summaryStatsPendingKey = null;
                return;
            }
            final double fIncome = income;
            final double fExpense = expense;
            SwingUtilities.invokeLater(() -> {
                if (!summaryStatsResultUsable(version, summaryStatsVersion, total,
                        summaryFlowTableModel == null ? -1 : summaryFlowTableModel.getRowCount())) {
                    return;
                }
                TimingLogger.start("summary.stats.apply");
                java.text.DecimalFormat df = new java.text.DecimalFormat("#,##0.00");
                summaryStatsLabel.setText("收入合计: " + df.format(fIncome)
                        + "  支出合计: " + df.format(fExpense)
                        + "  净额: " + df.format(fIncome - fExpense));
                summaryStatsLabel.setVisible(true);
                TimingLogger.stop("summary.stats.apply", "rows=" + visible);
            });
        });
    }

    /** 统计结果是否仍可贴标签：版本未变且 model 行数未变（数据/条件/行数三重校验） */
    static boolean summaryStatsResultUsable(int version, int currentVersion, int rowCount, int currentRowCount) {
        return version == currentVersion && rowCount == currentRowCount;
    }

    /** 可见行 → 模型行映射；无筛选且无排序时返回 null，表示恒等映射（后台直接按行号遍历） */
    private int[] snapshotVisibleModelRows(int visible, int total) {
        if (visible == total && summarySorter != null
                && summarySorter.getRowFilter() == null && summarySorter.getSortKeys().isEmpty()) {
            return null;
        }
        int[] rows = new int[visible];
        for (int vr = 0; vr < visible; vr++) {
            rows[vr] = summaryFlowTable.convertRowIndexToModel(vr);
        }
        return rows;
    }

    /** 顶部高亮条件快照：后台线程不能直接读 Swing 组件 */
    private HighlightCond captureHighlightCond() {
        return new HighlightCond(summaryKeywordField.getText().trim(),
                summaryMinAmountField.getText().trim(), summaryMaxAmountField.getText().trim(),
                summaryStartDateField.getText().trim(), summaryEndDateField.getText().trim());
    }

    /** 高亮条件快照（纯数据，可安全跨线程传递） */
    private static final class HighlightCond {
        final String keyword;
        final double minAmt;
        final double maxAmt;
        final String startDate;
        final String endDate;

        HighlightCond(String keyword, String minAmtStr, String maxAmtStr, String startDate, String endDate) {
            this.keyword = (keyword == null ? "" : keyword).toLowerCase();
            this.minAmt = (minAmtStr == null || minAmtStr.isEmpty()) ? Double.NaN : parseAmountDouble(minAmtStr);
            this.maxAmt = (maxAmtStr == null || maxAmtStr.isEmpty()) ? Double.NaN : parseAmountDouble(maxAmtStr);
            this.startDate = startDate == null ? "" : startDate;
            this.endDate = endDate == null ? "" : endDate;
        }

        String key() {
            return keyword + "|" + minAmt + "|" + maxAmt + "|" + startDate + "|" + endDate;
        }
    }

    /**
     * 纯匹配逻辑：与 isSummaryRowMatch 同一口径，但条件来自快照，供后台统计线程使用。
     */
    private static boolean isSummaryRowMatch(SummaryTableModel model, int modelRow,
                                             int amountCol, int timeCol, HighlightCond cond) {
        if (model == null || modelRow < 0 || modelRow >= model.getRowCount()) return false;

        // 关键词匹配任意列
        if (!cond.keyword.isEmpty()) {
            boolean matched = false;
            for (int c = 0; c < model.getColumnCount(); c++) {
                Object val = model.getValueAt(modelRow, c);
                if (val != null && val.toString().toLowerCase().contains(cond.keyword)) {
                    matched = true;
                    break;
                }
            }
            if (!matched) return false;
        }

        // 金额范围
        if (!Double.isNaN(cond.minAmt) || !Double.isNaN(cond.maxAmt)) {
            if (amountCol >= 0 && amountCol < model.getColumnCount()) {
                Object amtVal = model.getValueAt(modelRow, amountCol);
                double amt = (amtVal != null) ? parseAmountDouble(amtVal.toString()) : Double.NaN;
                if (!Double.isNaN(amt)) {
                    if (!Double.isNaN(cond.minAmt) && amt < cond.minAmt) return false;
                    if (!Double.isNaN(cond.maxAmt) && amt > cond.maxAmt) return false;
                }
            }
        }

        // 时间范围
        if (!cond.startDate.isEmpty() || !cond.endDate.isEmpty()) {
            if (timeCol >= 0 && timeCol < model.getColumnCount()) {
                Object timeVal = model.getValueAt(modelRow, timeCol);
                if (timeVal != null) {
                    String timeStr = timeVal.toString().trim();
                    String dateStr = timeStr.length() >= 10 ? timeStr.substring(0, 10) : timeStr;
                    if (!cond.startDate.isEmpty() && dateStr.compareTo(cond.startDate) < 0) return false;
                    if (!cond.endDate.isEmpty() && dateStr.compareTo(cond.endDate) > 0) return false;
                }
            }
        }

        return true;
    }

    /**
     * 触发顶部高亮并定位：
     * 条件变化时定位到第一处；条件不变时再次触发（点按钮/回车）跳到下一处，循环往复。
     * 定位时滚动并选中目标行（只遍历可见行，列筛选隐藏的行自动跳过）。
     * 注意：顶部高亮条件是"渲染器变色"，不通过 sorter 过滤，因此不需要调用 applySummaryFilter——
     * 每次回车重跑 RowFilter 会触发整表 fireRowFilterChanged，即使列筛选为空也会造成明显延迟。
     */
    private void applySummaryHighlightAndLocate() {
        // 确保Enter/Backspace键绑定已安装（高亮导航复用追踪的键绑定）
        installTraceKeyBinding();

        // 条件指纹：区分"新条件"与"重复触发"
        String key = String.join("|",
                summaryKeywordField.getText().trim(),
                summaryMinAmountField.getText().trim(),
                summaryMaxAmountField.getText().trim(),
                summaryStartDateField.getText().trim(),
                summaryEndDateField.getText().trim());

        boolean condChanged = !key.equals(summaryHighlightCondKey);

        // 只在条件变化时重跑高亮逻辑（条件不变时 highlightActive/颜色都还在，跳过 isSummaryRowMatch 的全量遍历）
        if (condChanged) {
            applySummaryHighlight();
        }

        if (!summaryHighlightActive) {
            summaryHighlightNavIndex = -1;
            summaryHighlightCondKey = null;
            summaryFlowTable.clearSelection();
            return;
        }

        // 收集所有命中行的视图行号（只遍历可见行，最快路径）
        List<Integer> matches = new ArrayList<>();
        int visible = summaryFlowTable.getRowCount();
        for (int vr = 0; vr < visible; vr++) {
            if (isSummaryRowMatch(summaryFlowTable.convertRowIndexToModel(vr))) matches.add(vr);
        }
        if (matches.isEmpty()) {
            summaryHighlightNavIndex = -1;
            summaryFlowTable.clearSelection();
            if (condChanged) updateSummaryCountLabel();
            return;
        }

        int targetView;
        int navIndexAfter;

        if (!condChanged && summaryHighlightNavIndex >= 0 && summaryHighlightNavIndex < matches.size()) {
            // 同一条件再次触发：前进到下一处（循环）
            navIndexAfter = (summaryHighlightNavIndex + 1) % matches.size();
            targetView = matches.get(navIndexAfter);
        } else {
            // 新条件：定位到当前点击行附近的高亮行，并把 navIndex 落到该位置，
            // 下次回车直接前进下一处（之前保持-1会导致重复回车重复定位同一行）
            int nearestIdx = 0;
            if (summaryLastClickedModelRow >= 0) {
                int clickedViewRow = summaryFlowTable.convertRowIndexToView(summaryLastClickedModelRow);
                if (clickedViewRow >= 0) {
                    int bestDist = Integer.MAX_VALUE;
                    for (int i = 0; i < matches.size(); i++) {
                        int dist = Math.abs(matches.get(i) - clickedViewRow);
                        if (dist < bestDist) {
                            bestDist = dist;
                            nearestIdx = i;
                        }
                    }
                }
            }
            navIndexAfter = nearestIdx;
            targetView = matches.get(nearestIdx);
        }

        summaryHighlightCondKey = key;
        summaryHighlightNavIndex = navIndexAfter;

        int targetModel = summaryFlowTable.convertRowIndexToModel(targetView);
        summaryLastClickedModelRow = targetModel;
        updateSummaryCountLabel();
        SwingUtilities.invokeLater(() -> {
            summaryFlowTable.scrollRectToVisible(summaryFlowTable.getCellRect(targetView, 0, true));
            summaryFlowTable.setRowSelectionInterval(targetView, targetView);
        });
    }

    /**
     * 高亮导航：direction=1 前进（Enter），direction=-1 后退（Backspace）
     */
    private void navigateHighlight(int direction) {
        if (!summaryHighlightActive) return;
        // 收集所有命中行的视图行号
        List<Integer> matches = new ArrayList<>();
        for (int vr = 0; vr < summaryFlowTable.getRowCount(); vr++) {
            if (isSummaryRowMatch(summaryFlowTable.convertRowIndexToModel(vr))) matches.add(vr);
        }
        if (matches.isEmpty()) return;

        if (summaryHighlightNavIndex < 0) {
            // 首次导航：定位到当前选中行附近的匹配行
            // 当前行的匹配也算"附近"，Enter优先取当前或之后最近的，Backspace优先取当前或之前最近的
            int curView = summaryFlowTable.getSelectedRow();
            int nearestIdx = -1;
            int bestDist = Integer.MAX_VALUE;
            for (int i = 0; i < matches.size(); i++) {
                int dist = matches.get(i) - curView; // 正=在后，负=在前，0=当前
                // Enter：取当前或之后最近的；Backspace：取当前或之前最近的
                if (direction > 0 && dist >= 0 && dist < bestDist) {
                    bestDist = dist;
                    nearestIdx = i;
                } else if (direction < 0 && dist <= 0 && -dist < bestDist) {
                    bestDist = -dist;
                    nearestIdx = i;
                }
            }
            // 当前方向无后续匹配，循环到另一端
            if (nearestIdx < 0) {
                nearestIdx = (direction > 0) ? 0 : (matches.size() - 1);
            }
            summaryHighlightNavIndex = nearestIdx;
        } else {
            summaryHighlightNavIndex = (summaryHighlightNavIndex + direction + matches.size()) % matches.size();
        }

        int targetView = matches.get(summaryHighlightNavIndex);
        int targetModel = summaryFlowTable.convertRowIndexToModel(targetView);
        summaryLastClickedModelRow = targetModel;
        updateSummaryCountLabel();
        summaryFlowTable.scrollRectToVisible(summaryFlowTable.getCellRect(targetView, 0, true));
        summaryFlowTable.setRowSelectionInterval(targetView, targetView);
        SwingUtilities.invokeLater(() -> summaryFlowTable.requestFocusInWindow());
    }

    // 汇总流水行背景色常量（值统一取自 UIConstants 色板）
    private static final Color SUMMARY_PENETRATE_BG = UIConstants.HIGHLIGHT_PENETRATE_BG;      // 穿透高亮
    private static final Color SUMMARY_SEARCH_HIGHLIGHT_BG = UIConstants.HIGHLIGHT_SEARCH_BG; // #BBDEFB 条件高亮
    private static final Color TRACE_PATH_BG = UIConstants.TAG_BLUE_BG;                      // #E3F2FD 浅蓝 - 路径步骤
    private static final Color TRACE_LATEST_BG = UIConstants.HIGHLIGHT_LATEST_BG;            // 金黄 - 最新步骤

    /**
     * 统一的汇总流水行样式设置（供所有列渲染器调用）
     * 背景：选中 > 穿透高亮 > 条件高亮 > 追踪路径 > 交替行色
     * 字体：选中=黑色 > 异常风险等级变色 > 默认黑色
     */
    private void applySummaryRowStyle(Component c, int modelRow, boolean isSelected) {
        // 统一单元格左右内边距 12px（与 UIComponents.styleTable 保持一致）
        if (c instanceof javax.swing.JComponent) {
            ((javax.swing.JComponent) c).setBorder(new EmptyBorder(0, 12, 0, 12));
        }
        // 渲染器组件是复用的，字体必须每次按基准字体重设，否则标注行的加粗会"传染"给后续所有行
        Font baseFont = (summaryFlowTable != null) ? summaryFlowTable.getFont() : c.getFont();
        c.setFont(baseFont);
        if (isSelected) {
            // 选中行：黑字 + 系统默认选中背景（不动）
            applyRiskForeground(c, null, true);
        } else {
            // 背景通道：选中 > 穿透高亮 > 条件高亮 > 追踪路径 > 交替行色（优先级由业务决定，不走 applyRiskRowStyle 骨架）
            if (tracePathRows.contains(modelRow)) {
                int idx = traceSortedPath.indexOf(modelRow);
                c.setBackground(idx == traceCurrentStepIndex ? TRACE_LATEST_BG : TRACE_PATH_BG);
            } else if (modelRow == summaryHighlightRow) {
                c.setBackground(SUMMARY_PENETRATE_BG);
            } else if (summaryHighlightActive && isSummaryRowMatch(modelRow)) {
                c.setBackground(SUMMARY_SEARCH_HIGHLIGHT_BG);
            } else {
                c.setBackground(modelRow % 2 == 0 ? Color.WHITE : TABLE_ROW_ALT_BG);
            }
            // 整行字体按风险等级变色（与三个子页签共用 TabUIHelper 骨架）
            String riskLevel = anomalyRowRiskMap.get(modelRow);
            applyRiskForeground(c, riskLevel, false);
            // 核查标注：整行背景色（与风险字体色区分开，避免混淆），字体色保持风险色不变；
            // 选中行不覆盖，避免盖掉系统选中高亮
            AnnotationRecord annotation = (modelRow >= 0 && modelRow < summaryRowAnnotations.length)
                    ? summaryRowAnnotations[modelRow] : null;
            if (annotation != null && annotation.getStatus() != null) {
                Color annotationBg = annotationBgColor(annotation.getStatus());
                if (annotationBg != null) {
                    c.setBackground(annotationBg);
                    c.setFont(c.getFont().deriveFont(Font.BOLD));
                }
            }
        }
    }

    /** 标注状态 -> 行背景色（浅色底：绿/橙/红/灰，不占用字体色通道） */
    private Color annotationBgColor(String status) {
        if (status == null) return null;
        switch (status) {
            case AnnotationRecord.STATUS_VERIFIED:  return UIConstants.ANNOTATION_VERIFIED_BG;  // 浅绿
            case AnnotationRecord.STATUS_ATTENTION: return UIConstants.ANNOTATION_ATTENTION_BG; // 浅橙
            case AnnotationRecord.STATUS_KEY:       return UIConstants.ANNOTATION_KEY_BG;       // 浅红
            case AnnotationRecord.STATUS_EXCLUDED:  return UIConstants.ANNOTATION_EXCLUDED_BG;  // 浅灰
            default: return null;
        }
    }

    // ==================== 核查标注 ====================

    /**
     * 分析期预构建的标注缓存：与去重数据引用绑定，供 UI 建表时直接复用（避免 EDT 期再等 30s）。
     * 缓存三态：
     * <ul>
     *   <li>构建中：{@code cache == null && !aborted}，UI 走 waited-prebuilt 排队等它定稿；</li>
     *   <li>可用：{@code cache != null}（含零标注的「空缓存」——长度对齐、逐行 null），UI 直接整体复用；</li>
     *   <li>不可复用：{@code aborted}（被新数据取代 / 分析取消 / 标注已变更），UI 回退重算。</li>
     * </ul>
     * 零标注空缓存的有效性同样由 {@code annotationEpoch} 保证：首次新增标注后 epoch 变化即失配，不会贴出旧空缓存。
     */
    static final class PrebuiltAnnotationCache {
        final List<List<String>> data;
        final List<String> headers;
        final int rowCount;
        final int annotationEpoch;
        volatile AnnotationRecord[] cache;
        volatile boolean aborted;
        /** 该缓存是否为「零标注」路径直接产出的空缓存（有效但全 null，未扫描任何行） */
        volatile boolean noAnnotations;
        /** 实际扫描的行数；-1 表示尚未完成，0 表示零标注短路 */
        volatile int rowsScanned = -1;

        PrebuiltAnnotationCache(List<List<String>> data, List<String> headers, int rowCount, int annotationEpoch) {
            this.data = data;
            this.headers = headers;
            this.rowCount = rowCount;
            this.annotationEpoch = annotationEpoch;
        }
    }

    /** 供测试/诊断读取当前预构建任务（只读，不改变其状态） */
    static PrebuiltAnnotationCache peekPrebuiltAnnotationCache() {
        return prebuiltAnnotationCache;
    }

    /** 当前预构建任务；新任务会覆盖旧任务，旧任务在下一个 4096 行检查点自行中止 */
    private static volatile PrebuiltAnnotationCache prebuiltAnnotationCache;

    /**
     * 分析阶段提前构建标注缓存：去重数据与表头稳定后调用（basicFlow/逐人分析之前），
     * 把 947k 行 fingerprint 的耗时藏进分析等待窗口，界面建表时若版本匹配则直接整体复用。
     * <p>零标注短路：当前案件没有任何标注时，逐行算指纹必然全部返回 null（实测 947k 行白扫 307s），
     * 因此不投递后台任务、一条行都不扫，直接在调用线程产出长度对齐的空缓存并标记 noAnnotations。
     * 该空缓存对 UI 同样「可用」，可直接复用；首条标注产生后 epoch 变化，UI 侧自动失配重算。</p>
     */
    public static void prebuildAnnotationCache(List<List<String>> data, List<String> headers) {
        if (data == null || data.size() <= 1 || headers == null || headers.isEmpty()) return;
        final int rowCount = data.size() - 1;
        // 先取 epoch 再判空：若判断与产出之间恰好新增了标注，epoch 已变 → UI 侧失配重算，不会贴出旧空缓存
        final int epoch = AnnotationService.getAnnotationEpoch();
        final PrebuiltAnnotationCache task = new PrebuiltAnnotationCache(data, headers, rowCount, epoch);
        if (!AnnotationService.hasAnnotations()) {
            task.cache = new AnnotationRecord[rowCount];
            task.rowsScanned = 0;
            task.noAnnotations = true;
            prebuiltAnnotationCache = task;
            TimingLogger.record("annotation.rebuild.prebuilt", 0,
                    "rows=" + rowCount + " reason=no-annotations thread="
                            + Thread.currentThread().getName());
            return;
        }
        prebuiltAnnotationCache = task;
        ANNOTATION_REBUILD_EXECUTOR.execute(() -> {
            TimingLogger.start("annotation.rebuild.prebuilt");
            AnnotationRecord[] cache = null;
            try {
                cache = buildAnnotationCache(data, headers, rowCount,
                        i -> prebuiltAnnotationCache == task && AnnotationService.getAnnotationEpoch() == epoch);
            } catch (RuntimeException ignore) {
                cache = null;
            } finally {
                TimingLogger.stop("annotation.rebuild.prebuilt",
                        "rows=" + rowCount + " thread=" + Thread.currentThread().getName()
                                + (cache == null ? " aborted" : ""));
            }
            if (cache == null) {
                task.aborted = true;
                return;
            }
            // 构建期间标注被改动/案件被切换 → 结果不可用，交给 UI 期回退重算
            if (AnnotationService.getAnnotationEpoch() != epoch || prebuiltAnnotationCache != task) {
                task.aborted = true;
                return;
            }
            task.rowsScanned = rowCount;
            task.cache = cache;
        });
    }

    /** 分析取消/失败时作废预构建任务（后台在下一个 4096 行检查点中止，已完成的缓存也不再复用） */
    public static void abortPrebuiltAnnotationCache() {
        PrebuiltAnnotationCache task = prebuiltAnnotationCache;
        prebuiltAnnotationCache = null;
        if (task != null) task.aborted = true;
    }

    /** 预构建缓存是否可直接复用：数据/表头/行数/标注纪元全部匹配且已构建完成 */
    static boolean prebuiltMatches(PrebuiltAnnotationCache task, List<List<String>> data, List<String> headers,
                                   int rowCount, int currentEpoch) {
        return task != null && !task.aborted
                && task.data == data
                && task.rowCount == rowCount
                && (task.headers == headers || (task.headers != null && task.headers.equals(headers)))
                && task.cache != null && task.cache.length == rowCount
                && task.annotationEpoch == currentEpoch;
    }

    /**
     * 建表后接入标注缓存：
     * 1) 预构建已完成且版本匹配 → EDT 直接整体替换（mode=reused-prebuilt）；
     * 2) 预构建还在跑 → 在 annotation-rebuild 单线程池排队等它完成再换（mode=waited-prebuilt）；
     * 3) 无预构建或已失效 → 回退到原有后台重算（mode=recompute）。
     */
    private void adoptOrRebuildAnnotationCache(List<String> headers) {
        if (summaryFlowTableModel == null) return;
        final List<List<String>> dataSnapshot = deduplicatedData;
        final List<String> headersSnapshot = headers;
        final int rowCount = summaryFlowTableModel.getRowCount();
        final int taskVersion = summaryDataVersion;
        final int mutationVersion = annotationMutationVersion;
        final int epoch = AnnotationService.getAnnotationEpoch();

        PrebuiltAnnotationCache task = prebuiltAnnotationCache;
        String reason = "no-prebuilt";
        if (task != null && !task.aborted && task.data == dataSnapshot && task.rowCount == rowCount) {
            if (prebuiltMatches(task, dataSnapshot, headersSnapshot, rowCount, epoch)) {
                summaryRowAnnotations = task.cache;
                refreshAnnotationStats();
                if (summaryFlowTable != null) summaryFlowTable.repaint();
                TimingLogger.record("annotation.rebuild.ui", 0,
                        "rows=" + rowCount + " mode=reused-prebuilt");
                return;
            }
            // 仍在构建且标注纪元未变 → 等它定稿；已完成但版本失配（标注被改/表头变化）→ 直接作废重算，
            // 否则会在“每次校验都失败”的等待路径里空转。
            if (task.cache == null && task.annotationEpoch == epoch) {
                awaitPrebuiltThenSwap(task, dataSnapshot, headersSnapshot, rowCount, taskVersion, mutationVersion);
                return;
            }
            task.aborted = true;
            reason = "prebuilt-invalid";
        }
        rebuildAnnotationCacheNow(dataSnapshot, headersSnapshot, rowCount, taskVersion, mutationVersion, reason);
    }

    /** 排队等待预构建完成：它在同池先执行，本任务执行时 task.cache/aborted 已定稿 */
    private void awaitPrebuiltThenSwap(final PrebuiltAnnotationCache task,
                                       final List<List<String>> dataSnapshot,
                                       final List<String> headersSnapshot,
                                       final int rowCount,
                                       final int taskVersion,
                                       final int mutationVersion) {
        final long requestNanos = System.nanoTime();
        ANNOTATION_REBUILD_EXECUTOR.execute(() -> {
            long waitedMs = (System.nanoTime() - requestNanos) / 1_000_000;
            if (prebuiltMatches(task, dataSnapshot, headersSnapshot, rowCount,
                    AnnotationService.getAnnotationEpoch())) {
                final AnnotationRecord[] cache = task.cache;
                TimingLogger.record("annotation.rebuild.ui", waitedMs,
                        "rows=" + rowCount + " mode=waited-prebuilt");
                SwingUtilities.invokeLater(() -> {
                    if (summaryFlowTableModel == null || summaryFlowTableModel.getRowCount() != cache.length) return;
                    summaryRowAnnotations = cache;
                    refreshAnnotationStats();
                    if (summaryFlowTable != null) summaryFlowTable.repaint();
                });
            } else {
                TimingLogger.record("annotation.rebuild.ui", waitedMs,
                        "rows=" + rowCount + " mode=recompute reason=prebuilt-invalid");
                rebuildAnnotationCacheNow(dataSnapshot, headersSnapshot, rowCount, taskVersion, mutationVersion,
                        "prebuilt-invalid");
            }
        });
    }

    /**
     * 后台重建行标注缓存：947k 行 fingerprint 全部在 annotation-rebuild 线程完成，EDT 只做最终替换。
     * 数据版本或标注变更版本变化时旧结果作废，保证不覆盖用户刚改的标注、也不与新数据错位。
     */
    private void rebuildAnnotationCacheNow(final List<List<String>> dataSnapshot,
                                           final List<String> headersSnapshot,
                                           final int rowCountSnapshot,
                                           final int taskVersion,
                                           final int mutationVersion,
                                           final String reason) {
        if (dataSnapshot == null) return;
        ANNOTATION_REBUILD_EXECUTOR.execute(() -> {
            TimingLogger.start("annotation.rebuild");
            AnnotationRecord[] cache = null;
            try {
                cache = buildAnnotationCache(dataSnapshot, headersSnapshot, rowCountSnapshot,
                        i -> summaryDataVersion == taskVersion);
            } catch (RuntimeException ignore) {
                cache = null;
            } finally {
                TimingLogger.stop("annotation.rebuild",
                        "rows=" + rowCountSnapshot + " thread=" + Thread.currentThread().getName()
                                + " mode=recompute reason=" + reason
                                + (cache == null ? " aborted" : ""));
            }
            if (cache == null) return;
            final AnnotationRecord[] finalCache = cache;
            SwingUtilities.invokeLater(() -> {
                if (summaryDataVersion != taskVersion || summaryFlowTableModel == null) return;
                if (annotationMutationVersion != mutationVersion) {
                    // 重建期间用户改过标注：旧数组与全局标注可能不一致，丢弃后重新接入
                    adoptOrRebuildAnnotationCache(headersSnapshot);
                    return;
                }
                if (summaryFlowTableModel.getRowCount() != finalCache.length) return;
                summaryRowAnnotations = finalCache;
                refreshAnnotationStats();
                if (summaryFlowTable != null) summaryFlowTable.repaint();
            });
        });
    }

    /**
     * 纯构建：按行生成标注缓存。stillValid 每 4096 行回调一次，返回 false 表示任务已被新数据取代。
     * 抽成静态方法便于等价性测试（与原先同步构建结果逐行一致）。
     */
    static AnnotationRecord[] buildAnnotationCache(List<List<String>> data, List<String> headers,
                                                   int rowCount, IntPredicate stillValid) {
        AnnotationRecord[] cache = new AnnotationRecord[Math.max(0, rowCount)];
        if (data == null || data.size() <= 1 || headers == null || headers.isEmpty()) return cache;
        int[] indices = AnnotationService.snapshotFingerprintColumnIndices(headers);
        Map<String, AnnotationRecord> annotationMap = AnnotationService.snapshotMap();
        if (annotationMap.isEmpty()) {
            // 零标注仍保留 4096 行检查点语义：数据版本被替换时返回 null，由调用方丢弃结果
            for (int i = 1; i < data.size() && (i - 1) < cache.length; i++) {
                if ((i & 0xFFF) == 0 && !stillValid.test(i)) return null;
            }
            return cache;
        }

        // 标注指纹 -> 候选键（名称|本方账号|交易对方账号）。任一条无法反推则回退全量扫描，保证不漏标。
        Map<String, List<String>> fingerprintsByKey = new LinkedHashMap<>();
        for (String fingerprint : annotationMap.keySet()) {
            String key = AnnotationService.candidateKeyFromFingerprint(fingerprint);
            if (key == null) {
                return buildAnnotationCacheFullScan(data, indices, cache, stillValid);
            }
            fingerprintsByKey.computeIfAbsent(key, k -> new ArrayList<>()).add(fingerprint);
        }

        // 轻量行索引：只读 3 个字符串列，不解析金额/时间；行号直接记录，供标注回填定位
        Map<String, List<Integer>> rowsByKey = new HashMap<>();
        for (int i = 1; i < data.size() && (i - 1) < cache.length; i++) {
            if ((i & 0xFFF) == 0 && !stillValid.test(i)) return null;
            List<String> row = data.get(i);
            if (row == null) continue;
            String key = AnnotationService.candidateKeyWithIndices(row, indices);
            if (key == null || !fingerprintsByKey.containsKey(key)) continue;
            rowsByKey.computeIfAbsent(key, k -> new ArrayList<>()).add(i - 1);
        }

        // 仅对候选行计算完整指纹并校验，行号直接写回缓存
        for (Map.Entry<String, List<String>> entry : fingerprintsByKey.entrySet()) {
            List<Integer> rows = rowsByKey.get(entry.getKey());
            if (rows == null || rows.isEmpty()) continue;
            for (Integer rowIndex : rows) {
                List<String> row = data.get(rowIndex + 1);
                if (row == null) continue;
                AnnotationRecord record = annotationMap.get(
                        AnnotationService.fingerprintWithIndices(row, indices));
                if (record != null) cache[rowIndex] = record;
            }
        }
        return cache;
    }

    /** 指纹格式异常时的兼容路径：与原实现完全一致的逐行全量扫描 */
    private static AnnotationRecord[] buildAnnotationCacheFullScan(List<List<String>> data, int[] indices,
                                                                   AnnotationRecord[] cache,
                                                                   IntPredicate stillValid) {
        for (int i = 1; i < data.size() && (i - 1) < cache.length; i++) {
            if ((i & 0xFFF) == 0 && !stillValid.test(i)) return null;
            List<String> row = data.get(i);
            if (row == null) continue;
            cache[i - 1] = AnnotationService.get(AnnotationService.fingerprintWithIndices(row, indices));
        }
        return cache;
    }

    /** 刷新顶部统计标签：已核查 N｜关注 N｜重点 N｜排除 N */
    private void refreshAnnotationStats() {
        if (this == null) return;
        JLabel statsLabel = (JLabel) this.getClientProperty("annotationStatsLabel");
        if (statsLabel == null) return;
        Map<String, Integer> counts = AnnotationService.countByStatus();
        int verified = counts.getOrDefault(AnnotationRecord.STATUS_VERIFIED, 0);
        int attention = counts.getOrDefault(AnnotationRecord.STATUS_ATTENTION, 0);
        int key = counts.getOrDefault(AnnotationRecord.STATUS_KEY, 0);
        int excluded = counts.getOrDefault(AnnotationRecord.STATUS_EXCLUDED, 0);
        if (verified + attention + key + excluded == 0) {
            statsLabel.setVisible(false);
            statsLabel.setText("");
        } else {
            statsLabel.setVisible(true);
            statsLabel.setText("已核查 " + verified + "｜关注 " + attention + "｜重点 " + key + "｜排除 " + excluded);
        }
    }

    /** 取当前选中行的指纹（无选中或越界返回 null） */
    private String selectedSummaryRowFingerprint() {
        int viewRow = summaryFlowTable.getSelectedRow();
        if (viewRow < 0) return null;
        int modelRow = summaryFlowTable.convertRowIndexToModel(viewRow);
        if (deduplicatedData == null || deduplicatedData.size() <= modelRow + 1) return null;
        List<String> headers = dataHeaders;
        if (headers == null || headers.isEmpty()) {
            headers = deduplicatedData.get(0);
        }
        return AnnotationService.fingerprint(headers, deduplicatedData.get(modelRow + 1));
    }

    /** 标注变更后的统一处理：更新缓存对应行、刷统计、重绘、异步落盘已由服务内部完成 */
    private void afterAnnotationChanged(int modelRow) {
        if (modelRow >= 0 && modelRow < summaryRowAnnotations.length) {
            String fp = null;
            if (deduplicatedData != null && deduplicatedData.size() > modelRow + 1) {
                List<String> headers = dataHeaders;
                if (headers == null || headers.isEmpty()) {
                    headers = deduplicatedData.get(0);
                }
                fp = AnnotationService.fingerprint(headers, deduplicatedData.get(modelRow + 1));
            }
            summaryRowAnnotations[modelRow] = (fp != null) ? AnnotationService.get(fp) : null;
            annotationMutationVersion++;
        }
        // 预构建空缓存只对「零标注」这一刻有效：首条标注产生后显式作废，
        // 避免后续建表/刷新把旧空缓存当成可用结果复用（本次已就地 patch，当前表格颜色不受影响）
        PrebuiltAnnotationCache prebuilt = prebuiltAnnotationCache;
        if (prebuilt != null && prebuilt.noAnnotations) {
            prebuilt.aborted = true;
        }
        refreshAnnotationStats();
        if (summaryFlowTable != null) {
            summaryFlowTable.repaint();
        }
    }

    /** 汇总流水弹窗可见时以其为对话框 owner（模态框归主窗口会把它带到前台、盖住弹窗） */
    public java.awt.Window getOwnerWindow() {
        return (summaryFlowDialog != null && summaryFlowDialog.isShowing())
                ? summaryFlowDialog : SwingUtilities.getWindowAncestor(this);
    }

    /** 批注编辑对话框（模态，主按钮样式，手动绑定关闭监听） */
    private void showSummaryNoteDialog() {
        int viewRow = summaryFlowTable.getSelectedRow();
        if (viewRow < 0) return;
        int modelRow = summaryFlowTable.convertRowIndexToModel(viewRow);
        String fp = selectedSummaryRowFingerprint();
        if (fp == null) return;

        AnnotationRecord record = AnnotationService.get(fp);
        String oldNote = (record != null && record.getNote() != null) ? record.getNote() : "";

        // dialog 引用在 lambda 中捕获（DialogStyle 返回后赋值）
        final JDialog[] dialogHolder = new JDialog[1];

        JTextArea textArea = new JTextArea(6, 30);
        textArea.setLineWrap(true);
        textArea.setWrapStyleWord(true);
        textArea.setText(oldNote);
        textArea.setFont(LABEL_FONT);
        JScrollPane scrollPane = new JScrollPane(textArea);
        scrollPane.setBorder(new EmptyBorder(4, 4, 4, 4));

        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttonPanel.setOpaque(false);
        javax.swing.JButton saveBtn = com.bankflow.ui.theme.UIComponents.primaryButton("保存");
        javax.swing.JButton cancelBtn = com.bankflow.ui.theme.UIComponents.secondaryButton("取消");
        saveBtn.addActionListener(ev -> {
            AnnotationService.setNote(fp, textArea.getText().trim());
            afterAnnotationChanged(modelRow);
            dialogHolder[0].dispose();
        });
        cancelBtn.addActionListener(ev -> dialogHolder[0].dispose());
        buttonPanel.add(saveBtn);
        buttonPanel.add(cancelBtn);

        JPanel south = new JPanel(new BorderLayout());
        south.setOpaque(false);
        south.setBorder(new EmptyBorder(0, 0, 4, 0));
        south.add(buttonPanel, BorderLayout.EAST);

        JPanel root = new JPanel(new BorderLayout(10, 10));
        root.add(scrollPane, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);

        // 统一弹窗风格：APPLICATION_MODAL 表单 + 小尺寸（固定 420×260）
        // 模态弹窗 open() 会阻塞到关闭才返回，必须先 build→赋值/设默认按钮→setVisible
        dialogHolder[0] = DialogStyle.form(this, "批注")
                .customSize(400, 420, 240, 280)
                .content(root)
                .build();
        dialogHolder[0].getRootPane().setDefaultButton(saveBtn);
        dialogHolder[0].setVisible(true);
    }

    /**
     * 检查指定模型行是否匹配顶部高亮条件（关键词/金额/时间）
     */
    private boolean isSummaryRowMatch(int modelRow) {
        SummaryTableModel model = summaryFlowTableModel;
        if (model == null || modelRow < 0 || modelRow >= model.getRowCount()) return false;

        String keyword = summaryKeywordField.getText().trim().toLowerCase();
        String minAmtStr = summaryMinAmountField.getText().trim();
        String maxAmtStr = summaryMaxAmountField.getText().trim();
        String startDate = summaryStartDateField.getText().trim();
        String endDate = summaryEndDateField.getText().trim();

        // 关键词匹配任意列
        if (!keyword.isEmpty()) {
            boolean matched = false;
            for (int c = 0; c < model.getColumnCount(); c++) {
                Object val = model.getValueAt(modelRow, c);
                if (val != null && val.toString().toLowerCase().contains(keyword)) {
                    matched = true;
                    break;
                }
            }
            if (!matched) return false;
        }

        // 金额范围
        double minAmt = minAmtStr.isEmpty() ? Double.NaN : parseAmountDouble(minAmtStr);
        double maxAmt = maxAmtStr.isEmpty() ? Double.NaN : parseAmountDouble(maxAmtStr);
        if (!Double.isNaN(minAmt) || !Double.isNaN(maxAmt)) {
            if (summaryAmountColIndex >= 0 && summaryAmountColIndex < model.getColumnCount()) {
                Object amtVal = model.getValueAt(modelRow, summaryAmountColIndex);
                double amt = (amtVal != null) ? parseAmountDouble(amtVal.toString()) : Double.NaN;
                if (!Double.isNaN(amt)) {
                    if (!Double.isNaN(minAmt) && amt < minAmt) return false;
                    if (!Double.isNaN(maxAmt) && amt > maxAmt) return false;
                }
            }
        }

        // 时间范围
        if (!startDate.isEmpty() || !endDate.isEmpty()) {
            if (summaryTimeColIndex >= 0 && summaryTimeColIndex < model.getColumnCount()) {
                Object timeVal = model.getValueAt(modelRow, summaryTimeColIndex);
                if (timeVal != null) {
                    String timeStr = timeVal.toString().trim();
                    String dateStr = timeStr.length() >= 10 ? timeStr.substring(0, 10) : timeStr;
                    if (!startDate.isEmpty() && dateStr.compareTo(startDate) < 0) return false;
                    if (!endDate.isEmpty() && dateStr.compareTo(endDate) > 0) return false;
                }
            }
        }

        return true;
    }

    /**
     * 解析金额字符串为double（支持含逗号、万、亿等格式）
     */
    private static double parseAmountDouble(String s) {
        if (s == null || s.trim().isEmpty()) return Double.NaN;
        String t = s.trim().replace(",", "").replace("，", "");
        try {
            if (t.contains("万")) {
                return Double.parseDouble(t.replace("万", "")) * 10000;
            }
            if (t.contains("亿")) {
                return Double.parseDouble(t.replace("亿", "")) * 100000000;
            }
            return Double.parseDouble(t);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    /** 追踪摘要标签显隐：直接从 filterContainer BorderLayout 里 add/remove，避免 invisible 残留 1px */
    private void setTracePathLabelVisible(boolean visible) {
        if (summaryFilterContainer == null || tracePathLabel == null) return;
        if (visible && tracePathLabel.getParent() != summaryFilterContainer) {
            summaryFilterContainer.add(tracePathLabel, BorderLayout.NORTH);
            summaryFilterContainer.revalidate();
            repaint();
        } else if (!visible && tracePathLabel.getParent() == summaryFilterContainer) {
            summaryFilterContainer.remove(tracePathLabel);
            summaryFilterContainer.revalidate();
            // remove 不自动重绘：标签移除后 SOUTH 区收缩、空出的 24px 划归表格区（CENTER），
            // 只 repaint 筛选容器盖不到那块，会残留"空白蓝色横幅"鬼影，必须整面板重绘
            repaint();
        }
    }

    private void update() {
        if (summaryFlowTableModel == null) return;

        // 数据已整体重建（切换人员/案件/追加流水），旧的追踪路径、穿透高亮和点击行号全部失效，
        // 必须清空，否则筛选器会按旧行号只显示"上一人路径"里的几行，并选中/高亮到错误行
        tracePathRows.clear();
        traceSortedPath.clear();
        traceCurrentStepIndex = 0;
        traceStartRow = -1;
        traceDirection = null;
        lastStepCandidateCount = 0;
        traceHasLoop = false;
        previousAccountMatchedRows.clear();
        if (tracePathLabel != null) {
            tracePathLabel.setText("");
            setTracePathLabelVisible(false);
        }
        summaryHighlightRow = -1;
        summaryLastClickedModelRow = -1;
        // 旧的标注数组指向旧数据的行号映射，必须先清空，否则延迟重建期间渲染器会用旧标注。
        // 注意：这里要用空数组而不是 null，L749/L841 会访问 .length，null 会 NPE。
        summaryRowAnnotations = new AnnotationRecord[0];
        // 递增版本号，延迟任务据此判断是否还需要执行
        summaryDataVersion++;

        if (deduplicatedData == null || deduplicatedData.isEmpty()) {
            summaryFlowTableModel.clear();
            return;
        }

        // 设置表头（第一行是表头）
        List<String> headers = dataHeaders;
        if (headers == null || headers.isEmpty()) {
            headers = deduplicatedData.get(0);
        }
        if (headers == null) {
            summaryFlowTableModel.clear();
            return;
        }

        // 过滤掉不需要在页签展示的列，导出Excel仍保留全量
        Set<String> hiddenColumns = new HashSet<>(Arrays.asList("查询卡号", "曾用账号", "现金标志", "交易柜员号"));
        List<Integer> visibleColIndices = new ArrayList<>();
        List<String> visibleHeaders = new ArrayList<>();
        for (int j = 0; j < headers.size(); j++) {
            String h = headers.get(j);
            if (h == null || !hiddenColumns.contains(h.trim())) {
                visibleColIndices.add(j);
                visibleHeaders.add(h != null ? h : "");
            }
        }

        int colCount = visibleHeaders.size();
        int[] visibleColumns = visibleColIndices.stream().mapToInt(Integer::intValue).toArray();

        // 虚拟模型直接读取源数据，避免再分配 Object[][] 和 Vector 两份整表副本
        TimingLogger.start("summary.model");
        int dataRowCount = deduplicatedData.size() - 1;
        summaryFlowTableModel.setData(deduplicatedData, visibleHeaders, visibleColumns);
        TimingLogger.stop("summary.model", "rows=" + dataRowCount + " cols=" + colCount);

        // 识别特殊列索引（基于过滤后的可见列）
        int origAmountIdx = ColumnNameConfig.findAmountColumnIndex(headers);
        summaryAmountColIndex = origAmountIdx >= 0 ? visibleColIndices.indexOf(origAmountIdx) : -1;
        int origTimeIdx = ColumnNameConfig.findTimeColumnIndex(headers);
        summaryTimeColIndex = origTimeIdx >= 0 ? visibleColIndices.indexOf(origTimeIdx) : -1;
        int origDebitCreditIdx = ColumnNameConfig.findDebitCreditColumnIndex(headers);
        summaryDebitCreditColIndex = origDebitCreditIdx >= 0 ? visibleColIndices.indexOf(origDebitCreditIdx) : -1;
        int origCounterpartyIdx = ColumnNameConfig.findCounterpartyColumnIndex(headers);
        int counterpartyColIndex = origCounterpartyIdx >= 0 ? visibleColIndices.indexOf(origCounterpartyIdx) : -1;
        summaryCounterpartyNameColIndex = counterpartyColIndex;
        int origTradeTypeIdx = ColumnNameConfig.findTradeTypeColumnIndex(headers);
        summaryTradeTypeColIndex = origTradeTypeIdx >= 0 ? visibleColIndices.indexOf(origTradeTypeIdx) : -1;
        int tradeTypeColIndex = summaryTradeTypeColIndex; // 局部变量兼容后续列宽设置
        ColumnIndices summaryCols = ColumnIndices.fromHeader(headers);
        int origNameIdx = ColumnNameConfig.findNameColumnIndex(headers);
        summaryNameColIndex = origNameIdx >= 0 ? visibleColIndices.indexOf(origNameIdx) : -1;
        summaryCounterpartyAcctColIndex = summaryCols.counterpartyAccountIndex >= 0 ? visibleColIndices.indexOf(summaryCols.counterpartyAccountIndex) : -1;
        // 账号列：优先使用可见的账号列，避免"查询卡号"被隐藏导致追踪时账号匹配失效
        // 某些银行（如平安银行）有"查询卡号"列（客户号，与真实卡号不同），它在ACCOUNT_COLUMNS优先级中
        // 高于"卡号"，但被隐藏→导致summaryAccountColIndex=-1→所有账号匹配失效
        summaryAccountColIndex = -1;
        rawAccountColIndex = -1;
        for (String possibleName : ColumnNameConfig.getAccountColumns()) {
            int origIdx = ColumnIndexFinder.findColumnIndex(headers, possibleName);
            if (origIdx >= 0) {
                int visIdx = visibleColIndices.indexOf(origIdx);
                if (visIdx >= 0) {
                    summaryAccountColIndex = visIdx;
                    rawAccountColIndex = origIdx;
                    break;
                }
            }
        }
        // 本方卡号列：用于账号匹配失败时的补充匹配
        int cardOrigIdx = ColumnIndexFinder.findColumnIndex(headers, "本方卡号");
        summaryCardColIndex = cardOrigIdx >= 0 ? visibleColIndices.indexOf(cardOrigIdx) : -1;
        // 曾用账号列：用于追踪时检测账号变更（原始列索引，因该列被隐藏不在visibleColIndices中）
        summaryPreviousAccountColIndex = ColumnIndexFinder.findColumnIndex(headers, "曾用账号");
        summaryTradeSummaryColIndex = summaryCols.tradeSummaryIndex >= 0 ? visibleColIndices.indexOf(summaryCols.tradeSummaryIndex) : -1;
        // 追踪用原始列索引：曾用账号列被隐藏，必须按原始索引读取；其余列同样用原始索引，避免两套索引混用
        rawNameColIndex = origNameIdx;
        rawCardColIndex = cardOrigIdx;
        rawCounterpartyAcctColIndex = summaryCols.counterpartyAccountIndex;
        rawCounterpartyNameColIndex = origCounterpartyIdx;
        rawTimeColIndex = origTimeIdx;
        rawAmountColIndex = origAmountIdx;
        rawTradeSummaryColIndex = summaryCols.tradeSummaryIndex;
        rawTradeTypeColIndex = origTradeTypeIdx;
        rawDebitCreditColIndex = origDebitCreditIdx;
        traceColumns = new TraceColumns(rawNameColIndex, rawAccountColIndex, rawCardColIndex,
                rawCounterpartyAcctColIndex, rawCounterpartyNameColIndex, rawTimeColIndex,
                rawAmountColIndex, rawTradeSummaryColIndex, rawTradeTypeColIndex,
                rawDebitCreditColIndex, summaryPreviousAccountColIndex);
        int balanceColIndex = -1;
        for (int j = 0; j < colCount; j++) {
            String h = visibleHeaders.get(j);
            if (h != null && (h.contains("余额") || h.contains("可用余额"))) { balanceColIndex = j; break; }
        }

        // 金额/余额列按数值大小排序（而非字符串排序）
        if (summarySorter != null) {
            java.util.Comparator<Object> amountComparator = (a, b) -> Double.compare(parseAmountDouble(String.valueOf(a)), parseAmountDouble(String.valueOf(b)));
            if (summaryAmountColIndex >= 0) summarySorter.setComparator(summaryAmountColIndex, amountComparator);
            if (balanceColIndex >= 0) summarySorter.setComparator(balanceColIndex, amountComparator);
        }

        // 更新统计
        JLabel countLabel = (JLabel) this.getClientProperty("countLabel");
        if (countLabel != null) {
            countLabel.setText("共 " + summaryFlowTableModel.getRowCount() + " 笔");
        }

        // 设置智能列宽
        for (int i = 0; i < summaryFlowTable.getColumnCount(); i++) {
            int width = 120; // 默认
            if (i == summaryTimeColIndex) width = 150;
            else if (i == summaryAmountColIndex) width = 110;
            else if (i == summaryDebitCreditColIndex) width = 70;
            else if (i == tradeTypeColIndex) width = 100;
            else if (i == counterpartyColIndex) width = 140;
            else if (i == balanceColIndex) width = 100;
            summaryFlowTable.getColumnModel().getColumn(i).setPreferredWidth(width);
        }

        // 金额列左对齐渲染器
        if (summaryAmountColIndex >= 0 && summaryAmountColIndex < summaryFlowTable.getColumnCount()) {
            summaryFlowTable.getColumnModel().getColumn(summaryAmountColIndex).setCellRenderer(new DefaultTableCellRenderer() {
                @Override
                public Component getTableCellRendererComponent(JTable table, Object value,
                        boolean isSelected, boolean hasFocus, int row, int column) {
                    Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                    ((javax.swing.JLabel) c).setHorizontalAlignment(SwingConstants.LEFT);
                    int modelRow = summaryFlowTable.convertRowIndexToModel(row);
                    applySummaryRowStyle(c, modelRow, isSelected);
                    return c;
                }
            });
        }

        // 借贷标志着色渲染器
        if (summaryDebitCreditColIndex >= 0 && summaryDebitCreditColIndex < summaryFlowTable.getColumnCount()) {
            summaryFlowTable.getColumnModel().getColumn(summaryDebitCreditColIndex).setCellRenderer(new DefaultTableCellRenderer() {
                @Override
                public Component getTableCellRendererComponent(JTable table, Object value,
                        boolean isSelected, boolean hasFocus, int row, int column) {
                    Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                    int modelRow = summaryFlowTable.convertRowIndexToModel(row);
                    applySummaryRowStyle(c, modelRow, isSelected);
                    String str = (value != null) ? value.toString() : "";
                    if (str.contains("进") || str.contains("贷")) {
                        c.setForeground(SUCCESS_COLOR);
                    } else if (str.contains("出") || str.contains("借")) {
                        c.setForeground(DANGER_COLOR);
                    } else {
                        c.setForeground(TEXT_PRIMARY);
                    }
                    return c;
                }
            });
        }

        // 重建列筛选行（使用过滤后的可见列）
        rebuildSummaryColumnFilterRow(visibleHeaders);

        // 核查标注接入：优先复用分析期预构建结果；否则后台重算后再在 EDT 整体替换
        adoptOrRebuildAnnotationCache(headers);

        // 重新应用筛选和高亮（数据已重建，重置高亮导航状态）
        summaryFilterCondKey = null; // 数据重建后强制重新评估一次筛选条件
        TimingLogger.start("summary.filter");
        applySummaryFilter();
        TimingLogger.stop("summary.filter", "rows=" + dataRowCount);
        applySummaryHighlight();
        summaryHighlightNavIndex = -1;
        summaryHighlightCondKey = null;

        // 高亮穿透行（如果有）：模型行号转视图行号
        if (summaryHighlightRow >= 0 && summaryHighlightRow < summaryFlowTableModel.getRowCount()) {
            int viewRow = summaryFlowTable.convertRowIndexToView(summaryHighlightRow);
            if (viewRow >= 0) {
                summaryFlowTable.setRowSelectionInterval(viewRow, viewRow);
                summaryFlowTable.scrollRectToVisible(summaryFlowTable.getCellRect(viewRow, 0, true));
                SwingUtilities.invokeLater(() -> summaryFlowTable.requestFocusInWindow());
            }
        }
    }

    /**
     * 穿透到汇总流水：打开弹窗并按原始行内容匹配定位高亮
     * @param originalRow 异常交易的原始行数据（用于在 deduplicatedData 中匹配）
     */
    public void penetrate(List<String> originalRow) {
        showDialogAndHighlight(originalRow);
    }

    /**
     * 比较两行数据是否内容相同（忽略null差异，trim处理）
     */
    private boolean rowsEqual(List<String> a, List<String> b) {
        if (a == null || b == null) return false;
        int len = Math.min(a.size(), b.size());
        for (int i = 0; i < len; i++) {
            String va = a.get(i);
            String vb = b.get(i);
            va = (va != null) ? va.trim() : "";
            vb = (vb != null) ? vb.trim() : "";
            if (!va.equals(vb)) return false;
        }
        return true;
    }

    /**
     * 重建Excel风格列筛选行（根据表头动态创建筛选控件）
     */
    private void rebuildSummaryColumnFilterRow(List<String> headers) {
        if (summaryColumnFilterPanel == null) return;
        summaryColumnFilterPanel.removeAll();
        summaryColumnFilterComponents.clear();

        int colCount = summaryFlowTable.getColumnCount();
        for (int i = 0; i < colCount; i++) {
            TableColumn tableCol = summaryFlowTable.getColumnModel().getColumn(i);
            int modelCol = summaryFlowTable.convertColumnIndexToModel(i);

            JComponent filterComp;
            if (modelCol == summaryDebitCreditColIndex) {
                // 借贷标志列用下拉框
                JComboBox<String> combo = new JComboBox<>(new String[]{"--全部--", "进", "出"});
                combo.setFont(UIConstants.SMALL_FONT);
                combo.addActionListener(e -> applySummaryFilter());
                filterComp = combo;
            } else {
                // 其他列用文本输入框
                JTextField tf = new JTextField();
                tf.setFont(UIConstants.SMALL_FONT);
                tf.setToolTipText("筛选" + (modelCol < headers.size() ? headers.get(modelCol) : ""));
                tf.addActionListener(e -> applySummaryFilter());
                filterComp = tf;
            }

            int colWidth = tableCol.getPreferredWidth();
            filterComp.setBounds(0, 2, colWidth - 4, 24);
            summaryColumnFilterPanel.add(filterComp);
            summaryColumnFilterComponents.add(filterComp);
        }

        // 监听列宽变化，同步筛选控件位置（ColumnModel 会被数据重建替换，需按当前实例重新挂载）
        javax.swing.table.TableColumnModel currentColumnModel = summaryFlowTable.getColumnModel();
        if (summarySyncedColumnModel != currentColumnModel) {
            currentColumnModel.addColumnModelListener(summaryColumnSyncListener);
            summarySyncedColumnModel = currentColumnModel;
        }

        summaryColumnFilterPanel.revalidate();
        summaryColumnFilterPanel.repaint();

        // 设置正确的preferredSize（宽度=列总宽度），确保setColumnHeaderView能正确显示
        updateColumnFilterPanelSize();

        // 延迟再次同步，确保表格布局完成后筛选控件位置正确
        SwingUtilities.invokeLater(() -> {
            syncColumnFilterPositions();
            updateColumnFilterPanelSize();
        });
    }

    /**
     * 更新列筛选面板的preferredSize（宽度=表格列总宽度）
     * 使用getPreferredWidth()而非getWidth()，因为数据加载后表格可能尚未完成布局
     */
    private void updateColumnFilterPanelSize() {
        if (summaryColumnFilterPanel == null || summaryFlowTable == null) return;
        int totalWidth = 0;
        for (int i = 0; i < summaryFlowTable.getColumnCount(); i++) {
            totalWidth += summaryFlowTable.getColumnModel().getColumn(i).getPreferredWidth();
        }
        if (totalWidth > 0) {
            summaryColumnFilterPanel.setPreferredSize(new Dimension(totalWidth, 28));
            summaryColumnFilterPanel.revalidate();
        }
    }

    /**
     * 同步列筛选控件位置与表格列宽（使用PreferredWidth确保布局前也能正确定位）
     */
    private void syncColumnFilterPositions() {
        for (int i = 0; i < summaryColumnFilterComponents.size() && i < summaryFlowTable.getColumnCount(); i++) {
            int colWidth = summaryFlowTable.getColumnModel().getColumn(i).getPreferredWidth();
            int x = 0;
            for (int j = 0; j < i; j++) {
                x += summaryFlowTable.getColumnModel().getColumn(j).getPreferredWidth();
            }
            summaryColumnFilterComponents.get(i).setBounds(x + 2, 2, colWidth - 4, 24);
        }
        updateColumnFilterPanelSize();
    }

    /**
     * 设置汇总流水表格右键菜单（复制单元格/复制整行 + 资金追踪）
     */
    private void setupSummaryContextMenu() {
        JPopupMenu popup = new JPopupMenu();
        Font menuFont = LABEL_FONT;
        java.awt.Insets menuMargin = new java.awt.Insets(4, 12, 4, 12);

        JMenuItem copyCell = new JMenuItem("复制单元格");
        copyCell.setFont(menuFont);
        copyCell.setMargin(menuMargin);
        copyCell.addActionListener(e -> {
            int row = summaryFlowTable.getSelectedRow();
            int col = summaryFlowTable.getSelectedColumn();
            if (row >= 0 && col >= 0) {
                Object val = summaryFlowTable.getValueAt(row, col);
                String text = val != null ? val.toString() : "";
                Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(text), null);
            }
        });
        popup.add(copyCell);

        JMenuItem copyRow = new JMenuItem("复制整行");
        copyRow.setFont(menuFont);
        copyRow.setMargin(menuMargin);
        copyRow.addActionListener(e -> {
            int row = summaryFlowTable.getSelectedRow();
            if (row >= 0) {
                StringBuilder sb = new StringBuilder();
                for (int c = 0; c < summaryFlowTable.getColumnCount(); c++) {
                    if (c > 0) sb.append("\t");
                    Object val = summaryFlowTable.getValueAt(row, c);
                    sb.append(val != null ? val.toString() : "");
                }
                Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(sb.toString()), null);
            }
        });
        popup.add(copyRow);

        // ===== 核查标注 =====
        popup.addSeparator();
        // 分组标题（普通 JMenuItem，不可触发，保证与其他菜单项文字左对齐）
        JMenuItem markLabel = new JMenuItem("标记为");
        markLabel.setFont(BODY_BOLD_FONT);
        markLabel.setMargin(menuMargin);
        markLabel.setEnabled(false);
        popup.add(markLabel);

        String[][] markItems = {
            {AnnotationRecord.STATUS_VERIFIED, "  已核查"},
            {AnnotationRecord.STATUS_ATTENTION, "  关注"},
            {AnnotationRecord.STATUS_KEY, "  重点"},
            {AnnotationRecord.STATUS_EXCLUDED, "  排除"}
        };
        for (String[] item : markItems) {
            JMenuItem mi = new JMenuItem(item[1]);
            mi.setFont(menuFont);
            mi.setMargin(menuMargin);
            mi.addActionListener(e -> {
                int viewRow = summaryFlowTable.getSelectedRow();
                if (viewRow < 0) return;
                int modelRow = summaryFlowTable.convertRowIndexToModel(viewRow);
                String fp = selectedSummaryRowFingerprint();
                if (fp == null) return;
                AnnotationService.setStatus(fp, item[0]);
                afterAnnotationChanged(modelRow);
            });
            popup.add(mi);
        }

        JMenuItem clearMark = new JMenuItem("清除标记");
        clearMark.setFont(menuFont);
        clearMark.setMargin(menuMargin);
        clearMark.addActionListener(e -> {
            int viewRow = summaryFlowTable.getSelectedRow();
            if (viewRow < 0) return;
            int modelRow = summaryFlowTable.convertRowIndexToModel(viewRow);
            String fp = selectedSummaryRowFingerprint();
            if (fp == null) return;
            AnnotationService.setStatus(fp, null);
            afterAnnotationChanged(modelRow);
        });
        popup.add(clearMark);

        JMenuItem editNote = new JMenuItem("添加或编辑批注");
        editNote.setFont(menuFont);
        editNote.setMargin(menuMargin);
        editNote.addActionListener(e -> {
            if (summaryFlowTable.getSelectedRow() >= 0) {
                showSummaryNoteDialog();
            }
        });
        popup.add(editNote);

        // 资金追踪分隔线
        popup.addSeparator();

        JMenuItem traceForward = new JMenuItem("正向追踪资金流向");
        traceForward.setFont(menuFont);
        traceForward.setMargin(menuMargin);
        traceForward.addActionListener(e -> {
            int viewRow = summaryFlowTable.getSelectedRow();
            if (viewRow >= 0) startSummaryTrace(viewRow, "forward");
        });
        popup.add(traceForward);

        JMenuItem traceBackward = new JMenuItem("反向追溯资金来源");
        traceBackward.setFont(menuFont);
        traceBackward.setMargin(menuMargin);
        traceBackward.addActionListener(e -> {
            int viewRow = summaryFlowTable.getSelectedRow();
            if (viewRow >= 0) startSummaryTrace(viewRow, "backward");
        });
        popup.add(traceBackward);

        JMenuItem clearTrace = new JMenuItem("清除追踪路径");
        clearTrace.setFont(menuFont);
        clearTrace.setMargin(menuMargin);
        clearTrace.addActionListener(e -> clearTraceState());
        popup.add(clearTrace);

        summaryFlowTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) { handlePopup(e, popup); }
            @Override
            public void mouseReleased(MouseEvent e) { handlePopup(e, popup); }
            private void handlePopup(MouseEvent e, JPopupMenu popup) {
                if (e.isPopupTrigger()) {
                    int row = summaryFlowTable.rowAtPoint(e.getPoint());
                    if (row >= 0) {
                        summaryFlowTable.setRowSelectionInterval(row, row);
                        popup.show(e.getComponent(), e.getX(), e.getY());
                    }
                }
            }
        });

        // 左键点击行时：记录点击位置 + 路径行选中
        summaryFlowTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) {
                    int viewRow = summaryFlowTable.rowAtPoint(e.getPoint());
                    if (viewRow >= 0) {
                        int modelRow = summaryFlowTable.convertRowIndexToModel(viewRow);
                        summaryLastClickedModelRow = modelRow; // 记录点击行（独立于选中状态）
                        if (!tracePathRows.isEmpty() && tracePathRows.contains(modelRow)) {
                            summaryFlowTable.setRowSelectionInterval(viewRow, viewRow);
                        }
                    }
                }
            }
        });
    }

    /**
     * 清除汇总流水所有筛选条件（顶部筛选栏 + 列筛选行）
     * 清除后滚动回用户最近点击/导航的行
     */
    private void clearSummaryFilters() {
        summaryKeywordField.setText("");
        summaryMinAmountField.setText("");
        summaryMaxAmountField.setText("");
        summaryStartDateField.setText("");
        summaryEndDateField.setText("");
        summaryHighlightActive = false;
        summaryHighlightNavIndex = -1;
        summaryHighlightCondKey = null;
        summarySourceRowFilter = null;
        clearTraceState();
        // 清除列筛选行
        for (JComponent comp : summaryColumnFilterComponents) {
            if (comp instanceof JTextField) {
                ((JTextField) comp).setText("");
            } else if (comp instanceof JComboBox) {
                ((JComboBox<?>) comp).setSelectedIndex(0);
            }
        }
        summaryFlowTable.clearSelection(); // 先清除旧选中，再应用筛选和滚动
        applySummaryFilter(); // 内部会调用 scrollToSummaryTargetRow() 滚动回目标行并重新选中
        summaryFlowTable.repaint();
    }

    /**
     * 顶部栏轻量级图例：去掉卡片背景/边框，只保留彩色文字+小圆点，节省空间。
     * 用户 hover 可看 tooltip 理解每个颜色对应的风险等级。
     */
    private JPanel createTopBarLegendPanel() {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        panel.setOpaque(false);
        panel.setToolTipText("异常风险字体色说明");

        JLabel title = new JLabel("风险:");
        title.setFont(SMALL_FONT);
        title.setForeground(TEXT_SECONDARY);
        panel.add(title);

        panel.add(createLegendDot(DANGER_COLOR, "极高/高", "极高风险"));
        panel.add(createLegendDot(WARNING_COLOR, "中", "中风险"));
        panel.add(createLegendDot(SUCCESS_COLOR, "低", "低风险"));

        anomalyLegendPanel = panel;
        return panel;
    }

    /** 带小色点的图例项（顶部栏紧凑版） */
    private JPanel createLegendDot(Color color, String text, String tooltip) {
        JPanel item = new JPanel(new FlowLayout(FlowLayout.LEFT, 3, 0));
        item.setOpaque(false);
        item.setToolTipText(tooltip);

        // 小色圆点（5px 正方形色块，带圆角效果）
        JLabel dot = new JLabel("●");
        dot.setFont(CAPTION_FONT);
        dot.setForeground(color);
        item.add(dot);

        JLabel label = new JLabel(text);
        label.setFont(SMALL_FONT);
        label.setForeground(color);
        item.add(label);

        return item;
    }

    // ==================== 汇总流水交互式资金追踪 ====================

    /**
     * 从指定行开始资金追踪
     * 递归匹配在后台线程执行（94万行全表扫描×至多20步会卡死EDT），完成后回 EDT 展示路径
     */
    private void startSummaryTrace(int viewRow, final String direction) {
        final int modelRow = summaryFlowTable.convertRowIndexToModel(viewRow);
        clearTraceState();
        traceStartRow = modelRow;
        traceDirection = direction;
        tracePathRows.add(modelRow);
        // 追踪中提示（结果算好后由 updateTracePathLabel 覆盖）
        if (tracePathLabel != null) {
            tracePathLabel.setText("【" + ("forward".equals(direction) ? "正向" : "反向") + "追踪】 正在后台扫描匹配，请稍候…");
            setTracePathLabelVisible(true);
        }
        final int taskVersion = summaryDataVersion;
        final List<List<String>> dataSnapshot = deduplicatedData;
        final TraceColumns columnsSnapshot = traceColumns;
        traceWorker = new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() {
                // 匹配索引随数据版本缓存：同一批数据多次追踪只建一次
                if (traceService == null || traceServiceVersion != taskVersion) {
                    traceService = new SummaryFlowTraceService(dataSnapshot, columnsSnapshot);
                    traceServiceVersion = taskVersion;
                }
                TraceResult result = traceService.trace(modelRow, direction);
                if (result == null) return null; // 已被取消
                // 回填追踪状态（done() 读取，与改造前同一内存可见性约定：后台任务完成后才进 done）
                tracePathRows.clear();
                tracePathRows.addAll(result.getPathRows());
                traceHasLoop = result.hasLoop();
                lastStepCandidateCount = result.getLastStepCandidateCount();
                previousAccountMatchedRows.clear();
                previousAccountMatchedRows.addAll(result.getPreviousAccountMatchedRows());
                return null;
            }

            @Override
            protected void done() {
                if (isCancelled()) return;
                try {
                    get();
                } catch (Exception e) {
                    System.err.println("[SummaryFlowPanel] 资金追踪失败: " + e.getMessage());
                }
                if (summaryDataVersion != taskVersion) return; // 追踪期间数据已重建，结果失效
                // 构建排序后的路径
                traceSortedPath = new ArrayList<>(tracePathRows);
                traceSortedPath.sort((a, b) -> getCellValue(a, summaryTimeColIndex).compareTo(getCellValue(b, summaryTimeColIndex)));
                // 初始步骤定位到起始行
                traceCurrentStepIndex = Math.max(0, traceSortedPath.indexOf(traceStartRow));
                updateTracePathLabel();
                applySummaryFilter(); // 只显示追踪路径中的行
                scrollToCurrentTraceStep();
                // 安装Enter键绑定
                installTraceKeyBinding();
            }
        };
        traceWorker.execute();
    }

    private void cancelTraceWorker() {
        if (traceWorker != null && !traceWorker.isDone()) traceWorker.cancel(true);
        traceWorker = null;
    }

    /** 安全获取表格单元格值 */
    private String getCellValue(int modelRow, int colIndex) {
        if (colIndex < 0 || colIndex >= summaryFlowTableModel.getColumnCount()) return "";
        Object val = summaryFlowTableModel.getValueAt(modelRow, colIndex);
        return val != null ? val.toString().trim() : "";
    }

    /** 归一化姓名：汇总流水定位（locateTransactionInSummary）按姓名匹配时使用，去除 NBSP、全角空格与所有空白字符 */
    private String normalizeName(String name) {
        if (name == null) return "";
        return name.replace('\u00a0', ' ').replace('\u3000', ' ').replaceAll("\\s+", "");
    }

    /** 解析时间字符串，支持 "yyyy-MM-dd HH:mm:ss"、"yyyy/MM/dd HH:mm"、"yyyy-MM-dd" 等格式（定位交易时使用） */
    private java.time.LocalDateTime parseTimeStr(String s) {
        if (s == null || s.trim().isEmpty()) return null;
        s = s.trim().replace('/', '-');
        try {
            if (s.length() >= 19) return java.time.LocalDateTime.parse(s.substring(0, 19), java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            if (s.length() >= 16) return java.time.LocalDateTime.parse(s.substring(0, 16), java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
            if (s.length() >= 10) return java.time.LocalDate.parse(s.substring(0, 10)).atStartOfDay();
        } catch (Exception e) { /* fallthrough */ }
        return null;
    }

    /** 清除追踪状态 */
    private void clearTraceState() {
        cancelTraceWorker(); // 取消后台追踪任务，防止旧结果在清除后回填
        tracePathRows.clear();
        traceSortedPath.clear();
        traceCurrentStepIndex = 0;
        traceStartRow = -1;
        traceDirection = null;
        lastStepCandidateCount = 0;
        traceHasLoop = false;
        previousAccountMatchedRows.clear();
        if (tracePathLabel != null) {
            tracePathLabel.setText("");
            setTracePathLabelVisible(false);
        }
        // 清除追踪后重新筛选以恢复显示所有行
        if (summaryFlowTable != null) applySummaryFilter();
    }

    /** 安装Enter/Backspace键绑定，用于逐步推进/回退追踪路径或高亮导航 */
    private void installTraceKeyBinding() {
        if (summaryFlowTable == null) return;
        // 避免重复安装
        if ("traceEnter".equals(summaryFlowTable.getClientProperty("traceKeyInstalled"))) return;
        summaryFlowTable.putClientProperty("traceKeyInstalled", "traceEnter");
        // 用WHEN_FOCUSED：表格自身获得焦点时优先命中，覆盖JTable默认的Enter→selectNextRow
        javax.swing.InputMap im = summaryFlowTable.getInputMap(JComponent.WHEN_FOCUSED);
        javax.swing.ActionMap am = summaryFlowTable.getActionMap();
        im.put(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ENTER, 0), "advanceTraceStep");
        am.put("advanceTraceStep", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                if (summaryHighlightActive) {
                    navigateHighlight(1); // Enter前进
                } else {
                    advanceTraceStep();
                }
            }
        });
        // Backspace 回退到上一步 / 高亮后退
        im.put(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_BACK_SPACE, 0), "retreatTraceStep");
        am.put("retreatTraceStep", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                if (summaryHighlightActive) {
                    navigateHighlight(-1); // Backspace后退
                } else {
                    retreatTraceStep();
                }
            }
        });
    }

    /** 按Enter键推进到追踪路径的下一步 */
    private void advanceTraceStep() {
        if (traceSortedPath.isEmpty()) return;
        int nextIndex;
        if ("forward".equals(traceDirection)) {
            nextIndex = traceCurrentStepIndex + 1;
        } else {
            nextIndex = traceCurrentStepIndex - 1;
        }
        if (nextIndex < 0 || nextIndex >= traceSortedPath.size()) return; // 到达终点，不再响应
        traceCurrentStepIndex = nextIndex;
        updateTracePathLabel();
        summaryFlowTable.repaint();
        scrollToCurrentTraceStep();
    }

    /** 按Backspace键回退到追踪路径的上一步（与Enter方向相反） */
    private void retreatTraceStep() {
        if (traceSortedPath.isEmpty()) return;
        int prevIndex;
        if ("forward".equals(traceDirection)) {
            prevIndex = traceCurrentStepIndex - 1;
        } else {
            prevIndex = traceCurrentStepIndex + 1;
        }
        if (prevIndex < 0 || prevIndex >= traceSortedPath.size()) return; // 到达起点，不再响应
        traceCurrentStepIndex = prevIndex;
        updateTracePathLabel();
        summaryFlowTable.repaint();
        scrollToCurrentTraceStep();
    }

    /** 更新路径摘要标签 */
    private void updateTracePathLabel() {
        if (tracePathLabel == null) return;
        if (tracePathRows.isEmpty()) {
            tracePathLabel.setText("");
            setTracePathLabelVisible(false);
            return;
        }
        StringBuilder sb = new StringBuilder();
        String dirLabel = "forward".equals(traceDirection) ? "正向" : "反向";
        String arrow = " → "; // 始终表示追踪方向（步骤顺序已反映正向/反向）
        String cpArrow = "→"; // 始终表示资金流向
        sb.append("【").append(dirLabel).append("追踪】 ");
        int step = 1;
        // 按时间排序路径步骤：正向升序（从源头到目标），反向降序（从目标回溯到源头）
        List<Integer> sortedPath = new ArrayList<>(tracePathRows);
        boolean isForward = "forward".equals(traceDirection);
        sortedPath.sort((a, b) -> {
            String ta = getCellValue(a, summaryTimeColIndex);
            String tb = getCellValue(b, summaryTimeColIndex);
            return isForward ? ta.compareTo(tb) : tb.compareTo(ta);
        });
        for (int r : sortedPath) {
            if (step > 1) sb.append(arrow);
            String name = getCellValue(r, summaryNameColIndex);
            String cp = getCellValue(r, summaryDebitCreditColIndex);
            String amt = getCellValue(r, summaryAmountColIndex);
            String cpName = "";
            int cpColIdx = -1;
            // 找对方名称列
            for (int c = 0; c < summaryFlowTableModel.getColumnCount(); c++) {
                Object h = summaryFlowTableModel.getColumnName(c);
                if (h != null && (h.toString().contains("对方名称") || h.toString().equals("交易对方"))) {
                    cpColIdx = c; break;
                }
            }
            if (cpColIdx >= 0) cpName = getCellValue(r, cpColIdx);
            // 曾用账号匹配的步骤显示⚠标识
            if (previousAccountMatchedRows.contains(r)) {
                sb.append("<font color='" + Colors.toHex(UIConstants.WARNING_ICON_FG) + "'>⚠</font>");
            }
            sb.append(step++).append(".");
            if (!cpName.isEmpty()) {
                // 进=资金从对方流向本人：对方在箭头前，本人在箭头后
                // 出=资金从本人流向对方：本人在箭头前，对方在箭头后
                if ("进".equals(cp)) {
                    sb.append(cpName).append(cpArrow);
                }
            }
            sb.append(name != null ? name : "?");
            sb.append("(").append(cp).append(amt).append(")");
            if (!cpName.isEmpty() && !"进".equals(cp)) {
                // 出：本人在前，箭头指向对方
                sb.append(cpArrow).append(cpName);
            }
        }
        if (tracePathRows.size() > 1) {
            sb.append(" （").append(traceCurrentStepIndex + 1).append("/").append(traceSortedPath.size()).append("步");
            if (lastStepCandidateCount > 1) {
                sb.append("，本步").append(lastStepCandidateCount).append("个候选");
            }
            if (traceHasLoop) {
                sb.append("，<font color='red'>疑似循环</font>");
            }
            sb.append("）");
        }
        tracePathLabel.setText("<html>" + sb.toString() + "</html>");
        setTracePathLabelVisible(true);
    }

    /** 滚动到当前追踪步骤 */
    private void scrollToCurrentTraceStep() {
        if (traceSortedPath.isEmpty() || traceCurrentStepIndex < 0 || traceCurrentStepIndex >= traceSortedPath.size()) return;
        int targetRow = traceSortedPath.get(traceCurrentStepIndex);
        int viewRow = summaryFlowTable.convertRowIndexToView(targetRow);
        if (viewRow >= 0) {
            summaryFlowTable.scrollRectToVisible(summaryFlowTable.getCellRect(viewRow, 0, true));
            summaryFlowTable.setRowSelectionInterval(viewRow, viewRow);
            // 延迟请求焦点，确保Enter/Backspace键绑定生效
            SwingUtilities.invokeLater(() -> summaryFlowTable.requestFocusInWindow());
        }
    }

    // ==================== 弹窗管理 ====================

    /**
     * 后台预热汇总流水弹窗——数据加载完成时调，让 JFrame peer / 字体 / Renderer
     * 在用户首次点击打开前就完成初始化，避免"首次打开慢、后续快"的感知。
     * 只创建不显示，后续 showDialog 直接 setVisible(true) 即可。
     */
    public void warmUpDialog() {
        if (summaryFlowDialog != null && summaryFlowDialog.isDisplayable()) return;
        Window owner = SwingUtilities.getWindowAncestor(this);
        summaryFlowDialog = new JFrame("汇总流水");
        summaryFlowDialog.setDefaultCloseOperation(JFrame.HIDE_ON_CLOSE);
        summaryFlowDialog.setSize(1200, 700);
        summaryFlowDialog.getContentPane().add(this, BorderLayout.CENTER);
        summaryFlowDialog.getRootPane().setDefaultButton(null);
        // 触发 peer 创建（不 setVisible，不会闪一下）
        summaryFlowDialog.pack();
        // pack() 会按内容重算尺寸，必须在 pack 之后重新定尺寸并居中，
        // 否则按旧尺寸算的中心点在 pack 改尺寸后就偏了（窗口不在屏幕/父窗中间）
        summaryFlowDialog.setSize(1200, 700);
        summaryFlowDialog.setLocationRelativeTo(owner);
        // 焦点监听只对同一个 owner 挂一次
        if (owner != null && owner != summaryFocusListenerOwner) {
            owner.addWindowFocusListener(new java.awt.event.WindowAdapter() {
                @Override
                public void windowGainedFocus(java.awt.event.WindowEvent e) {
                    if (summaryFlowDialog != null && summaryFlowDialog.isVisible() && summaryFlowDialog.isDisplayable()
                            && (summaryFlowDialog.getExtendedState() & JFrame.ICONIFIED) == 0) {
                        Rectangle dialogBounds = summaryFlowDialog.getBounds();
                        Rectangle ownerBounds = owner.getBounds();
                        if (dialogBounds.intersects(ownerBounds)) {
                            summaryFlowDialog.setVisible(false);
                        }
                    }
                }
            });
            summaryFocusListenerOwner = owner;
        }
    }

    /**
     * 显示汇总流水弹窗
     */
    public void showDialog() {
        boolean justCreated = false;
        if (summaryFlowDialog == null || !summaryFlowDialog.isDisplayable()) {
            justCreated = true;
            // 首次创建或上次被dispose后重建
            Window owner = SwingUtilities.getWindowAncestor(this);
            summaryFlowDialog = new JFrame("汇总流水");
            summaryFlowDialog.setDefaultCloseOperation(JFrame.HIDE_ON_CLOSE);
            summaryFlowDialog.setSize(1200, 700);
            summaryFlowDialog.setLocationRelativeTo(owner);
            // 用add而非setContentPane，保留root pane结构和标准标题栏按钮
            summaryFlowDialog.getContentPane().add(this, BorderLayout.CENTER);
            // 清除root pane默认按钮，防止Enter键被拦截
            summaryFlowDialog.getRootPane().setDefaultButton(null);
            // 主窗口获得焦点时，若弹窗可见且与主窗口同屏（bounds相交），自动隐藏弹窗避免遮挡
            // 弹窗可能被 dispose 后重建，焦点监听只对同一个 owner 挂一次，避免重复累积
            if (owner != null && owner != summaryFocusListenerOwner) {
                owner.addWindowFocusListener(new java.awt.event.WindowAdapter() {
                    @Override
                    public void windowGainedFocus(java.awt.event.WindowEvent e) {
                        if (summaryFlowDialog != null && summaryFlowDialog.isVisible() && summaryFlowDialog.isDisplayable()
                                && (summaryFlowDialog.getExtendedState() & JFrame.ICONIFIED) == 0) {
                            Rectangle dialogBounds = summaryFlowDialog.getBounds();
                            Rectangle ownerBounds = owner.getBounds();
                            if (dialogBounds.intersects(ownerBounds)) {
                                summaryFlowDialog.setVisible(false);
                            }
                        }
                    }
                });
                summaryFocusListenerOwner = owner;
            }
        }
        // 仅在首次创建时刷新数据，再次打开保留滚动位置和选中状态
        // 注意：数据加载完成时 BankFlowAnalysisTab 已经调过 update()，model 已有数据，
        //  justCreated 再调一遍是纯粹的重复 setDataVector + 列索引识别，跳过
        // if (justCreated) { update(); }
        // 恢复最小化状态
        if ((summaryFlowDialog.getExtendedState() & JFrame.ICONIFIED) != 0) {
            summaryFlowDialog.setExtendedState(JFrame.NORMAL);
        }
        // 普通打开时清掉上一次残留的追踪状态：蓝色追踪摘要条和"只显示路径行"的过滤
        // 不应出现在平时的汇总流水浏览里（穿透打开 showFiltered/showDialogAndHighlight 自带清理）
        clearTraceState();
        summaryFlowDialog.setVisible(true);
        // 置前加固：从模态弹窗（叠加明细/KPI下钻）内穿透时，普通 toFront 会被压在模态弹窗之下，
        // 瞬时置顶再取消，保证汇总流水框稳定弹到最前
        summaryFlowDialog.setAlwaysOnTop(true);
        summaryFlowDialog.toFront();
        summaryFlowDialog.setAlwaysOnTop(false);
        // 请求表格焦点，确保Enter键绑定生效
        SwingUtilities.invokeLater(() -> summaryFlowTable.requestFocusInWindow());
    }

    /**
     * 显示汇总流水弹窗并穿透定位到指定行
     * @param originalRow 异常交易的原始行数据（用于在 deduplicatedData 中匹配）
     */
    public void showDialogAndHighlight(List<String> originalRow) {
        showDialog();
        // 按内容匹配定位（延迟执行，确保 update 重建表格后再定位）
        final List<String> targetRow = originalRow;
        SwingUtilities.invokeLater(() -> {
            this.summaryHighlightRow = -1;
            if (targetRow != null && deduplicatedData != null) {
                for (int i = 1; i < deduplicatedData.size(); i++) {
                    List<String> row = deduplicatedData.get(i);
                    if (rowsEqual(row, targetRow)) {
                        this.summaryHighlightRow = i - 1;
                        this.summaryLastClickedModelRow = this.summaryHighlightRow;
                        break;
                    }
                }
            }
            if (summaryHighlightRow >= 0 && summaryHighlightRow < summaryFlowTableModel.getRowCount()) {
                int viewRow = summaryFlowTable.convertRowIndexToView(summaryHighlightRow);
                if (viewRow < 0) {
                    if (summarySorter != null && summarySorter.getRowFilter() != null) {
                        clearSummaryFilters();
                    }
                }
                viewRow = summaryFlowTable.convertRowIndexToView(summaryHighlightRow);
                if (viewRow >= 0) {
                    summaryFlowTable.setRowSelectionInterval(viewRow, viewRow);
                    summaryFlowTable.scrollRectToVisible(summaryFlowTable.getCellRect(viewRow, 0, true));
                    summaryFlowTable.repaint();
                    summaryFlowTable.requestFocusInWindow();
                }
            }
        });
    }

    /**
     * 按 deduplicatedData 数据行号直接穿透（0 基、不含表头）。
     * 与 showDialogAndHighlight 的内容匹配语义互不影响：行号有效时优先用它，O(1) 且重复行安全。
     */
    public void penetrateByIndex(int sourceRowIndex) {
        if (sourceRowIndex < 0) {
            return;
        }
        showDialog();
        SwingUtilities.invokeLater(() -> {
            this.summaryHighlightRow = -1;
            if (sourceRowIndex >= summaryFlowTableModel.getRowCount()) {
                return;
            }
            this.summaryHighlightRow = sourceRowIndex;
            this.summaryLastClickedModelRow = sourceRowIndex;
            int viewRow = summaryFlowTable.convertRowIndexToView(sourceRowIndex);
            if (viewRow < 0 && summarySorter != null && summarySorter.getRowFilter() != null) {
                clearSummaryFilters();
                viewRow = summaryFlowTable.convertRowIndexToView(sourceRowIndex);
            }
            if (viewRow >= 0) {
                summaryFlowTable.setRowSelectionInterval(viewRow, viewRow);
                summaryFlowTable.scrollRectToVisible(summaryFlowTable.getCellRect(viewRow, 0, true));
                summaryFlowTable.repaint();
                summaryFlowTable.requestFocusInWindow();
            }
        });
    }

    /**
     * 打开汇总流水弹窗并按关联人姓名筛选（列筛选+高亮双重过滤）
     * 由关联人员分析页签的"查看汇总流水"按钮触发
     * @param targetPerson 左侧目标人员（主体人）
     * @param counterparty 当前查看的关联人
     */
    public void showFiltered(String targetPerson, String counterparty) {
        showFiltered(targetPerson, counterparty, null, null, null);
    }

    /**
     * 打开汇总流水弹窗并按关联人+时间范围筛选（履历时间轴"可疑对手方"双击穿透用）
     * @param targetPerson 主体人
     * @param counterparty 可疑对手方
     * @param startMonth 任期起始月（含，可为 null）
     * @param endMonth   任期结束月（含，可为 null）
     */
    public void showFiltered(String targetPerson, String counterparty,
                             java.time.YearMonth startMonth, java.time.YearMonth endMonth) {
        showFiltered(targetPerson, counterparty, startMonth, endMonth, null);
    }

    /**
     * 同上，额外按借贷方向过滤（关注点证据跳转用）。
     * @param direction "进"/"出"，null 表示不限制方向
     */
    public void showFiltered(String targetPerson, String counterparty,
                             java.time.YearMonth startMonth, java.time.YearMonth endMonth,
                             String direction) {
        showDialog();
        SwingUtilities.invokeLater(() -> {
            // 0. 先清除所有已有筛选条件，防止旧筛选干扰
            summaryKeywordField.setText("");
            summaryMinAmountField.setText("");
            summaryMaxAmountField.setText("");
            summaryStartDateField.setText("");
            summaryEndDateField.setText("");
            summaryHighlightActive = false;
            summaryHighlightNavIndex = -1;
            summaryHighlightCondKey = null;
            summarySourceRowFilter = null;
            clearTraceState();
            for (JComponent comp : summaryColumnFilterComponents) {
                if (comp instanceof JTextField) {
                    ((JTextField) comp).setText("");
                } else if (comp instanceof JComboBox) {
                    ((JComboBox<?>) comp).setSelectedIndex(0);
                }
            }
            // 1. 列筛选：姓名列=目标人员，交易对方列=关联人（对手方为空时不过滤，避免筛出 "null"）
            if (summaryNameColIndex >= 0 && summaryNameColIndex < summaryColumnFilterComponents.size()) {
                JComponent comp = summaryColumnFilterComponents.get(summaryNameColIndex);
                if (comp instanceof JTextField) ((JTextField) comp).setText(targetPerson);
            }
            if (counterparty != null && !counterparty.trim().isEmpty()
                    && summaryCounterpartyNameColIndex >= 0
                    && summaryCounterpartyNameColIndex < summaryColumnFilterComponents.size()) {
                JComponent comp = summaryColumnFilterComponents.get(summaryCounterpartyNameColIndex);
                if (comp instanceof JTextField) ((JTextField) comp).setText("\"" + counterparty + "\"");
            }
            // 1.0 借贷方向（进/出）
            if (direction != null && !direction.trim().isEmpty()
                    && summaryDebitCreditColIndex >= 0
                    && summaryDebitCreditColIndex < summaryColumnFilterComponents.size()) {
                JComponent comp = summaryColumnFilterComponents.get(summaryDebitCreditColIndex);
                if (comp instanceof JComboBox) ((JComboBox<?>) comp).setSelectedItem(direction);
            }
            // 1.1 时间范围（任期起止月）
            if (startMonth != null) {
                summaryStartDateField.setText(startMonth.toString()); // yyyy-MM
            }
            if (endMonth != null) {
                summaryEndDateField.setText(endMonth.toString());
            }
            applySummaryFilter();
            // 2. 顶部高亮：关键词设为关联人姓名
            if (counterparty != null && !counterparty.trim().isEmpty()) {
                summaryKeywordField.setText(counterparty);
                applySummaryHighlight();
            }
            summaryHighlightNavIndex = -1;
            summaryHighlightCondKey = null;
            updateSummaryCountLabel();
            summaryFlowTable.requestFocusInWindow();
        });
    }

    /**
     * 打开汇总流水弹窗并按「主体 + 原始明细行号集合」筛选（交易类型统计的关系行双击穿透）。
     * 不依赖对手方文本精确匹配：名称被合并、改名或为空时，也能落到对应明细。
     */
    public void showFilteredBySourceRows(String targetPerson, String counterparty,
                                         Collection<Integer> sourceRowIndexes) {
        if (sourceRowIndexes == null || sourceRowIndexes.isEmpty()) {
            showFiltered(targetPerson, counterparty);
            return;
        }
        Set<Integer> rows = new TreeSet<>(sourceRowIndexes);
        showDialog();
        SwingUtilities.invokeLater(() -> {
            clearSummaryFilters();
            summarySourceRowFilter = rows;
            // 行号集合已经是对手方/子类的精确切片，不能再叠加「户名包含主体名」的条件：
            // 家庭成员名下账户的腿、户名带后缀或为空的腿会被二次过滤掉，
            // 导致笔数与金额小于分类层的同一口径（转出合计对不上）。
            summaryLastClickedModelRow = rows.iterator().next();
            summaryHighlightRow = -1;
            applySummaryFilter();
            updateSummaryCountLabel();
            summaryFlowTable.requestFocusInWindow();
        });
    }

    /**
     * 打开汇总流水弹窗并按「主体名 + 关键词」筛选。
     * 供刚性支出明细弹窗行穿透使用（如点「工资」→ 筛出摘要含"工资"的流水）。
     */
    public void showFilteredByKeyword(String targetPerson, String keyword) {
        showDialog();
        SwingUtilities.invokeLater(() -> {
            clearSummaryFilters();
            if (targetPerson != null && summaryNameColIndex >= 0
                    && summaryNameColIndex < summaryColumnFilterComponents.size()) {
                JComponent comp = summaryColumnFilterComponents.get(summaryNameColIndex);
                if (comp instanceof JTextField) ((JTextField) comp).setText(targetPerson);
            }
            if (keyword != null && !keyword.trim().isEmpty()) {
                summaryKeywordField.setText(keyword.trim());
            }
            applySummaryFilter();
            updateSummaryCountLabel();
            summaryFlowTable.requestFocusInWindow();
        });
    }

    /** 在汇总流水表中定位指定交易（按金额+时间+姓名匹配，金额按数值比较，避免1000.00与1000被判为不同） */
    public void locateTransactionInSummary(FundFlowAnalyzer.Transaction target) {
        if (summaryFlowTableModel == null || target == null) return;
        if (target.amount == null && target.time == null) return;

        String targetName = normalizeName(target.name != null ? target.name : "");
        int foundRow = -1;
        for (int r = 0; r < summaryFlowTableModel.getRowCount(); r++) {
            if (target.amount != null && !amountEquals(target.amount, getCellValue(r, summaryAmountColIndex))) {
                continue;
            }
            if (target.time != null && !timeEquals(target.time, getCellValue(r, summaryTimeColIndex))) {
                continue;
            }
            if (!targetName.isEmpty() && summaryNameColIndex >= 0
                    && !normalizeName(getCellValue(r, summaryNameColIndex)).equals(targetName)) {
                continue;
            }
            foundRow = r;
            break;
        }
        if (foundRow >= 0) {
            showDialog();
            // 清除已有筛选条件，确保目标行可见
            clearSummaryFilters();
            this.summaryLastClickedModelRow = foundRow;
            scrollToSummaryTargetRow();
            summaryFlowTable.repaint();
        }
    }

    /** 金额数值比较（忽略千分位、货币单位与小数位差异） */
    private boolean amountEquals(BigDecimal target, String cellText) {
        if (target == null) return false;
        BigDecimal rowAmount = parseAmountBigDecimal(cellText);
        return rowAmount != null && rowAmount.compareTo(target) == 0;
    }

    private BigDecimal parseAmountBigDecimal(String s) {
        if (s == null || s.trim().isEmpty()) return null;
        String t = s.trim().replace(",", "").replace("，", "").replace("元", "");
        try {
            return new BigDecimal(t);
        } catch (NumberFormatException e) {
            double d = parseAmountDouble(s);
            return Double.isNaN(d) ? null : BigDecimal.valueOf(d);
        }
    }

    /** 时间比较：统一解析为 LocalDateTime 后再比，兼容 yyyy/MM/dd、无秒等写法 */
    private boolean timeEquals(java.time.LocalDateTime target, String cellText) {
        if (target == null) return false;
        java.time.LocalDateTime rowTime = parseTimeStr(cellText);
        if (rowTime != null) return rowTime.equals(target);
        String text = cellText != null ? cellText.trim() : "";
        return target.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")).equals(text);
    }

    // ==================== 公共 API（供 BankFlowAnalysisTab / VisualizationPanel 调用） ====================

    /** 外部设置数据并刷新表格 */
    public void update(List<List<String>> deduplicatedData, List<String> headers) {
        this.deduplicatedData = deduplicatedData;
        this.dataHeaders = headers;
        update(); // 调用内部私有方法重建表格
    }

    public void setAnomalyRowRiskMap(Map<Integer, String> anomalyRowRiskMap) {
        this.anomalyRowRiskMap = anomalyRowRiskMap != null ? anomalyRowRiskMap : new HashMap<>();
    }

    public void setGenerateCallback(Runnable callback) {
        this.generateCallback = callback;
    }

    public void setOpenDirCallback(Runnable callback) {
        this.openDirCallback = callback;
    }

    public void setGenerateButtonEnabled(boolean enabled) {
        if (summaryGenerateBtn != null) {
            summaryGenerateBtn.setEnabled(enabled);
        }
    }

    /**
     * 导出用：按当前表格视图顺序快照可见行对应的模型行号（0 基）。
     * 无筛选且无排序时返回 null，表示视图与整表恒等，调用方直接按行号遍历；
     * 必须在 EDT 上调用（内部读取 JTable / RowSorter 的视图状态）。
     */
    public int[] snapshotVisibleRowsForExport() {
        if (summaryFlowTable == null || summaryFlowTableModel == null) return null;
        return snapshotVisibleModelRows(summaryFlowTable.getRowCount(),
                summaryFlowTableModel.getRowCount());
    }

    public void clearAll() {
        deduplicatedData = null;
        dataHeaders = null;
        anomalyRowRiskMap = new HashMap<>();
        summaryRowAnnotations = new AnnotationRecord[0];
        if (summaryFlowTableModel != null) {
            summaryFlowTableModel.clear();
        }
        if (summaryFlowDialog != null) {
            summaryFlowDialog.dispose();
            summaryFlowDialog = null;
        }
    }
}
