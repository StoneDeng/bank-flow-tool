package com.bankflow.ui;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

public class ProgressLogPanel extends JPanel {

    public interface CancelCallback {
        void onCancel();
    }

    public interface StatusResetCallback {
        void onReset();
    }

    private JProgressBar mainProgressBar;
    private JLabel progressDetailsLabel;
    private JButton cancelBtn;
    private CardLayout cardLayout;
    private JPanel cardStack;
    private JLabel collapsedStatusLabel;
    /** 空闲时收起为一行状态条，分析开始后展开为完整进度卡 */
    private boolean collapsed = true;

    // 颜色常量已统一到 UIConstants

    private CancelCallback cancelCallback;
    private StatusResetCallback statusResetCallback;

    public ProgressLogPanel() {
        setLayout(new BorderLayout(0, 4));
        setOpaque(false);
        // 上方 8px：与左侧卡片间距一致；下方由窗口统一留 2px
        setBorder(new EmptyBorder(8, 0, 0, 0));
        initComponents();
    }

    private void initComponents() {
        // vgap 设 0，行距全部用显式边距控制，保证进度条上下间距一致
        JPanel progressPanel = new JPanel(new BorderLayout(8, 0));
        progressPanel.setBackground(UIConstants.CARD_BG);
        // 左内边距 20 = SPACING_LG：与左侧「线索目录 / 分析主体」标题文字同一起点。
        // 侧栏：窗口 10 + 卡片描边 1 + 卡片内边距 20 + 标题竖条 3 + 标题左边距 8 = 42
        // 本卡片：窗口 10 + 描边 1 + 20 + 竖条 3 + 标题左边距 8 = 42
        progressPanel.setBorder(BorderFactory.createCompoundBorder(
            new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_MD),
            new EmptyBorder(6, UIConstants.SPACING_LG, 6, 8)
        ));

        JComponent progressTitle = com.bankflow.ui.theme.UIComponents.sectionHeader("分析进度");

        mainProgressBar = new JProgressBar(0, 100);
        mainProgressBar.setStringPainted(true);
        mainProgressBar.setFont(UIConstants.CAPTION_FONT);
        mainProgressBar.setPreferredSize(new Dimension(0, 16));
        mainProgressBar.setValue(0);

