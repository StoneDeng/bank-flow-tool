package com.bankflow.ui.visualization;

import com.bankflow.analysis.AnomalyDetector;
import com.bankflow.analysis.FundFlowAnalyzer.FundPath;
import com.bankflow.analysis.RelationshipAnalyzer.Relationship;
import com.bankflow.model.BankAccountInfo;
import com.bankflow.ui.SummaryFlowPanel;
import com.bankflow.ui.UIConstants;

import javax.swing.*;
import java.awt.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.List;

import static com.bankflow.ui.visualization.TabUIHelper.*;

/**
 * 资金流水页签 - 包含4个子页签：交易分类/异常交易/资金流向/账户画像
 * （汇总流水通过弹窗查看，由"查看汇总流水"按钮或异常交易双击触发）
 */
public class BankFlowAnalysisTab extends JPanel {

    private JTabbedPane subTabbedPane;

    // ======== 拆出的子面板 ========
    private AnomalyAnalysisPanel anomalyPanel;
    private RelationshipAnalysisPanel relationshipPanel;
    private FundFlowTrackingPanel fundFlowPanel;
    private AccountProfilePanel accountProfilePanel;
    private SummaryFlowPanel summaryFlowPanel;

    // ======== 保留字段（供子面板委托使用） ========
    private Map<String, String> familyMemberMap = new LinkedHashMap<>();
    private Map<String, List<BankAccountInfo>> bankAccountInfoMap;
    private String currentBankAccountPerson;

    // 延迟刷新：存储待更新的数据，仅在子页签可见时刷新
    private int dataVersion = 0;
    private final Map<Component, Integer> subTabRefreshVersion = new HashMap<>();
    // 异常交易
    private List<AnomalyDetector.AnomalyTransaction> pendingAnomalyTransactions;
    private String pendingTargetPerson;
    private Map<String, Integer> pendingAnomalyTypeCountMap;
    private BigDecimal pendingLargeAmountTotal, pendingCashAnomalyTotal, pendingWithdrawAnomalyTotal;
    private List<String> pendingHeaders;
    // 关联账号
    private List<Relationship> pendingRelationships;
    private com.bankflow.analysis.TransactionCategoryAnalyzer.Summary pendingCategorySummary;
    private String pendingRelTargetPerson;
    // 资金流向
    private List<FundPath> pendingFundPaths;
    // 账户画像
    private List<Map<String, Object>> pendingAccountProfileList;

    public BankFlowAnalysisTab() {
        setLayout(new BorderLayout());
        setBackground(PAGE_BG);

        subTabbedPane = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
        subTabbedPane.setFont(LABEL_FONT);
        com.bankflow.ui.theme.UnderlineTabbedPaneUI.applySub(subTabbedPane);

        // 1. 交易类型统计
        relationshipPanel = new RelationshipAnalysisPanel();
        relationshipPanel.setPenetrateCallback((person, name, sourceRows) -> {
            if (sourceRows != null && !sourceRows.isEmpty()) {
                summaryFlowPanel.showFilteredBySourceRows(person, name, sourceRows);
            } else {
                summaryFlowPanel.showFiltered(person, name);
            }
        });
        subTabbedPane.addTab("交易分类", relationshipPanel);

        // 2. 异常交易
        anomalyPanel = new AnomalyAnalysisPanel();
        anomalyPanel.setPenetrateCallback(row -> summaryFlowPanel.penetrate(row));
        subTabbedPane.addTab("异常交易", anomalyPanel);

        // 3. 资金流向追踪
        fundFlowPanel = new FundFlowTrackingPanel();
        fundFlowPanel.setLocateCallback(tx -> summaryFlowPanel.locateTransactionInSummary(tx));
        subTabbedPane.addTab("资金流向", fundFlowPanel);

        // 4. 账户画像
        accountProfilePanel = new AccountProfilePanel();
        subTabbedPane.addTab("账户画像", accountProfilePanel);

        // 5. 汇总流水面板（通过弹窗查看，不作为页签）
        summaryFlowPanel = new SummaryFlowPanel();

        add(subTabbedPane, BorderLayout.CENTER);

        // 子页签切换时触发延迟刷新
        subTabbedPane.addChangeListener(e -> {
            int idx = subTabbedPane.getSelectedIndex();
            if (idx < 0) return;
            Component comp = subTabbedPane.getComponentAt(idx);
            Integer lastRefresh = subTabRefreshVersion.get(comp);
            if (lastRefresh == null || lastRefresh < dataVersion) {
                refreshVisibleSubTab();
            }
        });
    }

    // ==================== 公共更新方法 ====================

