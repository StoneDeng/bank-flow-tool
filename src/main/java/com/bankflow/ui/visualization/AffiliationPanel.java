package com.bankflow.ui.visualization;

import com.bankflow.model.CompanyAffiliation;
import com.bankflow.ui.UIConstants;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.List;

/**
 * 人企任职关系面板（双向复用）。
 * PERSON 模式：以人员为主体，列出其担任法定代表人/股东/高管的企业；
 * COMPANY 模式：以企业为主体，列出与其存在任职/出资关系的自然人。
 * 数据来源为市场监管登记信息，只做展示，不参与流水计算。
 */
public class AffiliationPanel extends JPanel {

    public enum Mode { PERSON, COMPANY }

    private final Mode mode;
    private final String titleText;
    private final JLabel countLabel;
    private final JTable table;
    private final DefaultTableModel model;
    private final CardLayout cards = new CardLayout();
    private final JPanel content = new JPanel(cards);
    private java.util.function.Consumer<String> navigateCallback;

    public AffiliationPanel(Mode mode) {
        this(mode, mode == Mode.PERSON ? "关联企业" : "关联自然人");
    }

    public AffiliationPanel(Mode mode, String titleText) {
        this.mode = mode;
        this.titleText = titleText;
        setLayout(new BorderLayout(0, UIConstants.SPACING_SM));
        setBackground(UIConstants.PAGE_BG);
        setBorder(BorderFactory.createEmptyBorder(UIConstants.SPACING_MD, UIConstants.SPACING_MD,
                UIConstants.SPACING_MD, UIConstants.SPACING_MD));

        // 标题条：左标题，右计数（与左侧分组标题条一致的排布）
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(UIConstants.SECTION_BG);
        header.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_SM),
                BorderFactory.createEmptyBorder(6, 14, 6, 14)));

        JLabel title = new JLabel(titleText);
        title.setFont(UIConstants.SUBTITLE_FONT);
        title.setForeground(UIConstants.TEXT_PRIMARY);

        countLabel = new JLabel("0 条");
        countLabel.setFont(UIConstants.SMALL_FONT);
        countLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);

        header.add(title, BorderLayout.WEST);
        header.add(countLabel, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        String nameCol = mode == Mode.PERSON ? "企业名称" : "姓名";
        model = new DefaultTableModel(new Object[]{nameCol, "角色", "职务 / 出资"}, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        table = new JTable(model);
        table.setFont(UIConstants.SMALL_FONT);
        table.setRowHeight(UIConstants.TABLE_ROW_HEIGHT);
        table.setShowVerticalLines(false);
        table.setGridColor(UIConstants.BORDER_LIGHT);
        table.setSelectionBackground(UIConstants.PRIMARY_LIGHT);
        table.setSelectionForeground(UIConstants.TEXT_PRIMARY);
        table.setFillsViewportHeight(true);
        table.getTableHeader().setFont(UIConstants.LABEL_FONT);
        table.getTableHeader().setBackground(UIConstants.SECTION_BG);
        table.getTableHeader().setForeground(UIConstants.TEXT_SECONDARY);
        table.getTableHeader().setReorderingAllowed(false);

        DefaultTableCellRenderer renderer = new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean sel,
                                                                     boolean focus, int row, int col) {
                Component c = super.getTableCellRendererComponent(t, value, sel, focus, row, col);
                setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
                if (!sel) {
                    c.setBackground(row % 2 == 0 ? UIConstants.CARD_BG : UIConstants.SECTION_BG);
                    c.setForeground(col == 1 ? UIConstants.PRIMARY_COLOR : UIConstants.TEXT_PRIMARY);
                }
                return c;
            }
        };
        table.setDefaultRenderer(Object.class, renderer);
        table.getColumnModel().getColumn(0).setPreferredWidth(300);
        table.getColumnModel().getColumn(1).setPreferredWidth(100);
        table.getColumnModel().getColumn(2).setPreferredWidth(320);

        // 双击第一列（企业名/人名）跳转到对应分析主体
        table.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() != 2 || navigateCallback == null) return;
                int row = table.rowAtPoint(e.getPoint());
                int col = table.columnAtPoint(e.getPoint());
                if (row < 0) return;
                if (col != 0 && col != 1) return;
                Object v = model.getValueAt(row, 0);
                if (v != null && !String.valueOf(v).trim().isEmpty()) {
                    navigateCallback.accept(String.valueOf(v).trim());
                }
            }
        });

        JScrollPane scroll = new JScrollPane(table);
        // 表格是直角整宽容器，用直边描边（圆角会在四角露出底色，看起来像把表格裁进一个盒子）
        scroll.setBorder(BorderFactory.createLineBorder(UIConstants.BORDER_LIGHT));
        scroll.getViewport().setBackground(UIConstants.CARD_BG);

        JLabel empty = new JLabel(emptyText(), SwingConstants.CENTER);
        empty.setFont(UIConstants.LABEL_FONT);
        empty.setForeground(UIConstants.TEXT_PLACEHOLDER);

        content.add(scroll, "table");
        content.add(empty, "empty");
        add(content, BorderLayout.CENTER);
        clearAll();
    }

    /** 双击行回调：参数为第一列文本（企业名或人名） */
    public void setNavigateCallback(java.util.function.Consumer<String> callback) {
        this.navigateCallback = callback;
    }

    /** 由 VisualizationPanel 在切换主体时推送 */
    public void setAffiliations(List<CompanyAffiliation> list) {
        model.setRowCount(0);
        if (list == null || list.isEmpty()) {
            countLabel.setText("0 条");
            cards.show(content, "empty");
            return;
        }
        Object[][] rows = new Object[list.size()][3];
        for (int i = 0; i < list.size(); i++) {
            CompanyAffiliation a = list.get(i);
            rows[i][0] = mode == Mode.PERSON ? a.getCompanyName() : a.getPersonName();
            rows[i][1] = a.getRole();
            rows[i][2] = a.getDetail();
        }
        for (Object[] r : rows) model.addRow(r);
        countLabel.setText(list.size() + " 条");
        cards.show(content, "table");
    }

    public void clearAll() {
        model.setRowCount(0);
        countLabel.setText("0 条");
        cards.show(content, "empty");
    }

    private String emptyText() {
        return mode == Mode.PERSON
                ? "当前分析主体暂无企业任职/出资记录（数据来源：市场监管登记信息）"
                : "暂无与该企业存在任职/出资关系的自然人（数据来源：市场监管登记信息）";
    }
}
