package com.bankflow.ui.visualization;

import com.bankflow.analysis.FundFlowAnalyzer;
import com.bankflow.model.BurstPeriod;
import com.bankflow.model.TransactionRecord;
import com.bankflow.ui.UIConstants;

import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.function.Consumer;

/**
 * 企业画像页签（企业主体时替换「人物画像」整组）。
 * 子页签：资金爆发 / 高管股东。
 * 地址聚集、时间碰撞统一收进「关系与碰撞」。
 */
public class CompanyAnalysisTab extends JPanel {

    private final JTabbedPane subTabbedPane;
    private final FundBurstPanel fundBurstPanel;
    private final RelatedPartyPanel relatedPartyPanel;

    public CompanyAnalysisTab() {
        setLayout(new BorderLayout());
        setBackground(UIConstants.PAGE_BG);

        subTabbedPane = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
        subTabbedPane.setFont(UIConstants.LABEL_FONT);
        com.bankflow.ui.theme.UnderlineTabbedPaneUI.applySub(subTabbedPane);

        // 资金爆发期：上方按大额进账事件聚段，下方对选中事件下钻上下游资金链路
        fundBurstPanel = new FundBurstPanel();
        subTabbedPane.addTab("资金爆发", fundBurstPanel);

        // 高管股东：一个页签内切换「关联自然人 / 股东企业」，避免两张同构表各占一个页签
        relatedPartyPanel = new RelatedPartyPanel();
        subTabbedPane.addTab("高管股东", relatedPartyPanel);

        add(subTabbedPane, BorderLayout.CENTER);
    }

    public void setSubject(String subjectName) {
        fundBurstPanel.setSubject(subjectName);
    }

    public void setTransactions(List<TransactionRecord> transactions) {
        fundBurstPanel.setTransactions(transactions);
        relatedPartyPanel.setTransactions(transactions);
    }

    /** 资金爆发期（默认 50 万口径）跨页签共享给「关系与碰撞 → 时间碰撞」 */
    public void setBurstShareListener(Consumer<List<BurstPeriod>> listener) {
        fundBurstPanel.setBurstShareListener(listener);
    }

    /** 关联自然人（股东 / 董监高） */
    public void setAffiliations(java.util.List<com.bankflow.model.CompanyAffiliation> list) {
        relatedPartyPanel.setPersons(list);
    }

    public void setShareholders(java.util.List<com.bankflow.model.CompanyAffiliation> list) {
        relatedPartyPanel.setShareholders(list);
    }

    public void setNavigateCallback(java.util.function.Consumer<String> callback) {
        relatedPartyPanel.setNavigateCallback(callback);
    }

    /** 资金链路明细双击 → 定位到汇总流水 */
    public void setLocateCallback(java.util.function.Consumer<FundFlowAnalyzer.Transaction> callback) {
        fundBurstPanel.setLocateCallback(callback);
    }

    /**
     * 推送资金链路计算所需的全局流水（跨主体追踪）与当前企业主体。
     */
    public void setFundFlowSource(List<TransactionRecord> globalRecords, String subject) {
        fundBurstPanel.setFundFlowSource(globalRecords, subject);
    }

    public void clearAll() {
        fundBurstPanel.clearAll();
        relatedPartyPanel.clearAll();
    }
}
