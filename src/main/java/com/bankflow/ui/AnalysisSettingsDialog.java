package com.bankflow.ui;

import com.bankflow.config.ConfigUtils;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;

/**
 * 分析参数设置弹窗
 * 包含异常交易阈值、资金追踪深度等参数
 */
public class AnalysisSettingsDialog extends JDialog {

    private JTextField largeAmountThresholdField;
    private JTextField cashTransactionThresholdField;
    private JTextField splittingTimeThresholdField;
    private JTextField splittingAmountThresholdField;
    private JTextField frequentTransactionThresholdField;
    private JTextField traceDepthField;
    private JTextField anchorThresholdField;

    private boolean confirmed = false;

    private static final Color PRIMARY_COLOR = new Color(49, 108, 247);
    private static final Color PRIMARY_DARK = new Color(30, 60, 138);
    private static final Color TEXT_COLOR = new Color(33, 33, 33);
    private static final Color LIGHT_TEXT_COLOR = new Color(108, 108, 108);
    private static final Color BORDER_COLOR = new Color(224, 224, 224);

    public AnalysisSettingsDialog(JFrame parent) {
        super(parent, "参数设置", true);
        initComponents();
        loadDefaults();
        pack();
        setLocationRelativeTo(parent);
        setResizable(false);
    }

