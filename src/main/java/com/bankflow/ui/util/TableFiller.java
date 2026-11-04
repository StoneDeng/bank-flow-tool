package com.bankflow.ui.util;

import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Vector;
import java.util.WeakHashMap;

/**
 * 表格批量/分片灌入工具（第 2 期 2-1 减配版）。
 * <p>
 * 只负责「把已准备好的行数据灌进 model」这一段，不取数、不切后台、不带进度条与取消按钮。
 * 两档行为：
 * <ul>
 *     <li>行数 ≤ {@link #SYNC_ROW_LIMIT}：一次性写入后仅发一次 {@code fireTableDataChanged}；</li>
 *     <li>行数 &gt; 该阈值：先同步灌入第一片，剩余按 {@link #CHUNK_SIZE} 行/片用
 *     {@code SwingUtilities.invokeLater} 续灌，片间让出 EDT；每片发一次
 *     {@code fireTableRowsInserted}（不整体 dataChanged，避免每片触发整表重排序）。</li>
 * </ul>
 * 同一 model 上后发起的填充会自动作废前一次尚未执行的分片，避免快速切换筛选时新旧数据混表。
 * <p>
 * 约束：必须在 EDT 上调用。
 */
public final class TableFiller {

    /** ≤ 该行数走一次性同步灌入 */
    public static final int SYNC_ROW_LIMIT = 5000;
    /** 超过阈值后每片灌入的行数 */
    public static final int CHUNK_SIZE = 2000;

    /** 每个 model 的填充代次，用于作废旧分片；WeakHashMap 避免短命弹窗 model 泄漏 */
    private static final Map<DefaultTableModel, Integer> GENERATIONS = new WeakHashMap<>();

    private TableFiller() {
    }

    /**
     * 灌入表格数据，不关心完成时机。
     */
    public static void fill(DefaultTableModel model, List<Object[]> rows) {
        fill(model, rows, null);
    }

    /**
     * 灌入表格数据。
     *
     * @param model      目标表格模型（必须为 DefaultTableModel）
     * @param rows       已准备好的行数据，允许 null（等价空表）
     * @param onComplete 本次填充真正完成时回调（同步档立即回调；分片档在最后一片后回调）；
     *                   若被同一 model 的后续填充作废，则不会回调。在 EDT 上执行。
     */
    public static void fill(DefaultTableModel model, List<Object[]> rows, Runnable onComplete) {
        Objects.requireNonNull(model, "model");
        List<Object[]> data = rows != null ? rows : Collections.<Object[]>emptyList();
        int generation = nextGeneration(model);
        model.setRowCount(0);
        if (data.isEmpty()) {
            if (onComplete != null) onComplete.run();
            return;
        }
        if (data.size() <= SYNC_ROW_LIMIT) {
            appendRows(model, data, 0, data.size());
            model.fireTableDataChanged();
            if (onComplete != null) onComplete.run();
            return;
        }
        int firstEnd = Math.min(CHUNK_SIZE, data.size());
        appendRows(model, data, 0, firstEnd);
        model.fireTableRowsInserted(0, firstEnd - 1);
        scheduleChunk(model, data, firstEnd, generation, onComplete);
    }

    /**
     * 纯逻辑：给定行数需要排多少片；同步档返回 0。
     */
    public static int chunkCount(int rowCount) {
        if (rowCount <= SYNC_ROW_LIMIT) return 0;
        return (rowCount + CHUNK_SIZE - 1) / CHUNK_SIZE;
    }

    private static void scheduleChunk(DefaultTableModel model, List<Object[]> data, int from,
                                      int generation, Runnable onComplete) {
        SwingUtilities.invokeLater(() -> {
            if (generation != currentGeneration(model)) return;
            int to = Math.min(from + CHUNK_SIZE, data.size());
            appendRows(model, data, from, to);
            model.fireTableRowsInserted(from, to - 1);
            if (to < data.size()) {
                scheduleChunk(model, data, to, generation, onComplete);
            } else if (onComplete != null) {
                onComplete.run();
            }
        });
    }

    /** 直接写 model 内部行向量，事件由调用方统一发送，避免逐行 addRow 的事件风暴 */
    @SuppressWarnings("rawtypes")
    private static void appendRows(DefaultTableModel model, List<Object[]> rows, int from, int to) {
        Vector dataVector = model.getDataVector();
        for (int i = from; i < to; i++) {
            dataVector.addElement(new Vector<Object>(Arrays.asList(rows.get(i))));
        }
    }

    private static synchronized int nextGeneration(DefaultTableModel model) {
        int generation = currentGeneration(model) + 1;
        GENERATIONS.put(model, generation);
        return generation;
    }

    private static synchronized int currentGeneration(DefaultTableModel model) {
        Integer generation = GENERATIONS.get(model);
        return generation == null ? 0 : generation;
    }
}
