package com.bankflow.ui.theme;

import com.bankflow.ui.UIConstants;

import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.Toolkit;
import java.awt.Window;
/**
 * 统一弹窗风格工厂（与 UIComponents.card() 同级）
 * <p>
 * 设计规则（全工程遵守）：
 * <ul>
 *   <li>Modal 类型：详情/列表 → MODELESS；表单/编辑 → APPLICATION_MODAL</li>
 *   <li>尺寸桶：SMALL=pack自适应 / MEDIUM=min 480×400 max 760×600 / LARGE=min 600×480 max 880×720</li>
 *   <li>视觉：PAGE_BG 背景 + SPACING_MD/LG 统一内边距 + DISPOSE_ON_CLOSE</li>
 * </ul>
 * <p>
 * 用法：
 * <pre>
 *   // 详情弹窗（MODELESS，中等尺寸桶）
 *   DialogStyle.detail(owner, "张三 详情")
 *       .size(DialogStyle.SizeBucket.MEDIUM)
 *       .content(rootPanel)
 *       .open();
 *
 *   // 表单弹窗（APPLICATION_MODAL，小尺寸）
 *   DialogStyle.form(owner, "关注名单")
 *       .sizePacked()
 *       .content(formPanel)
 *       .open();
 *
 *   // 详情弹窗但指定精确尺寸（覆盖默认桶）
 *   DialogStyle.detail(owner, "全局视角")
 *       .customSize(600, 880, 480, 720)  // minW, maxW, minH, maxH
 *       .content(scrollPane)
 *       .open();
 *
 *   // 需要关闭时回调（如清理引用）
 *   DialogStyle.detail(owner, "详情")
 *       .content(root)
 *       .onClose(() -> { currentDialog = null; })
 *       .open();
 * </pre>
 */
public final class DialogStyle {

    private DialogStyle() {}

    /** 尺寸桶：覆盖绝大多数弹窗场景 */
    public enum SizeBucket {
        SMALL(0, 0, 0, 0),       // 纯 pack()，自适应内容（关注名单等小表单）
        MEDIUM(480, 760, 400, 600),
        LARGE(600, 880, 480, 720);

        final int minW, maxW, minH, maxH;
        SizeBucket(int minW, int maxW, int minH, int maxH) {
            this.minW = minW; this.maxW = maxW; this.minH = minH; this.maxH = maxH;
        }
    }

    private SizeBucket bucket;
    private int minW, maxW, minH, maxH;
    private boolean sizePacked;
    private Dialog.ModalityType modality;
    private Component owner;
    private String title;
    private JComponent content;
    private Runnable onClose;
    private boolean centerOnOwner = true;
    private boolean resizable = true;

    private DialogStyle(Component owner, String title, Dialog.ModalityType modality) {
        this.owner = owner;
        this.title = title;
        this.modality = modality;
        // 默认 MEDIUM 桶
        this.bucket = SizeBucket.MEDIUM;
        this.minW = bucket.minW; this.maxW = bucket.maxW;
        this.minH = bucket.minH; this.maxH = bucket.maxH;
    }

    /** 详情类弹窗（MODELESS，多窗并行查看） */
    public static DialogStyle detail(Component owner, String title) {
        return new DialogStyle(owner, title, Dialog.ModalityType.MODELESS);
    }

    /** 表单/编辑类弹窗（APPLICATION_MODAL，阻塞用户必须确认） */
    public static DialogStyle form(Component owner, String title) {
        return new DialogStyle(owner, title, Dialog.ModalityType.APPLICATION_MODAL);
    }

    /** 小尺寸详情（MODELESS + SMALL 桶，适合极小弹窗） */
    public static DialogStyle detailSmall(Component owner, String title) {
        return new DialogStyle(owner, title, Dialog.ModalityType.MODELESS).sizePacked();
    }

    // ==================== 链式配置 ====================

    /** 使用预设尺寸桶 */
    public DialogStyle size(SizeBucket b) {
        this.bucket = b;
        this.minW = b.minW; this.maxW = b.maxW;
        this.minH = b.minH; this.maxH = b.maxH;
        this.sizePacked = (b == SizeBucket.SMALL);
        return this;
    }

