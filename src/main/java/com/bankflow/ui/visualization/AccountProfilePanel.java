package com.bankflow.ui.visualization;

import com.bankflow.model.BankAccountInfo;
import com.bankflow.ui.UIConstants;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.util.*;
import java.util.List;

import static com.bankflow.ui.visualization.TabUIHelper.*;

/**
 * 银行账户画像面板
 * 职责：账户列表 + 焦点详情面板 + 银行信息卡
 */
public class AccountProfilePanel extends JPanel {

    private JPanel leftAccountPanel;
    private JList<String> accountList;
    private DefaultListModel<String> accountListModel;
    private JScrollPane accountListScrollPane;
    private JPanel rightFocusPanel;
    private JLabel focusIncomeLabel, focusExpenseLabel, focusNetFlowLabel;
    private JLabel focusTransactionCountLabel, focusFirstTimeLabel, focusLastTimeLabel;
    private JLabel focusRiskLevelLabel, focusConcentrationLabel, focusMaxAmountLabel;
    private JLabel focusCounterpartyCountLabel, focusFastInFastOutLabel, focusFundFlowLabel;
    private JLabel focusActiveDaysLabel;
    private JLabel bankNameLabel, bankCardNoLabel, bankAccountTypeLabel;
    private JLabel bankStatusLabel, bankOpenDateLabel, bankBalanceLabel;
    private JPanel bankInfoCard;
    private List<Map<String, Object>> currentAccountProfileList;
    private Map<String, List<BankAccountInfo>> bankAccountInfoMap;
    private String currentBankAccountPerson;
    private List<BankAccountInfo> currentBankAccountOnlyList;

    public AccountProfilePanel() {
        setLayout(new BorderLayout());
        add(createProfilePanel(), BorderLayout.CENTER);
    }

    public void setBankAccountInfoMap(String targetPerson, Map<String, List<BankAccountInfo>> map) {
        this.currentBankAccountPerson = targetPerson;
        this.bankAccountInfoMap = map;
    }

    public void update(String targetPerson, List<Map<String, Object>> accountProfileList) {
        this.currentAccountProfileList = accountProfileList;
        this.currentBankAccountOnlyList = new ArrayList<>();
        accountListModel.clear();

        // 收集交易数据中的账号集合
        Set<String> transactionAccounts = new LinkedHashSet<>();
        if (currentAccountProfileList != null) {
            for (Map<String, Object> profile : currentAccountProfileList) {
                String account = String.valueOf(profile.getOrDefault("账户账号", ""));
                if (!account.isEmpty() && !"未知账号".equals(account)) {
                    transactionAccounts.add(account);
                }
            }
        }

        // 1. 添加交易行为账号
        if (currentAccountProfileList != null && !currentAccountProfileList.isEmpty()) {
            for (Map<String, Object> profile : currentAccountProfileList) {
                String account = String.valueOf(profile.getOrDefault("账户账号", "未知账号"));
                String riskLevel = String.valueOf(profile.getOrDefault("风险等级", ""));
                Integer riskScore = (Integer) profile.getOrDefault("风险评分", 0);
                accountListModel.addElement(account + " [" + riskLevel + "-" + riskScore + "分]");
            }
        }

        // 2. 追加仅来自银行账户信息、未匹配交易账号的账户
        if (bankAccountInfoMap != null && currentBankAccountPerson != null) {
            List<BankAccountInfo> personAccounts = bankAccountInfoMap.get(currentBankAccountPerson);
            if (personAccounts != null) {
                for (BankAccountInfo info : personAccounts) {
                    if (info.getCardNo() != null && !transactionAccounts.contains(info.getCardNo())) {
                        currentBankAccountOnlyList.add(info);
                        String statusTag = "销户".equals(info.getAccountStatus()) ? "已销户" : "仅账户信息";
                        accountListModel.addElement(info.getCardNo() + " [" + statusTag + "]");
                    }
                }
            }
        }

        if (accountListModel.getSize() > 0) {
            accountList.setSelectedIndex(0);
            if (currentAccountProfileList != null && !currentAccountProfileList.isEmpty()) {
                updateFocusPanel(currentAccountProfileList.get(0));
            } else if (!currentBankAccountOnlyList.isEmpty()) {
                updateFocusPanelForBankOnly(currentBankAccountOnlyList.get(0));
            }
        } else {
            accountListModel.addElement("暂无账户数据");
            clearFocusPanel();
        }
        revalidate();
        repaint();
    }

