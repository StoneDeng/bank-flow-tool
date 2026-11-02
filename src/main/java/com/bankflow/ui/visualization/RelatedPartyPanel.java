package com.bankflow.ui.visualization;

import com.bankflow.io.PersonnelCacheService;
import com.bankflow.model.CompanyAffiliation;
import com.bankflow.model.TransactionRecord;
import com.bankflow.ui.UIConstants;
import com.bankflow.util.TransactionClassifier;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 企业画像分析 ·「高管股东」页签。
 * <p>
 * 把原「关联自然人」「股东企业」两个页签合并为一张表，用顶部开关切换方向，
 * 并在登记信息之外补两个办案视角：
 * <ul>
 *     <li>与企业资金往来情况：该关联人与当前企业主体的流水笔数 / 进出金额（只统计本方流水）</li>
 *     <li>人事档案：公安机关以外调取的人事档案是否已录入（可配合「时间碰撞」看任职区间）</li>
 * </ul>
 * 登记信息只做展示，不参与流水计算；往来列只是同名汇总，不做身份穿透。
 * 表格样式（表头、字号、行高、斑马纹）与「资金爆发」页签的爆发期一览保持一致。
 */
public class RelatedPartyPanel extends JPanel {

    private enum View { PERSON, COMPANY }

    private final List<CompanyAffiliation> persons = new ArrayList<>();
    private final List<CompanyAffiliation> companies = new ArrayList<>();
    private List<TransactionRecord> transactions = new ArrayList<>();

    private View view = View.PERSON;
    private Consumer<String> navigateCallback;

    private final JToggleButton personBtn = new JToggleButton("关联自然人");
    private final JToggleButton companyBtn = new JToggleButton("股东企业");
    private final JLabel countLabel = new JLabel("0 条");
    private final JLabel emptyLabel = new JLabel("", SwingConstants.CENTER);
    private final DefaultTableModel model;
    private final JTable table;
    private final JPanel content = new JPanel(new CardLayout());

    /** 人事档案状态缓存：姓名+证件号 → 状态文案；案件切换（clearAll）或页签重新展示时失效 */
    private final Map<String, String> caseStatusCache = new HashMap<>();
    /** 首次加载档案状态的后台任务（逐行同步读盘会卡 EDT） */
    private SwingWorker<Map<String, String>, Void> caseStatusWorker;