    /** 纯 pack() 自适应（等同于 size(SizeBucket.SMALL)） */
    public DialogStyle sizePacked() {
        this.bucket = SizeBucket.SMALL;
        this.sizePacked = true;
        this.minW = this.maxW = this.minH = this.maxH = 0;
        return this;
    }

    /** 自定义尺寸边界（覆盖预设桶） */
    public DialogStyle customSize(int minW, int maxW, int minH, int maxH) {
        this.bucket = null;
        this.sizePacked = false;
        this.minW = minW; this.maxW = maxW;
        this.minH = minH; this.maxH = maxH;
        return this;
    }

    /** 设置内容面板（直接 setContentPane） */
    public DialogStyle content(JComponent content) {
        this.content = content;
        return this;
    }

    /** 关闭时回调（清理引用、保存状态等） */
    public DialogStyle onClose(Runnable callback) {
        this.onClose = callback;
        return this;
    }

    /** 是否可调整大小，默认 true */
    public DialogStyle resizable(boolean b) {
        this.resizable = b;
        return this;
    }

    /** 是否 owner 居中，默认 true（设为 false 时不调用 setLocationRelativeTo） */
    public DialogStyle centerOnOwner(boolean b) {
        this.centerOnOwner = b;
        return this;
    }

    // ==================== 构建并打开 ====================

    /** 构建 JDialog 但不显示（供需要二次定制的场景） */
    public JDialog build() {
        Window actualOwner = SwingUtilities.getWindowAncestor(owner);
        JDialog dialog = new JDialog(actualOwner, title, modality);

        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        dialog.setResizable(resizable);

        // 统一视觉：PAGE_BG 背景 + 内边距
        dialog.getContentPane().setBackground(UIConstants.PAGE_BG);
        if (content != null) {
            dialog.getContentPane().setLayout(new BorderLayout());
            dialog.getContentPane().add(content, BorderLayout.CENTER);
        }

        // 尺寸处理：先 pack 让内容决定初始尺寸，再按边界约束
        dialog.pack();

        if (sizePacked) {
            // SMALL 桶：纯 pack 自适应，只限制上限（防止意外过大）
            Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
            int limitW = Math.min(dialog.getWidth(), (int) (screen.width * 0.6));
            int limitH = Math.min(dialog.getHeight(), (int) (screen.height * 0.6));
            dialog.setSize(Math.max(dialog.getWidth(), 240), Math.max(dialog.getHeight(), 120));
            dialog.setSize(Math.min(dialog.getWidth(), limitW), Math.min(dialog.getHeight(), limitH));
        } else {
            // MEDIUM/LARGE/自定义：按 min/max 夹逼
            int w = Math.max(minW, Math.min(dialog.getWidth(), maxW));
            int h = Math.max(minH, Math.min(dialog.getHeight(), maxH));
            dialog.setSize(w, h);
        }

        if (centerOnOwner) dialog.setLocationRelativeTo(actualOwner);

        // 关闭回调
        if (onClose != null) {
            dialog.addWindowListener(new java.awt.event.WindowAdapter() {
                @Override public void windowClosed(java.awt.event.WindowEvent e) {
                    onClose.run();
                }
            });
        }

        return dialog;
    }

    /**
     * 构建并立即显示。
     * <p>
     * <b>注意</b>：模态弹窗（{@link #form}）的 setVisible(true) 会阻塞到弹窗关闭才返回，
     * 因此本方法返回的 JDialog 在弹窗存活期间拿不到。若需要提前持有引用（如关闭按钮、
     * 双击穿透回调里 dispose），请改用 {@code build()} 先赋值再 {@code setVisible(true)}。
     */
    public JDialog open() {
        JDialog dialog = build();
        dialog.setVisible(true);
        return dialog;
    }

    // ==================== 便捷方法 ====================

    /** 给弹窗外层 contentPane 统一包裹 PAGE_BG + padding（供内容面板尚未自行包裹的场景） */
    public static JComponent wrapContent(JComponent inner) {
        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setBackground(UIConstants.PAGE_BG);
        wrapper.setBorder(new EmptyBorder(
                UIConstants.SPACING_MD, UIConstants.SPACING_LG,
                UIConstants.SPACING_MD, UIConstants.SPACING_LG));
        wrapper.add(inner, BorderLayout.CENTER);
        return wrapper;
    }
}