    public void updateAnomalyAnalysis(List<AnomalyDetector.AnomalyTransaction> anomalyTransactions,
            String targetPerson, Map<String, Integer> anomalyTypeCountMap,
            BigDecimal largeAmountTotal, BigDecimal cashAnomalyTotal, BigDecimal withdrawAnomalyTotal, List<String> headers) {
        this.pendingAnomalyTransactions = anomalyTransactions;
        this.pendingTargetPerson = targetPerson;
        this.pendingHeaders = headers;
        this.pendingAnomalyTypeCountMap = anomalyTypeCountMap;
        this.pendingLargeAmountTotal = largeAmountTotal;
        this.pendingCashAnomalyTotal = cashAnomalyTotal;
        this.pendingWithdrawAnomalyTotal = withdrawAnomalyTotal;
        dataVersion++;
    }

    public void updateSummaryFlow(List<List<String>> deduplicatedData, List<String> headers) {
        summaryFlowPanel.update(deduplicatedData, headers);
        // 后台预热：数据加载完成后提前创建 JFrame（不显示），让 AWT peer / 字体 / Renderer
        // 完成冷启动初始化，避免用户首次打开时感知到"第一次慢、后续快"
        if (deduplicatedData != null && deduplicatedData.size() > 1) {
            javax.swing.SwingUtilities.invokeLater(summaryFlowPanel::warmUpDialog);
        }
    }

    public void setAnomalyRowRiskMap(Map<Integer, String> anomalyRowRiskMap) {
        summaryFlowPanel.setAnomalyRowRiskMap(anomalyRowRiskMap);
    }

    public void setGenerateCallback(Runnable callback) {
        summaryFlowPanel.setGenerateCallback(callback);
    }

    /**
     * 导出用：当前汇总流水表格视图可见行对应的模型行号（按视图顺序）；null=无筛选无排序的整表恒等顺序。
     * 必须在 EDT 上调用。
     */
    public int[] snapshotSummaryVisibleRowsForExport() {
        return summaryFlowPanel != null ? summaryFlowPanel.snapshotVisibleRowsForExport() : null;
    }

    public void setOpenDirCallback(Runnable callback) {
        summaryFlowPanel.setOpenDirCallback(callback);
    }

    public void setGenerateButtonEnabled(boolean enabled) {
        summaryFlowPanel.setGenerateButtonEnabled(enabled);
    }

    public void showSummaryFlowDialog() {
        summaryFlowPanel.showDialog();
    }

    public void showAnomalyType(String type) {
        selectSubTab("异常交易");
        doUpdateAnomalyAnalysis();
        anomalyPanel.showAnomalyType(type);
    }

    public void showTransactionTypeStatistics() {
        selectSubTab("交易分类");
        doUpdateRelationshipAnalysis();
    }

    private void selectSubTab(String title) {
        for (int i = 0; i < subTabbedPane.getTabCount(); i++) {
            if (title.equals(subTabbedPane.getTitleAt(i))) {
                subTabbedPane.setSelectedIndex(i);
                return;
            }
        }
    }

    /**
     * 供其他页签穿透：打开汇总流水弹窗并定位到指定原始行。
     */
    public void penetrateSummary(List<String> originalRow) {
        if (summaryFlowPanel != null && originalRow != null) {
            summaryFlowPanel.penetrate(originalRow);
        }
    }

    /**
     * 按 deduplicatedData 数据行号直接定位（0 基、不含表头）。
     */
    public void penetrateSummaryByIndex(int sourceRowIndex) {
        if (summaryFlowPanel != null && sourceRowIndex >= 0) {
            summaryFlowPanel.penetrateByIndex(sourceRowIndex);
        }
    }

    public void showSummaryFlowFiltered(String targetPerson, String counterparty) {
        summaryFlowPanel.showFiltered(targetPerson, counterparty);
    }

    public void showSummaryFlowFiltered(String targetPerson, String counterparty,
                                        java.time.YearMonth startMonth, java.time.YearMonth endMonth) {
        summaryFlowPanel.showFiltered(targetPerson, counterparty, startMonth, endMonth);
    }

    /** 证据跳转：额外按借贷方向（进/出）过滤 */
    public void showSummaryFlowFiltered(String targetPerson, String counterparty,
                                        java.time.YearMonth startMonth, java.time.YearMonth endMonth,
                                        String direction) {
        summaryFlowPanel.showFiltered(targetPerson, counterparty, startMonth, endMonth, direction);
    }

    /** 供其他页签穿透：打开汇总流水并按主体名 + 关键词筛选（如刚性支出类别） */
    public void showSummaryFlowKeywordFiltered(String targetPerson, String keyword) {
        summaryFlowPanel.showFilteredByKeyword(targetPerson, keyword);
    }