    public RelatedPartyPanel() {
        setLayout(new BorderLayout(0, UIConstants.SPACING_SM));
        setBackground(UIConstants.PAGE_BG);
        setBorder(BorderFactory.createEmptyBorder(UIConstants.SPACING_MD, UIConstants.SPACING_MD,
                UIConstants.SPACING_MD, UIConstants.SPACING_MD));

        // ---------- 标题条：左标题 + 方向开关，右计数 ----------
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(UIConstants.SECTION_BG);
        header.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_SM),
                BorderFactory.createEmptyBorder(6, 14, 6, 14)));

        JLabel title = new JLabel("高管股东");
        title.setFont(UIConstants.SUBTITLE_FONT);
        title.setForeground(UIConstants.TEXT_PRIMARY);

        styleToggle(personBtn, true);
        styleToggle(companyBtn, false);
        ButtonGroup group = new ButtonGroup();
        group.add(personBtn);
        group.add(companyBtn);
        personBtn.addActionListener(e -> switchView(View.PERSON));
        companyBtn.addActionListener(e -> switchView(View.COMPANY));

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        left.setOpaque(false);
        left.add(title);
        left.add(Box.createHorizontalStrut(8));
        left.add(personBtn);
        left.add(companyBtn);

        countLabel.setFont(UIConstants.SMALL_FONT);
        countLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);

        header.add(left, BorderLayout.WEST);
        header.add(countLabel, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        // ---------- 表格 ----------
        model = new DefaultTableModel(new Object[]{"姓名 / 企业", "角色", "职务 / 出资", "与企业资金往来情况", "人事档案"}, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        table = new JTable(model);
        // 表格样式与「资金爆发」页签的爆发期一览保持一致（字号 / 表头 / 行高 / 斑马纹）
        table.setFont(UIConstants.SMALL_FONT);
        table.setRowHeight(UIConstants.TABLE_ROW_HEIGHT);
        table.setShowVerticalLines(false);
        table.setGridColor(UIConstants.BORDER_LIGHT);
        table.setSelectionBackground(UIConstants.PRIMARY_LIGHT);
        table.setSelectionForeground(UIConstants.TEXT_PRIMARY);
        table.setFillsViewportHeight(true);
        javax.swing.table.JTableHeader tableHeader = table.getTableHeader();
        tableHeader.setFont(UIConstants.SMALL_FONT.deriveFont(java.awt.Font.BOLD));
        tableHeader.setBackground(UIConstants.TABLE_HEADER_BG);
        tableHeader.setForeground(UIConstants.TABLE_HEADER_FG);
        tableHeader.setReorderingAllowed(false);
        tableHeader.setPreferredSize(new Dimension(tableHeader.getPreferredSize().width, 36));

        table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean sel,
                                                                     boolean focus, int row, int col) {
                Component c = super.getTableCellRendererComponent(t, value, sel, focus, row, col);
                setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
                if (sel) return c;
                c.setBackground(row % 2 == 0 ? UIConstants.CARD_BG : UIConstants.SECTION_BG);
                switch (col) {
                    case 1:
                        c.setForeground(UIConstants.PRIMARY_COLOR);
                        break;
                    case 3:
                        c.setForeground("无往来".equals(value) ? UIConstants.TEXT_PLACEHOLDER : UIConstants.WARNING_COLOR);
                        break;
                    case 4:
                        c.setForeground("—".equals(value) ? UIConstants.TEXT_PLACEHOLDER : UIConstants.TEXT_SECONDARY);
                        break;
                    default:
                        c.setForeground(UIConstants.TEXT_PRIMARY);
                }
                return c;
            }
        });
        table.getColumnModel().getColumn(0).setPreferredWidth(220);
        table.getColumnModel().getColumn(1).setPreferredWidth(90);
        table.getColumnModel().getColumn(2).setPreferredWidth(240);
        table.getColumnModel().getColumn(3).setPreferredWidth(210);
        table.getColumnModel().getColumn(4).setPreferredWidth(90);

        // 双击名称列跳转到对应分析主体（人员 → 人员画像，企业 → 企业画像）
        table.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() != 2 || navigateCallback == null) return;
                int row = table.rowAtPoint(e.getPoint());
                if (row < 0 || table.columnAtPoint(e.getPoint()) != 0) return;
                Object v = model.getValueAt(row, 0);
                if (v != null && !String.valueOf(v).trim().isEmpty()) {
                    navigateCallback.accept(String.valueOf(v).trim());
                }
            }
        });

        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_SM));
        scroll.getViewport().setBackground(UIConstants.CARD_BG);
        scroll.getVerticalScrollBar().setUnitIncrement(16);

        emptyLabel.setFont(UIConstants.LABEL_FONT);
        emptyLabel.setForeground(UIConstants.TEXT_PLACEHOLDER);

        content.setBackground(UIConstants.PAGE_BG);
        content.add(scroll, "table");
        content.add(emptyLabel, "empty");
        add(content, BorderLayout.CENTER);

        // 切回本页签时重读人事档案，履历/档案编辑后无需重新分析（缓存失效后后台重载，不卡 EDT）
        addComponentListener(new ComponentAdapter() {
            @Override public void componentShown(ComponentEvent e) {
                caseStatusCache.clear();
                rebuild();
            }
        });

        updateToggleText();
        rebuild();
    }

    private static void styleToggle(JToggleButton btn, boolean selected) {
        btn.setSelected(selected);
        btn.setFont(UIConstants.SMALL_FONT);
        btn.setFocusPainted(false);
        btn.setBorder(BorderFactory.createCompoundBorder(
                new com.bankflow.ui.theme.RoundedLineBorder(UIConstants.BORDER_LIGHT, UIConstants.RADIUS_SM),
                BorderFactory.createEmptyBorder(2, 10, 2, 10)));
        btn.setBackground(selected ? UIConstants.PRIMARY_LIGHT : UIConstants.CARD_BG);
    }

    public void setNavigateCallback(Consumer<String> callback) {
        this.navigateCallback = callback;
    }

    /** 关联自然人（企业 → 人） */
    public void setPersons(List<CompanyAffiliation> list) {
        persons.clear();
        if (list != null) persons.addAll(list);
        updateToggleText();
        rebuild();
    }

    /** 股东企业（企业 → 投资/持股企业） */
    public void setShareholders(List<CompanyAffiliation> list) {
        companies.clear();
        if (list != null) companies.addAll(list);
        updateToggleText();
        rebuild();
    }

    /** 当前企业主体的本方流水，用于统计同名对手方往来 */
    public void setTransactions(List<TransactionRecord> list) {
        this.transactions = list != null ? list : new ArrayList<>();
        rebuild();
    }

    public void clearAll() {
        persons.clear();
        companies.clear();
        transactions = new ArrayList<>();
        // 案件切换：档案状态缓存一并失效，避免读到上一案件的状态
        caseStatusCache.clear();
        if (caseStatusWorker != null && !caseStatusWorker.isDone()) caseStatusWorker.cancel(true);
        updateToggleText();
        rebuild();
    }

    private void switchView(View v) {
        this.view = v;
        personBtn.setBackground(v == View.PERSON ? UIConstants.PRIMARY_LIGHT : UIConstants.CARD_BG);
        companyBtn.setBackground(v == View.COMPANY ? UIConstants.PRIMARY_LIGHT : UIConstants.CARD_BG);
        rebuild();
    }

    private void updateToggleText() {
        personBtn.setText("关联自然人 " + persons.size());
        companyBtn.setText("股东企业 " + companies.size());
    }

    private void rebuild() {
        List<CompanyAffiliation> rowsData = view == View.PERSON ? persons : companies;
        model.setRowCount(0);

        if (rowsData.isEmpty()) {
            countLabel.setText("0 条");
            emptyLabel.setText(emptyText());
            ((CardLayout) content.getLayout()).show(content, "empty");
            return;
        }

        Map<String, Flow> flows = aggregateFlows();
        boolean withCaseColumn = view == View.PERSON;
        // 档案状态未命中缓存的行：先占位，后台线程批量读盘后回填
        List<String[]> statusMisses = withCaseColumn ? new ArrayList<>() : null;
        for (CompanyAffiliation a : rowsData) {
            String name = (view == View.PERSON ? a.getPersonName() : a.getCompanyName());
            if (name == null) continue;
            name = name.trim();
            Flow flow = flows.get(name);
            String status = "—";
            if (withCaseColumn) {
                status = caseStatusCache.get(caseStatusKey(name, a.getIdCard()));
                if (status == null) {
                    status = "读取中…";
                    statusMisses.add(new String[]{name, a.getIdCard()});
                }
            }
            model.addRow(new Object[]{
                    name,
                    a.getRole(),
                    a.getDetail(),
                    flow == null ? "无往来" : flow.describe(),
                    status
            });
        }
        countLabel.setText(rowsData.size() + " 条");
        ((CardLayout) content.getLayout()).show(content, "table");
        if (statusMisses != null && !statusMisses.isEmpty()) {
            loadCaseStatuses(statusMisses);
        }
    }

    private static String caseStatusKey(String name, String idCard) {
        return name + "" + (idCard != null ? idCard.trim() : "");
    }

    /** 首次加载人事档案状态放后台线程：PersonnelCacheService.load 是全量读盘解析 JSON，逐行同步调用会卡死 EDT */
    private void loadCaseStatuses(List<String[]> targets) {
        if (caseStatusWorker != null && !caseStatusWorker.isDone()) caseStatusWorker.cancel(true);
        caseStatusWorker = new SwingWorker<Map<String, String>, Void>() {
            @Override
            protected Map<String, String> doInBackground() {
                Map<String, String> result = new HashMap<>();
                for (String[] t : targets) {
                    if (isCancelled()) return null;
                    result.put(caseStatusKey(t[0], t[1]), caseStatus(t[0], t[1]));
                }
                return result;
            }

            @Override
            protected void done() {
                if (isCancelled()) return;
                try {
                    Map<String, String> result = get();
                    if (result != null && !result.isEmpty()) {
                        caseStatusCache.putAll(result);
                        // 回填状态：此时全部命中缓存，不会再触发后台加载
                        rebuild();
                    }
                } catch (Exception ignored) {
                    // 后台读取失败：保持「读取中…」外的其它列可用，下次展示时重试
                }
            }
        };
        caseStatusWorker.execute();
    }

    private String emptyText() {
        return view == View.PERSON
                ? "暂无与该企业存在任职/出资关系的自然人（数据来源：市场监管登记信息）"
                : "暂无持有该企业股权的企业（数据来源：市场监管登记信息）";
    }

    /** 同名汇总：只按对手方名称精确匹配本方流水，不做重名消歧与身份穿透 */
    private Map<String, Flow> aggregateFlows() {
        Map<String, Flow> map = new HashMap<>();
        for (TransactionRecord t : transactions) {
            if (t == null || t.getAbsoluteAmount() == null) continue;
            String cp = t.getCounterparty();
            if (cp == null || cp.trim().isEmpty()) continue;
            String key = cp.trim();
            Flow flow = map.computeIfAbsent(key, k -> new Flow());
            if (TransactionClassifier.isInflow(t)) {
                flow.inCount++;
                flow.inAmount = flow.inAmount.add(t.getAbsoluteAmount());
            } else {
                flow.outCount++;
                flow.outAmount = flow.outAmount.add(t.getAbsoluteAmount());
            }
        }
        return map;
    }

    private static String caseStatus(String name, String idCard) {
        try {
            return PersonnelCacheService.load(name, idCard) != null ? "已上传" : "未上传";
        } catch (Exception e) {
            return "未知";
        }
    }

    private static String wan(BigDecimal amount) {
        if (amount == null || amount.signum() == 0) return "0";
        BigDecimal v = amount.divide(new BigDecimal("10000"), 1, RoundingMode.HALF_UP).stripTrailingZeros();
        return v.toPlainString() + " 万";
    }

    private static class Flow {
        int inCount;   // 企业主体收到（本方进账）
        int outCount;  // 企业主体转出（本方出账）
        BigDecimal inAmount = BigDecimal.ZERO;
        BigDecimal outAmount = BigDecimal.ZERO;

        /** 按关联人视角描述：进 = 企业付给该关联人，出 = 该关联人付给企业 */
        String describe() {
            if (inCount == 0 && outCount == 0) return "无往来";
            StringBuilder sb = new StringBuilder();
            sb.append(inCount + outCount).append(" 笔");
            if (outAmount.signum() > 0) sb.append("｜进 ").append(wan(outAmount));
            if (inAmount.signum() > 0) sb.append(" / 出 ").append(wan(inAmount));
            return sb.toString();
        }
    }
}