    private void initComponents() {
        // 外层容器，居中显示内容
        JPanel outerPanel = new JPanel(new GridBagLayout());
        outerPanel.setBackground(Color.WHITE);
        outerPanel.setBorder(new EmptyBorder(20, 30, 20, 30));

        // 内层内容
        JPanel contentPanel = new JPanel();
        contentPanel.setLayout(new BoxLayout(contentPanel, BoxLayout.Y_AXIS));
        contentPanel.setBackground(Color.WHITE);

        // 异常交易参数
        contentPanel.add(createSectionTitle("异常交易检测"));
        contentPanel.add(createRow("大额阈值:", String.valueOf((int) ConfigUtils.getAnomalyLargeAmountThreshold()), "元", "largeAmount"));
        contentPanel.add(createRow("现金阈值:", String.valueOf((int) ConfigUtils.getCashAnomalyThreshold()), "元", "cashThreshold"));
        contentPanel.add(createRow("拆分时间窗口:", String.valueOf(ConfigUtils.getSplittingWindowMinutes()), "分钟", "splittingTime"));
        contentPanel.add(createRow("拆分金额:", String.valueOf((int) ConfigUtils.getSplittingAmountThreshold()), "元", "splittingAmount"));
        contentPanel.add(createRow("高频交易阈值:", String.valueOf(ConfigUtils.getFrequentTransactionThreshold()), "笔/天", "frequentThreshold"));

        contentPanel.add(Box.createVerticalStrut(12));

        // 资金流向追踪
        contentPanel.add(createSectionTitle("资金流向追踪"));
        contentPanel.add(createRow("追踪深度:", "3", "层", "traceDepth"));
        contentPanel.add(createRow("锚点金额阈值:", String.valueOf((int) ConfigUtils.getFundFlowAnchorThreshold()), "元", "anchorThreshold"));

        contentPanel.add(Box.createVerticalStrut(18));

        // 按钮
        JPanel btnPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 0));
        btnPanel.setBackground(Color.WHITE);

        JButton resetBtn = createButton("恢复默认", false, false);
        resetBtn.addActionListener(e -> loadDefaults());
        btnPanel.add(resetBtn);

        JButton cancelBtn = createButton("取消", false, false);
        cancelBtn.addActionListener(e -> {
            confirmed = false;
            dispose();
        });
        btnPanel.add(cancelBtn);

        JButton okBtn = createButton("确定", true, false);
        okBtn.addActionListener(e -> {
            confirmed = true;
            dispose();
        });
        btnPanel.add(okBtn);

        contentPanel.add(btnPanel);

        // 居中放置
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.gridy = 0;
        gbc.weightx = 1;
        gbc.weighty = 1;
        gbc.anchor = GridBagConstraints.CENTER;
        outerPanel.add(contentPanel, gbc);

        setContentPane(outerPanel);
    }

    private JButton createButton(String text, boolean primary, boolean small) {
        // 统一使用全局现代按钮工厂（主按钮/次级按钮，含 hover 四态）
        JButton btn = primary
                ? com.bankflow.ui.theme.UIComponents.primaryButton(text)
                : com.bankflow.ui.theme.UIComponents.secondaryButton(text);
        btn.setFont(UIConstants.SMALL_FONT);
        btn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        int height = small ? 28 : 32;
        int width = small ? 76 : 88;
        btn.setPreferredSize(new Dimension(width, height));
        return btn;
    }

    private JLabel createSectionTitle(String title) {
        JLabel label = new JLabel(title);
        label.setFont(UIConstants.SUBTITLE_FONT);
        label.setForeground(UIConstants.TEXT_PRIMARY);
        label.setBorder(new EmptyBorder(UIConstants.SPACING_MD, 0, UIConstants.SPACING_SM, 0));
        label.setAlignmentX(Component.CENTER_ALIGNMENT);
        return label;
    }

    private JPanel createRow(String labelText, String defaultValue, String unit, String fieldName) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 4));
        row.setBackground(Color.WHITE);
        row.setAlignmentX(Component.CENTER_ALIGNMENT);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));

        JLabel label = new JLabel(labelText);
        label.setFont(UIConstants.SMALL_FONT);
        label.setForeground(UIConstants.TEXT_PRIMARY);
        label.setPreferredSize(new Dimension(96, 24));
        label.setHorizontalAlignment(SwingConstants.RIGHT);
        row.add(label);

        JTextField field = new JTextField(defaultValue, 6);
        field.setFont(UIConstants.SMALL_FONT);
        // 输入框采用 FlatLaf 全局圆角样式，不再手写直角边框
        field.setPreferredSize(new Dimension(90, 28));
        row.add(field);

        JLabel unitLabel = new JLabel(unit);
        unitLabel.setFont(UIConstants.SMALL_FONT);
        unitLabel.setForeground(UIConstants.TEXT_SECONDARY);
        unitLabel.setPreferredSize(new Dimension(40, 24));
        row.add(unitLabel);

        // 保存字段引用
        switch (fieldName) {
            case "largeAmount": largeAmountThresholdField = field; break;
            case "cashThreshold": cashTransactionThresholdField = field; break;
            case "splittingTime": splittingTimeThresholdField = field; break;
            case "splittingAmount": splittingAmountThresholdField = field; break;
            case "frequentThreshold": frequentTransactionThresholdField = field; break;
            case "traceDepth": traceDepthField = field; break;
            case "anchorThreshold": anchorThresholdField = field; break;
        }

        return row;
    }

    private void loadDefaults() {
        largeAmountThresholdField.setText(String.valueOf((int) ConfigUtils.getAnomalyLargeAmountThreshold()));
        cashTransactionThresholdField.setText(String.valueOf((int) ConfigUtils.getCashAnomalyThreshold()));
        splittingTimeThresholdField.setText(String.valueOf(ConfigUtils.getSplittingWindowMinutes()));
        splittingAmountThresholdField.setText(String.valueOf((int) ConfigUtils.getSplittingAmountThreshold()));
        frequentTransactionThresholdField.setText(String.valueOf(ConfigUtils.getFrequentTransactionThreshold()));
        traceDepthField.setText("3");
        anchorThresholdField.setText(String.valueOf((int) ConfigUtils.getFundFlowAnchorThreshold()));
    }

    public boolean isConfirmed() {
        return confirmed;
    }

    // Getters
    public double getLargeAmountThreshold() {
        try { return Double.parseDouble(largeAmountThresholdField.getText().trim()); }
        catch (NumberFormatException e) { return ConfigUtils.getAnomalyLargeAmountThreshold(); }
    }

    public double getCashTransactionThreshold() {
        try { return Double.parseDouble(cashTransactionThresholdField.getText().trim()); }
        catch (NumberFormatException e) { return ConfigUtils.getCashAnomalyThreshold(); }
    }

    public int getSplittingTimeThreshold() {
        try { return Integer.parseInt(splittingTimeThresholdField.getText().trim()); }
        catch (NumberFormatException e) { return ConfigUtils.getSplittingWindowMinutes(); }
    }

    public double getSplittingAmountThreshold() {
        try { return Double.parseDouble(splittingAmountThresholdField.getText().trim()); }
        catch (NumberFormatException e) { return ConfigUtils.getSplittingAmountThreshold(); }
    }

    public int getFrequentTransactionThreshold() {
        try { return Integer.parseInt(frequentTransactionThresholdField.getText().trim()); }
        catch (NumberFormatException e) { return ConfigUtils.getFrequentTransactionThreshold(); }
    }

    public int getTraceDepth() {
        try { return Integer.parseInt(traceDepthField.getText().trim()); }
        catch (NumberFormatException e) { return 3; }
    }

    public double getAnchorThreshold() {
        try { return Double.parseDouble(anchorThresholdField.getText().trim()); }
        catch (NumberFormatException e) { return ConfigUtils.getFundFlowAnchorThreshold(); }
    }
}
