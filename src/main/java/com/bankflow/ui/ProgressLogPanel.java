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
        progressPanel.setBorder(BorderFactory.createCompoundBorder(
            new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_MD),
            new EmptyBorder(6, 8, 6, 8)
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
        progressHead.add(cancelBtn, BorderLayout.EAST);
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

        add(progressPanel, BorderLayout.NORTH);
    }

    public void updateProgress(final int progress, final String message) {
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                if (mainProgressBar.isIndeterminate()) {
                    mainProgressBar.setIndeterminate(false);
                }
                mainProgressBar.setValue(progress);
                progressDetailsLabel.setText(message);
            }
        });
    }

    /** 不确定模式：耗时不可预估的阶段（如大文件读取）进度条来回滚动 */
    public void setProgressIndeterminate(final boolean indeterminate) {
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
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
            }
        });
    }

    public void setStatusText(final String text) {
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                progressDetailsLabel.setText(text);
            }
        });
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