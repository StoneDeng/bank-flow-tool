package com.bankflow.ui;

import com.bankflow.ui.UIConstants;
import com.bankflow.ui.theme.RoundedLineBorder;
import com.bankflow.ui.theme.UIComponents;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 大数据查询批次目录选择对话框
 * 支持分多次添加多个批次案件根目录，确定后一次性合并加载
 */
public class BatchDirChooserDialog extends JDialog {

    private final DefaultListModel<File> listModel = new DefaultListModel<>();
    private final JList<File> dirList = new JList<>(listModel);
    private final JLabel statusLabel = new JLabel("尚未添加批次，请点击\"添加批次\"");
    private File lastBrowseDir; // 记住上次浏览目录，连续添加批次时少点几次
    private boolean confirmed;  // 仅"确定加载"算确认，取消/关窗不算（否则误触发加载）

    private BatchDirChooserDialog(Window owner, String initialDir) {
        super(owner, "选择批次目录（大数据查询）", ModalityType.APPLICATION_MODAL);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setBackground(UIConstants.APP_BACKGROUND);

        // 外层：页面背景，居中放一张白色圆角卡片
        JPanel content = new JPanel(new BorderLayout(0, 12));
        content.setBackground(UIConstants.APP_BACKGROUND);
        content.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));

        JPanel card = new JPanel(new BorderLayout(0, 10));
        card.setBackground(UIConstants.CARD_BG);
        card.setBorder(BorderFactory.createCompoundBorder(
                new RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_LG),
                BorderFactory.createEmptyBorder(16, 16, 12, 16)));
        content.add(card, BorderLayout.CENTER);
        add(content, BorderLayout.CENTER);

        // 顶部：蓝色竖条标题（与各页签 sectionHeader 同样式）+ 副标题说明
        JLabel hint = new JLabel("每个批次选择一个案件根目录（含\"银行流水\"子目录），可分多次添加，确定后合并加载。");
        hint.setFont(UIConstants.CAPTION_FONT);
        hint.setForeground(UIConstants.TEXT_SECONDARY);

        JPanel headerPanel = new JPanel();
        headerPanel.setLayout(new BoxLayout(headerPanel, BoxLayout.Y_AXIS));
        headerPanel.setOpaque(false);
        headerPanel.add(UIComponents.sectionHeader("选择批次目录"));
        headerPanel.add(Box.createVerticalStrut(2));
        hint.setAlignmentX(Component.LEFT_ALIGNMENT);
        headerPanel.add(hint);
        card.add(headerPanel, BorderLayout.NORTH);

        // 中间批次列表：白底圆角输入框风格
        dirList.setFont(UIConstants.SMALL_FONT);
        dirList.setForeground(UIConstants.TEXT_PRIMARY);
        dirList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        dirList.setFixedCellHeight(UIConstants.LIST_CELL_HEIGHT);
        dirList.setBackground(UIConstants.CARD_BG);
        JScrollPane listScroll = new JScrollPane(dirList);
        listScroll.setBorder(BorderFactory.createCompoundBorder(
                new RoundedLineBorder(UIConstants.BORDER_COLOR, UIConstants.RADIUS_SM),
                BorderFactory.createEmptyBorder(2, 2, 2, 2)));
        listScroll.getViewport().setBackground(UIConstants.CARD_BG);
        card.add(listScroll, BorderLayout.CENTER);

        // 底部：左侧状态提示，右侧按钮组（取消/添加为主样式，确定加载为蓝主按钮）
        JPanel bottomPanel = new JPanel(new BorderLayout(8, 0));
        bottomPanel.setOpaque(false);
        bottomPanel.setBorder(BorderFactory.createEmptyBorder(2, 0, 0, 0));

        statusLabel.setFont(UIConstants.CAPTION_FONT);
        statusLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);
        bottomPanel.add(statusLabel, BorderLayout.WEST);

        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttonPanel.setOpaque(false);

        JButton addBtn = UIComponents.secondaryButton("添加批次");
        addBtn.addActionListener(e -> chooseDirs());
        buttonPanel.add(addBtn);

        // 删除批次：移除列表选中项
        JButton deleteBtn = UIComponents.secondaryButton("删除批次");
        deleteBtn.addActionListener(e -> deleteSelectedBatch());
        buttonPanel.add(deleteBtn);

        JButton okBtn = UIComponents.primaryButton("确定加载");
        okBtn.addActionListener(e -> onConfirm());
        buttonPanel.add(okBtn);

        // Del 键快捷删除选中批次
        dirList.addKeyListener(new java.awt.event.KeyAdapter() {
            @Override public void keyPressed(java.awt.event.KeyEvent e) {
                if (e.getKeyCode() == java.awt.event.KeyEvent.VK_DELETE) {
                    deleteSelectedBatch();
                }
            }
        });

        bottomPanel.add(buttonPanel, BorderLayout.EAST);
        card.add(bottomPanel, BorderLayout.SOUTH);

        if (initialDir != null && !initialDir.trim().isEmpty()) {
            File f = new File(initialDir.trim());
            lastBrowseDir = f.exists() ? f : null;
        }

        restorePersistedBatches();
        setSize(600, 420);
        setLocationRelativeTo(owner);
    }

    /** 从配置恢复上次确认过的批次列表（可继续添加/删除） */
    private void restorePersistedBatches() {
        String saved = com.bankflow.config.ConfigUtils.getProperty("ut.batch.paths");
        if (saved == null || saved.trim().isEmpty()) {
            return;
        }
        int restored = 0;
        for (String path : saved.split("\\|")) {
            if (path.trim().isEmpty()) continue;
            File dir = new File(path.trim());
            if (!isDuplicate(dir)) {
                listModel.addElement(dir);
                restored++;
            }
        }
        if (restored > 0) {
            File first = listModel.get(0);
            if (first.exists()) {
                lastBrowseDir = first.getParentFile() != null ? first.getParentFile() : first;
            }
            statusLabel.setText("已恢复上次 " + restored + " 个批次，可继续添加或删除");
            statusLabel.setForeground(UIConstants.TEXT_SECONDARY);
        }
    }

    /** 保存当前批次列表（仅在"确定加载"时调用，记住真正执行过的组合） */
    private void persistBatches() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < listModel.size(); i++) {
            if (sb.length() > 0) sb.append('|');
            sb.append(listModel.get(i).getAbsolutePath());
        }
        try {
            com.bankflow.config.ConfigUtils.setProperty("ut.batch.paths", sb.toString());
        } catch (Exception e) {
            // 持久化失败不阻断加载流程
        }
    }

    /** 删除列表选中批次 */
    private void deleteSelectedBatch() {
        int index = dirList.getSelectedIndex();
        if (index < 0) {
            statusLabel.setText("请先在列表中选中要删除的批次");
            statusLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);
            return;
        }
        listModel.remove(index);
        updateStatus();
    }

    private void chooseDirs() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择批次案件根目录（可按住Ctrl多选）");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setMultiSelectionEnabled(true);
        if (lastBrowseDir != null) {
            chooser.setCurrentDirectory(lastBrowseDir);
        }
        int result = chooser.showOpenDialog(this);
        if (result != JFileChooser.APPROVE_OPTION || chooser.getSelectedFiles() == null) {
            return;
        }
        File[] selected = chooser.getSelectedFiles();
        if (selected.length > 0) {
            lastBrowseDir = selected[0];
        }
        for (File dir : selected) {
            if (!isDuplicate(dir)) {
                listModel.addElement(dir);
            }
        }
        updateStatus();
    }

    /** 同一目录不重复添加 */
    private boolean isDuplicate(File dir) {
        for (int i = 0; i < listModel.size(); i++) {
            if (listModel.get(i).getAbsolutePath().equalsIgnoreCase(dir.getAbsolutePath())) {
                return true;
            }
        }
        return false;
    }

    private void updateStatus() {
        int n = listModel.size();
        if (n == 0) {
            statusLabel.setText("尚未添加批次，请点击\"添加批次\"");
            statusLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);
        } else {
            statusLabel.setText("已添加 " + n + " 个批次");
            statusLabel.setForeground(UIConstants.TEXT_SECONDARY);
        }
    }

    private void onConfirm() {
        if (listModel.isEmpty()) {
            JOptionPane.showMessageDialog(this, "请先添加至少一个批次目录", "提示", JOptionPane.WARNING_MESSAGE);
            return;
        }
        confirmed = true;
        persistBatches();
        dispose(); // 列表内容通过 listModel 读取
    }

    /**
     * 弹出批次目录对话框（自动恢复上次批次列表，可添加/删除后确认加载）
     * @return 批次目录列表；取消/关窗返回 null
     */
    public static List<File> showDialog(Component parent, String initialDir) {
        Window owner = (parent instanceof Window) ? (Window) parent : SwingUtilities.getWindowAncestor(parent);
        BatchDirChooserDialog dialog = new BatchDirChooserDialog(owner, initialDir);
        dialog.setVisible(true); // 模态，关闭后继续
        if (!dialog.confirmed) {
            return null; // 取消/关窗不触发加载
        }
        List<File> dirs = new ArrayList<>();
        for (int i = 0; i < dialog.listModel.size(); i++) {
            dirs.add(dialog.listModel.get(i));
        }
        return dirs;
    }
}