    /**
     * 供其他页签穿透：打开汇总流水并按原始明细行号集合筛选（如房产/车辆对撞的付款明细）。
     */
    public void showSummaryFlowBySourceRows(String targetPerson, String counterparty,
                                            java.util.Collection<Integer> sourceRowIndexes) {
        if (summaryFlowPanel != null) {
            summaryFlowPanel.showFilteredBySourceRows(targetPerson, counterparty, sourceRowIndexes);
        }
    }

    /**
     * 资金链路明细定位到汇总流水（企业画像的资金链路页签复用人员版入口）。
     */
    public void locateFundFlowTransaction(com.bankflow.analysis.FundFlowAnalyzer.Transaction tx) {
        if (summaryFlowPanel != null && tx != null) {
            summaryFlowPanel.locateTransactionInSummary(tx);
        }
    }

    public java.awt.Window getSummaryOwnerWindow() {
        return summaryFlowPanel.getOwnerWindow();
    }

    public void updateRelationshipAnalysis(List<Relationship> relationships, String targetPerson,
                                           com.bankflow.analysis.TransactionCategoryAnalyzer.Summary categorySummary) {
        this.pendingRelationships = relationships;
        this.pendingRelTargetPerson = targetPerson;
        this.pendingCategorySummary = categorySummary;
    }

    /**
     * 手工分类调整保存后通知外层就地刷新当前主体分类：分类阶段重读案件覆盖表，
     * 汇总/子类筛选/结余/导出随之更新，界面不另算一遍。
     */
    public void setManualCategoryChangedCallback(
            java.util.function.BiConsumer<java.util.List<com.bankflow.model.TransactionRecord>, String> callback) {
        if (relationshipPanel != null) relationshipPanel.setManualCategoryChanged(callback);
    }

    public void setFamilyMemberMap(Map<String, String> familyMap) {
        this.familyMemberMap = new LinkedHashMap<>();
        if (familyMap != null) {
            for (Map.Entry<String, String> entry : familyMap.entrySet()) {
                this.familyMemberMap.put(entry.getKey().trim(), entry.getValue());
            }
        }
    }

    public void updateFundFlowTracking(List<FundPath> fundPaths) {
        this.pendingFundPaths = fundPaths;
    }

    public void updateAccountProfilePanel(String targetPerson, List<Map<String, Object>> accountProfileList) {
        this.pendingAccountProfileList = accountProfileList;
    }

    public void setBankAccountInfoMap(String targetPerson, Map<String, List<BankAccountInfo>> bankAccountInfoMap) {
        this.bankAccountInfoMap = bankAccountInfoMap;
        this.currentBankAccountPerson = targetPerson;
    }

    /**
     * 只刷新当前可见的子页签，其余延迟到切换时再刷新
     */
    public void refreshVisibleSubTab() {
        int idx = subTabbedPane.getSelectedIndex();
        Component comp = (idx >= 0) ? subTabbedPane.getComponentAt(idx) : null;

        if (comp == anomalyPanel) {
            doUpdateAnomalyAnalysis();
        } else if (comp == relationshipPanel) {
            doUpdateRelationshipAnalysis();
        } else if (comp == fundFlowPanel) {
            doUpdateFundFlowTracking();
        } else if (comp == accountProfilePanel) {
            doUpdateAccountProfilePanel();
        }
        if (comp != null) {
            subTabRefreshVersion.put(comp, dataVersion);
        }
    }

    private void doUpdateAnomalyAnalysis() {
        anomalyPanel.update(pendingAnomalyTransactions, pendingTargetPerson,
                pendingAnomalyTypeCountMap, pendingLargeAmountTotal, pendingCashAnomalyTotal, pendingWithdrawAnomalyTotal,
                pendingHeaders);
    }

    private void doUpdateRelationshipAnalysis() {
        relationshipPanel.setFamilyMemberMap(familyMemberMap);
        relationshipPanel.update(pendingRelationships, pendingRelTargetPerson, pendingCategorySummary);
    }

    private void doUpdateFundFlowTracking() {
        fundFlowPanel.update(pendingFundPaths, pendingTargetPerson);
    }

    private void doUpdateAccountProfilePanel() {
        if (accountProfilePanel == null) return;
        accountProfilePanel.setBankAccountInfoMap(currentBankAccountPerson, bankAccountInfoMap);
        accountProfilePanel.update(currentBankAccountPerson, pendingAccountProfileList);
    }

    public void clearAll() {
        if (anomalyPanel != null) anomalyPanel.clearAll();
        if (relationshipPanel != null) relationshipPanel.clearAll();
        if (fundFlowPanel != null) fundFlowPanel.clearAll();
        if (accountProfilePanel != null) accountProfilePanel.clearAll();
        if (summaryFlowPanel != null) summaryFlowPanel.clearAll();
    }
}
