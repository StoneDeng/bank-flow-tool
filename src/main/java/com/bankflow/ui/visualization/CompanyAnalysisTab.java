package com.bankflow.ui.visualization;

import com.bankflow.analysis.AddressAnalyzer;
import com.bankflow.analysis.FundFlowAnalyzer;
import com.bankflow.model.PropertyRecord;
import com.bankflow.model.TransactionRecord;
import com.bankflow.ui.UIConstants;

import javax.swing.*;
import java.awt.*;
import java.util.List;

/**
 * 企业画像分析页签（企业主体时替换「人物画像分析」整组）。
 * 子页签：经营特征 / 资金爆发 / 地址聚集 / 高管股东 / 时间碰撞。
 * 「高管股东」合并原「关联自然人」「股东企业」，并补充与企业资金往来情况与人事档案两列。
 */
public class CompanyAnalysisTab extends JPanel {

    private final JTabbedPane subTabbedPane;
    private final CompanyOperationPanel operationPanel;
    private final FundBurstPanel fundBurstPanel;
    private final AddressCollisionTab addressCollisionTab;
    private final RelatedPartyPanel relatedPartyPanel;
    private final TimeCollisionPanel timeCollisionPanel;

    public CompanyAnalysisTab() {
        setLayout(new BorderLayout());
        setBackground(UIConstants.PAGE_BG);

        subTabbedPane = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
        subTabbedPane.setFont(UIConstants.LABEL_FONT);
        com.bankflow.ui.theme.UnderlineTabbedPaneUI.applySub(subTabbedPane);

        operationPanel = new CompanyOperationPanel();
        subTabbedPane.addTab("经营特征", operationPanel);

        // 资金爆发期：上方按大额进账事件聚段，下方对选中事件下钻上下游资金链路
        fundBurstPanel = new FundBurstPanel();
        subTabbedPane.addTab("资金爆发", fundBurstPanel);

        addressCollisionTab = new AddressCollisionTab();
        subTabbedPane.addTab("地址聚集", addressCollisionTab);

        // 高管股东：一个页签内切换「关联自然人 / 股东企业」，避免两张同构表各占一个页签
        relatedPartyPanel = new RelatedPartyPanel();
        subTabbedPane.addTab("高管股东", relatedPartyPanel);

        // 时间碰撞：人员任职区间 × 企业成立/资金爆发期，识别「任上成立、离任后兑现」
        timeCollisionPanel = new TimeCollisionPanel();
        subTabbedPane.addTab("时间碰撞", timeCollisionPanel);

        // 爆发期只算一次（资金爆发页签默认 50 万口径），结果复用推给时间碰撞页签
        fundBurstPanel.setBurstShareListener(timeCollisionPanel::setSharedBursts);

        add(subTabbedPane, BorderLayout.CENTER);
    }

    public void setSubject(String subjectName) {
        operationPanel.setSubject(subjectName);
        fundBurstPanel.setSubject(subjectName);
        timeCollisionPanel.setSubject(subjectName);
    }

    /** 当前主体的企业登记信息（壳指数用），须在 setTransactions 前推送 */
    public void setRegistration(com.bankflow.model.CompanyRegistration registration) {
        operationPanel.setRegistration(registration);
        timeCollisionPanel.setRegistration(registration);
    }

    public void setTransactions(List<TransactionRecord> transactions) {
        operationPanel.setTransactions(transactions);
        fundBurstPanel.setTransactions(transactions);
        relatedPartyPanel.setTransactions(transactions);
        timeCollisionPanel.setTransactions(transactions);
    }

    public void setAddressCollisionData(List<AddressAnalyzer.AddressCollisionResult> collisions,
                                        List<PropertyRecord> properties,
                                        List<AddressAnalyzer.AddressEntry> addresses) {
        addressCollisionTab.setAddressCollisionData(collisions, properties, addresses);
    }

    public void setAffiliations(java.util.List<com.bankflow.model.CompanyAffiliation> list) {
        relatedPartyPanel.setPersons(list);
        timeCollisionPanel.setAffiliations(list);
    }

    /** 左栏「目标人员」名单：时间碰撞页签的人员候选 */
    public void setPersonCandidates(java.util.List<String> names) {
        timeCollisionPanel.setPersonCandidates(names);
    }

    public void setShareholders(java.util.List<com.bankflow.model.CompanyAffiliation> list) {
        relatedPartyPanel.setShareholders(list);
    }

    public void setNavigateCallback(java.util.function.Consumer<String> callback) {
        relatedPartyPanel.setNavigateCallback(callback);
        // 地址聚集页签双击人员同样跳转对应分析主体
        addressCollisionTab.setNavigateCallback(callback);
    }

    /** 资金链路明细双击 → 定位到汇总流水 */
    public void setLocateCallback(java.util.function.Consumer<FundFlowAnalyzer.Transaction> callback) {
        fundBurstPanel.setLocateCallback(callback);
    }

    /** 刚性支出方块双击 → 按关键词穿透汇总流水 */
    public void setRigidPenetrateCallback(java.util.function.BiConsumer<String, String> callback) {
        operationPanel.setRigidPenetrateCallback(callback);
    }

    /**
     * 推送资金链路计算所需的全局流水（跨主体追踪）与当前企业主体。
     */
    public void setFundFlowSource(List<TransactionRecord> globalRecords, String subject) {
        fundBurstPanel.setFundFlowSource(globalRecords, subject);
    }

    public void clearAll() {
        operationPanel.clearAll();
        fundBurstPanel.clearAll();
        addressCollisionTab.clearAll();
        relatedPartyPanel.clearAll();
        timeCollisionPanel.clearAll();
    }
}