        cancelBtn = com.bankflow.ui.theme.UIComponents.secondaryButton("取消");
        cancelBtn.setFont(UIConstants.CAPTION_FONT);
        cancelBtn.setEnabled(false);
        cancelBtn.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (cancelCallback != null) {
                    cancelCallback.onCancel();
                }
            }
        });

        JPanel progressHead = new JPanel(new BorderLayout());
        progressHead.setOpaque(false);
        progressHead.setBorder(new EmptyBorder(0, 0, 4, 0));
        progressHead.add(progressTitle, BorderLayout.WEST);

        JButton collapseBtn = flatTextButton("收起");
        collapseBtn.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                setCollapsed(true);
            }
        });
        JPanel headEast = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        headEast.setOpaque(false);
        headEast.add(collapseBtn);
        headEast.add(cancelBtn);
        progressHead.add(headEast, BorderLayout.EAST);
        progressPanel.add(progressHead, BorderLayout.NORTH);

        JPanel progressControl = new JPanel(new BorderLayout(8, 0));
        progressControl.setOpaque(false);
        progressControl.add(mainProgressBar, BorderLayout.CENTER);
        progressPanel.add(progressControl, BorderLayout.CENTER);

        progressDetailsLabel = new JLabel("就绪：点击加载数据开始分析", SwingConstants.LEFT);
        progressDetailsLabel.setFont(UIConstants.CAPTION_FONT);
        progressDetailsLabel.setForeground(UIConstants.TEXT_SECONDARY);
        progressDetailsLabel.setBorder(new EmptyBorder(4, 0, 0, 0));

        progressPanel.add(progressDetailsLabel, BorderLayout.SOUTH);

        // 收起态：一行状态条（约 28px），空闲时只占一条
        JPanel collapsedBar = new JPanel(new BorderLayout(8, 0));
        collapsedBar.setBackground(UIConstants.CARD_BG);
        // 收起态与展开态用同一左内边距，保证「分析进度」在两种状态下落在同一条竖线
        collapsedBar.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_MD),
                new EmptyBorder(0, UIConstants.SPACING_LG, 0, 8)));
        collapsedBar.setPreferredSize(new Dimension(0, 28));
        collapsedBar.add(com.bankflow.ui.theme.UIComponents.sectionHeader("分析进度"), BorderLayout.WEST);

        collapsedStatusLabel = new JLabel("就绪：点击加载数据开始分析", SwingConstants.LEFT);
        collapsedStatusLabel.setFont(UIConstants.CAPTION_FONT);
        collapsedStatusLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);
        collapsedBar.add(collapsedStatusLabel, BorderLayout.CENTER);

        JButton expandBtn = flatTextButton("展开");
        expandBtn.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                setCollapsed(false);
            }
        });
        JPanel collapsedEast = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 4));
        collapsedEast.setOpaque(false);
        collapsedEast.add(expandBtn);
        collapsedBar.add(collapsedEast, BorderLayout.EAST);

        cardLayout = new CardLayout();
        cardStack = new JPanel(cardLayout);
        cardStack.setOpaque(false);
        cardStack.add(progressPanel, "expanded");
        cardStack.add(collapsedBar, "collapsed");
        add(cardStack, BorderLayout.CENTER);
        cardLayout.show(cardStack, "collapsed");
    }

    /** 无边框文字按钮，用于展开 / 收起 */
    private static JButton flatTextButton(String text) {
        JButton button = new JButton(text);
        button.setFont(UIConstants.CAPTION_FONT);
        button.setForeground(UIConstants.PRIMARY_COLOR);
        button.setBorder(new EmptyBorder(2, 4, 2, 4));
        button.setContentAreaFilled(false);
        button.setFocusPainted(false);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return button;
    }

    private void setCollapsed(boolean value) {
        if (collapsed == value) return;
        collapsed = value;
        cardLayout.show(cardStack, value ? "collapsed" : "expanded");
        revalidate();
        repaint();
    }

    /** CardLayout 默认取所有卡片的最高值，这里只按当前卡片计算，收起态才能真正变矮 */
    @Override
    public Dimension getPreferredSize() {
        if (cardStack == null) return super.getPreferredSize();
        Insets insets = getInsets();
        Dimension card = cardStack.getComponent(collapsed ? 1 : 0).getPreferredSize();
        return new Dimension(card.width + insets.left + insets.right,
                card.height + insets.top + insets.bottom);
    }

    public void updateProgress(final int progress, final String message) {
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                setCollapsed(false);
                if (mainProgressBar.isIndeterminate()) {
                    mainProgressBar.setIndeterminate(false);
                }
                mainProgressBar.setValue(progress);
                progressDetailsLabel.setText(message);
                collapsedStatusLabel.setText(collapsedSummary(message));
            }
        });
    }

    /** 不确定模式：耗时不可预估的阶段（如大文件读取）进度条来回滚动 */
    public void setProgressIndeterminate(final boolean indeterminate) {
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                if (indeterminate) setCollapsed(false);
                mainProgressBar.setIndeterminate(indeterminate);
            }
        });
    }

    public void resetProgress() {
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                mainProgressBar.setValue(0);
                progressDetailsLabel.setText("就绪：点击开始分析");
                collapsedStatusLabel.setText("就绪");
                setCollapsed(true);
            }
        });
    }

    /** 终态/空闲文案：展开态显示完整说明，收起态只显示终态短句；不改变当前展开/收起状态 */
    public void setStatusText(final String text) {
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                progressDetailsLabel.setText(text);
                collapsedStatusLabel.setText(collapsedSummary(text));
            }
        });
    }

    /** 收起态只显示终态短句：完成 → 「分析完成」，空闲 → 「就绪」；分析中的过程文本原样保留 */
    private static String collapsedSummary(String text) {
        if (text == null) return "";
        if (text.startsWith("分析完成")) return "分析完成";
        if (text.startsWith("就绪")) return "就绪";
        return text;
    }

    public void setCancelEnabled(final boolean enabled) {
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                cancelBtn.setEnabled(enabled);
            }
        });
    }

    public void setCancelCallback(CancelCallback callback) {
        this.cancelCallback = callback;
    }

    public void setStatusResetCallback(StatusResetCallback callback) {
        this.statusResetCallback = callback;
    }

    public JProgressBar getProgressBar() {
        return mainProgressBar;
    }

    public JLabel getStatusLabel() {
        return progressDetailsLabel;
    }

}