    public void clearAll() {
        currentAccountProfileList = null;
        currentBankAccountOnlyList = null;
        if (accountListModel != null) accountListModel.clear();
        clearFocusPanel();
    }

    // ==================== 以下为原文搬出的代码 ====================

    private JPanel createProfilePanel() {
        JPanel panel = new JPanel(new BorderLayout(10, 10));
        panel.setBorder(new EmptyBorder(8, 0, 0, 0));
        panel.setBackground(PAGE_BG);

        JSplitPane splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
        splitPane.setDividerLocation(280);
        splitPane.setDividerSize(4);
        splitPane.setBackground(PAGE_BG);
        splitPane.setBorder(null);

        // 左侧：账户列表（白色圆角卡片 + 小标题）
        leftAccountPanel = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        leftAccountPanel.setBackground(CARD_BG);
        leftAccountPanel.setBorder(BorderFactory.createCompoundBorder(
            new com.bankflow.ui.theme.RoundedLineBorder(BORDER_LIGHT, UIConstants.RADIUS_MD),
            new EmptyBorder(UIConstants.SPACING_MD, UIConstants.SPACING_SM,
                    UIConstants.SPACING_MD, UIConstants.SPACING_SM)));
        JLabel accountListTitle = new JLabel("账户列表");
        accountListTitle.setFont(SUBTITLE_FONT);
        accountListTitle.setBorder(new EmptyBorder(0, UIConstants.SPACING_SM, 0, 0));
        leftAccountPanel.add(accountListTitle, BorderLayout.NORTH);

        accountListModel = new DefaultListModel<>();
        accountList = new JList<>(accountListModel);
        accountList.setFont(UIConstants.TABLE_BODY_FONT);
        accountList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        accountList.setCellRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 8));
                if (isSelected) {
                    setBackground(UIConstants.PRIMARY_LIGHT); setForeground(UIConstants.PRIMARY_COLOR);
                    setFont(UIConstants.TABLE_BOLD_FONT);
                    setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 3, 0, 0, UIConstants.PRIMARY_COLOR), BorderFactory.createEmptyBorder(6, 9, 6, 8)));
                } else {
                    setBackground(index % 2 == 0 ? Color.WHITE : UIConstants.SECTION_BG);
                    setForeground(UIConstants.TEXT_PRIMARY); setFont(UIConstants.TABLE_BODY_FONT);
                }
                setOpaque(true); return this;
            }
        });
        accountList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && accountList.getSelectedIndex() >= 0) {
                int idx = accountList.getSelectedIndex();
                int profileSize = currentAccountProfileList != null ? currentAccountProfileList.size() : 0;
                if (idx < profileSize) {
                    updateFocusPanel(currentAccountProfileList.get(idx));
                } else if (currentBankAccountOnlyList != null && idx - profileSize < currentBankAccountOnlyList.size()) {
                    updateFocusPanelForBankOnly(currentBankAccountOnlyList.get(idx - profileSize));
                }
            }
        });

        accountListScrollPane = new JScrollPane(accountList);
        accountListScrollPane.setBorder(null);
        leftAccountPanel.add(accountListScrollPane, BorderLayout.CENTER);
        splitPane.setLeftComponent(leftAccountPanel);

        rightFocusPanel = createFocusPanel();
        splitPane.setRightComponent(rightFocusPanel);
        panel.add(splitPane, BorderLayout.CENTER);
        return panel;
    }

    private JPanel createFocusPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, UIConstants.SPACING_SM));
        panel.setBackground(CARD_BG);
        panel.setBorder(BorderFactory.createCompoundBorder(
            new com.bankflow.ui.theme.RoundedLineBorder(BORDER_LIGHT, UIConstants.RADIUS_MD),
            new EmptyBorder(UIConstants.SPACING_MD, UIConstants.SPACING_LG,
                    UIConstants.SPACING_MD, UIConstants.SPACING_LG)));

        JLabel focusTitle = new JLabel("账户详情");
        focusTitle.setFont(SUBTITLE_FONT);
        focusTitle.setForeground(TEXT_PRIMARY);
        panel.add(focusTitle, BorderLayout.NORTH);

        JPanel contentPanel = new JPanel();
        contentPanel.setLayout(new BoxLayout(contentPanel, BoxLayout.Y_AXIS));
        contentPanel.setOpaque(false);
        contentPanel.setBorder(null);

        // ======== 1. 账户基本信息 ========
        bankInfoCard = createInfoCard("账户基本信息");
        JPanel bankGrid = new JPanel(new GridLayout(2, 3, 12, 4));
        bankGrid.setBackground(Color.WHITE);
        bankGrid.setMaximumSize(new Dimension(Integer.MAX_VALUE, 60));
        bankNameLabel = createKeyValueLabel("开户行", "-");
        bankGrid.add(bankNameLabel);
        bankCardNoLabel = createKeyValueLabel("卡号", "-");
        bankGrid.add(bankCardNoLabel);
        bankAccountTypeLabel = createKeyValueLabel("账户类型", "-");
        bankGrid.add(bankAccountTypeLabel);
        bankStatusLabel = createKeyValueLabel("状态", "-");
        bankGrid.add(bankStatusLabel);
        bankOpenDateLabel = createKeyValueLabel("开户日", "-");
        bankGrid.add(bankOpenDateLabel);
        bankBalanceLabel = createKeyValueLabel("余额", "-");
        bankGrid.add(bankBalanceLabel);
        bankInfoCard.add(bankGrid, BorderLayout.CENTER);
        contentPanel.add(bankInfoCard);
        contentPanel.add(Box.createVerticalStrut(8));

        // ======== 2. 收支概况 ========
        JPanel flowInfoCard = createInfoCard("收支概况");
        JPanel flowGrid = new JPanel(new GridLayout(2, 2, 12, 4));
        flowGrid.setBackground(Color.WHITE);
        flowGrid.setMaximumSize(new Dimension(Integer.MAX_VALUE, 56));
        focusIncomeLabel = createKeyValueLabel("总收入", "0");
        focusIncomeLabel.setForeground(SUCCESS_COLOR);
        flowGrid.add(focusIncomeLabel);
        focusExpenseLabel = createKeyValueLabel("总支出", "0");
        focusExpenseLabel.setForeground(DANGER_COLOR);
        flowGrid.add(focusExpenseLabel);
        focusNetFlowLabel = createKeyValueLabel("轧差", "0");
        flowGrid.add(focusNetFlowLabel);
        focusTransactionCountLabel = createKeyValueLabel("交易笔数", "0笔");
        flowGrid.add(focusTransactionCountLabel);
        flowInfoCard.add(flowGrid, BorderLayout.CENTER);
        contentPanel.add(flowInfoCard);
        contentPanel.add(Box.createVerticalStrut(8));

        // ======== 3. 办案关注点 ========
        JPanel basicInfoCard = createInfoCard("办案关注点");
        JPanel basicGrid = new JPanel(new GridLayout(3, 2, 12, 4));
        basicGrid.setBackground(Color.WHITE);
        basicGrid.setMaximumSize(new Dimension(Integer.MAX_VALUE, 80));
        focusRiskLevelLabel = createKeyValueLabel("风险等级", "未评估");
        basicGrid.add(focusRiskLevelLabel);
        focusFundFlowLabel = createKeyValueLabel("资金流向", "-");
        basicGrid.add(focusFundFlowLabel);
        focusFirstTimeLabel = createKeyValueLabel("首次使用", "-");
        basicGrid.add(focusFirstTimeLabel);
        focusLastTimeLabel = createKeyValueLabel("最后使用", "-");
        basicGrid.add(focusLastTimeLabel);
        focusActiveDaysLabel = createKeyValueLabel("有交易天数", "-");
        basicGrid.add(focusActiveDaysLabel);
        basicInfoCard.add(basicGrid, BorderLayout.CENTER);
        contentPanel.add(basicInfoCard);
        contentPanel.add(Box.createVerticalStrut(8));

        // ======== 4. 重点关注 ========
        JPanel focusInfoCard = createInfoCard("重点关注");
        JPanel focusGrid = new JPanel(new GridLayout(2, 2, 12, 4));
        focusGrid.setBackground(Color.WHITE);
        focusGrid.setMaximumSize(new Dimension(Integer.MAX_VALUE, 56));
        focusMaxAmountLabel = createKeyValueLabel("最大单笔", "0");
        focusMaxAmountLabel.setForeground(WARNING_COLOR);
        focusGrid.add(focusMaxAmountLabel);
        focusConcentrationLabel = createKeyValueLabel("集中度", "0%");
        focusGrid.add(focusConcentrationLabel);
        focusCounterpartyCountLabel = createKeyValueLabel("交易对手数", "0");
        focusGrid.add(focusCounterpartyCountLabel);
        focusFastInFastOutLabel = createKeyValueLabel("快进快出", "-");
        focusGrid.add(focusFastInFastOutLabel);
        focusInfoCard.add(focusGrid, BorderLayout.CENTER);
        contentPanel.add(focusInfoCard);

        panel.add(contentPanel, BorderLayout.CENTER);
        return panel;
    }

    private JPanel createInfoCard(String title) {
        JPanel card = new JPanel(new BorderLayout(5, 5));
        card.setBackground(CARD_BG);
        card.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 3, 0, 0, PRIMARY_COLOR),
                new com.bankflow.ui.theme.RoundedLineBorder(BORDER_LIGHT, UIConstants.RADIUS_SM)),
            BorderFactory.createEmptyBorder(UIConstants.SPACING_SM + 2, UIConstants.SPACING_MD,
                    UIConstants.SPACING_SM + 2, UIConstants.SPACING_MD)));
        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(UIConstants.BODY_BOLD_FONT);
        titleLabel.setForeground(TEXT_PRIMARY);
        card.add(titleLabel, BorderLayout.NORTH);
        return card;
    }

    /** 键值对标签：与左侧账户列表同为 13pt，不再靠 HTML font-size 放大 */
    private JLabel createKeyValueLabel(String key, String value) {
        JLabel label = new JLabel(formatKeyValue(key, value));
        label.setFont(UIConstants.LABEL_FONT);
        return label;
    }

    private void updateFocusPanel(Map<String, Object> profile) {
        if (profile == null) { clearFocusPanel(); return; }
        focusIncomeLabel.setText(formatKeyValue("总收入", String.valueOf(profile.getOrDefault("总收入(元)", "-"))));
        focusExpenseLabel.setText(formatKeyValue("总支出", String.valueOf(profile.getOrDefault("总支出(元)", "-"))));
        focusNetFlowLabel.setText(formatKeyValue("轧差", String.valueOf(profile.getOrDefault("轧差(元)", "-"))));
        focusFundFlowLabel.setText(formatKeyValue("资金流向", String.valueOf(profile.getOrDefault("资金流向", "-"))));
        focusTransactionCountLabel.setText(formatKeyValue("交易笔数", profile.getOrDefault("交易笔数", "0") + "笔"));
        String riskLevel = String.valueOf(profile.getOrDefault("风险等级", ""));
        String riskColor = com.bankflow.ui.theme.Colors.toHex(UIConstants.STATE_GOOD_FG);
        if (riskLevel.contains("高")) riskColor = com.bankflow.ui.theme.Colors.toHex(UIConstants.STATE_BAD_FG);
        else if (riskLevel.contains("中")) riskColor = com.bankflow.ui.theme.Colors.toHex(UIConstants.STATE_WARN_FG);
        focusRiskLevelLabel.setText(formatKeyValueWithColor("风险等级", riskLevel, riskColor));
        focusFirstTimeLabel.setText(formatKeyValue("首次使用", String.valueOf(profile.getOrDefault("首次使用时间", "-"))));
        focusLastTimeLabel.setText(formatKeyValue("最后使用", String.valueOf(profile.getOrDefault("最后使用时间", "-"))));
        focusActiveDaysLabel.setText(formatKeyValue("有交易天数", String.valueOf(profile.getOrDefault("活跃时长(天)", "-")) + "天"));
        focusConcentrationLabel.setText(formatKeyValue("集中度", String.valueOf(profile.getOrDefault("交易集中度", "0%"))));
        focusMaxAmountLabel.setText(formatKeyValue("最大单笔", String.valueOf(profile.getOrDefault("最大单笔(元)", "-"))));
        focusCounterpartyCountLabel.setText(formatKeyValue("交易对手数", String.valueOf(profile.getOrDefault("关联账户数", "0")) + "个"));
        focusFastInFastOutLabel.setText(formatKeyValue("快进快出", String.valueOf(profile.getOrDefault("快进快出", "-"))));
        updateBankInfoCard(profile);
        rightFocusPanel.revalidate(); rightFocusPanel.repaint();
    }

    private void updateBankInfoCard(Map<String, Object> profile) {
        String accountNo = String.valueOf(profile.getOrDefault("账户账号", ""));
        BankAccountInfo matched = null;
        if (bankAccountInfoMap != null && currentBankAccountPerson != null && !accountNo.isEmpty()) {
            List<BankAccountInfo> personAccounts = bankAccountInfoMap.get(currentBankAccountPerson);
            if (personAccounts != null) {
                for (BankAccountInfo info : personAccounts) {
                    if (accountNo.equals(info.getCardNo())) {
                        matched = info;
                        break;
                    }
                }
            }
        }
        if (matched != null) {
            bankInfoCard.setVisible(true);
            bankNameLabel.setText(formatKeyValue("开户行", matched.getBankName() != null ? matched.getBankName() : "-"));
            bankCardNoLabel.setText(formatKeyValue("卡号", matched.getCardNo() != null ? matched.getCardNo() : "-"));
            bankAccountTypeLabel.setText(formatKeyValue("账户类型", matched.getAccountType() != null ? matched.getAccountType() : "-"));
            String statusText = matched.getAccountStatus() != null ? matched.getAccountStatus() : "-";
            String statusColor = "正常".equals(statusText) ? com.bankflow.ui.theme.Colors.toHex(UIConstants.STATE_GOOD_FG)
                    : ("销户".equals(statusText) ? com.bankflow.ui.theme.Colors.toHex(UIConstants.TEXT_PLACEHOLDER)
                    : com.bankflow.ui.theme.Colors.toHex(UIConstants.STATE_WARN_FG));
            bankStatusLabel.setText(formatKeyValueWithColor("状态", statusText, statusColor));
            bankOpenDateLabel.setText(formatKeyValue("开户日", matched.getOpenDate() != null ? matched.getOpenDate() : "-"));
            String balance = matched.getBalance() != null && !matched.getBalance().isEmpty() ? matched.getBalance() + "元" : "-";
            bankBalanceLabel.setText(formatKeyValue("余额", balance));
        } else {
            bankInfoCard.setVisible(false);
        }
    }

    private void updateFocusPanelForBankOnly(BankAccountInfo info) {
        if (info == null) { clearFocusPanel(); return; }
        focusIncomeLabel.setText(formatKeyValue("总收入", "-"));
        focusExpenseLabel.setText(formatKeyValue("总支出", "-"));
        focusNetFlowLabel.setText(formatKeyValue("轧差", "-"));
        focusFundFlowLabel.setText(formatKeyValue("资金流向", "-"));
        focusTransactionCountLabel.setText(formatKeyValue("交易笔数", "无交易记录"));
        focusRiskLevelLabel.setText(formatKeyValueWithColor("风险等级", "未评估", com.bankflow.ui.theme.Colors.toHex(UIConstants.TEXT_PLACEHOLDER)));
        focusFirstTimeLabel.setText(formatKeyValue("首次使用", "-"));
        focusLastTimeLabel.setText(formatKeyValue("最后使用", "-"));
        focusActiveDaysLabel.setText(formatKeyValue("有交易天数", "-"));
        focusConcentrationLabel.setText(formatKeyValue("集中度", "-"));
        focusMaxAmountLabel.setText(formatKeyValue("最大单笔", "-"));
        focusCounterpartyCountLabel.setText(formatKeyValue("交易对手数", "-"));
        focusFastInFastOutLabel.setText(formatKeyValue("快进快出", "-"));
        bankInfoCard.setVisible(true);
        bankNameLabel.setText(formatKeyValue("开户行", info.getBankName() != null ? info.getBankName() : "-"));
        bankCardNoLabel.setText(formatKeyValue("卡号", info.getCardNo() != null ? info.getCardNo() : "-"));
        bankAccountTypeLabel.setText(formatKeyValue("账户类型", info.getAccountType() != null ? info.getAccountType() : "-"));
        String statusText = info.getAccountStatus() != null ? info.getAccountStatus() : "-";
        String statusColor = "正常".equals(statusText) ? com.bankflow.ui.theme.Colors.toHex(UIConstants.STATE_GOOD_FG)
                : ("销户".equals(statusText) ? com.bankflow.ui.theme.Colors.toHex(UIConstants.TEXT_PLACEHOLDER)
                : com.bankflow.ui.theme.Colors.toHex(UIConstants.STATE_WARN_FG));
        bankStatusLabel.setText(formatKeyValueWithColor("状态", statusText, statusColor));
        bankOpenDateLabel.setText(formatKeyValue("开户日", info.getOpenDate() != null ? info.getOpenDate() : "-"));
        String balance = info.getBalance() != null && !info.getBalance().isEmpty() ? info.getBalance() + "元" : "-";
        bankBalanceLabel.setText(formatKeyValue("余额", balance));
        rightFocusPanel.revalidate(); rightFocusPanel.repaint();
    }

    private void clearFocusPanel() {
        focusIncomeLabel.setText(formatKeyValue("总收入", "0"));
        focusExpenseLabel.setText(formatKeyValue("总支出", "0"));
        focusNetFlowLabel.setText(formatKeyValue("轧差", "0"));
        focusFundFlowLabel.setText(formatKeyValue("资金流向", "-"));
        focusTransactionCountLabel.setText(formatKeyValue("交易笔数", "0笔"));
        focusRiskLevelLabel.setText(formatKeyValueWithColor("风险等级", "未评估", com.bankflow.ui.theme.Colors.toHex(UIConstants.TEXT_PLACEHOLDER)));
        focusFirstTimeLabel.setText(formatKeyValue("首次使用", "-"));
        focusLastTimeLabel.setText(formatKeyValue("最后使用", "-"));
        focusActiveDaysLabel.setText(formatKeyValue("有交易天数", "-"));
        focusConcentrationLabel.setText(formatKeyValue("集中度", "0%"));
        focusMaxAmountLabel.setText(formatKeyValue("最大单笔", "0"));
        focusCounterpartyCountLabel.setText(formatKeyValue("交易对手数", "0个"));
        focusFastInFastOutLabel.setText(formatKeyValue("快进快出", "-"));
        bankNameLabel.setText(formatKeyValue("开户行", "-"));
        bankCardNoLabel.setText(formatKeyValue("卡号", "-"));
        bankAccountTypeLabel.setText(formatKeyValue("账户类型", "-"));
        bankStatusLabel.setText(formatKeyValue("状态", "-"));
        bankOpenDateLabel.setText(formatKeyValue("开户日", "-"));
        bankBalanceLabel.setText(formatKeyValue("余额", "-"));
        bankInfoCard.setVisible(false);
    }
}
