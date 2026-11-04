package com.bankflow.ui.util;

import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import javax.swing.event.TableModelEvent;
import javax.swing.table.DefaultTableModel;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TableFiller 分片边界与事件策略测试（第 2 期 2-1） */
class TableFillerTest {

    @Test
    void chunkCount_boundaries() {
        assertEquals(0, TableFiller.chunkCount(0));
        assertEquals(0, TableFiller.chunkCount(2000));
        assertEquals(0, TableFiller.chunkCount(5000));
        assertEquals(3, TableFiller.chunkCount(5001));
        assertEquals(3, TableFiller.chunkCount(6000));
        assertEquals(4, TableFiller.chunkCount(6001));
        assertEquals(50, TableFiller.chunkCount(100000));
    }

    @Test
    void syncFill_singleDataChangedEvent() throws Exception {
        DefaultTableModel model = newModel();
        int[] updates = {0};
        int[] inserts = {0};
        model.addTableModelListener(e -> {
            if (e.getType() == TableModelEvent.UPDATE && e.getFirstRow() == 0
                    && e.getLastRow() == Integer.MAX_VALUE) {
                updates[0]++;
            }
            if (e.getType() == TableModelEvent.INSERT) inserts[0]++;
        });
        List<Object[]> rows = rows(5000);
        SwingUtilities.invokeAndWait(() -> TableFiller.fill(model, rows, null));
        assertEquals(5000, model.getRowCount());
        assertEquals(1, updates[0], "同步档只应发一次 fireTableDataChanged");
        assertEquals(0, inserts[0]);
    }

    @Test
    void chunkedFill_firstChunkVisibleThenAllRows() throws Exception {
        DefaultTableModel model = newModel();
        int[] inserts = {0};
        model.addTableModelListener(e -> {
            if (e.getType() == TableModelEvent.INSERT) inserts[0]++;
        });
        List<Object[]> rows = rows(5001);
        CountDownLatch done = new CountDownLatch(1);
        // 首片行数必须在 EDT 内、fill 刚返回时快照：若放到 invokeAndWait 之后读取，
        // 排队的后续分片可能已被 EDT 执行完，读到 5001 行（跨线程读 EDT 中间态本就不可靠）
        int[] firstChunkRows = {0};
        SwingUtilities.invokeAndWait(() -> {
            TableFiller.fill(model, rows, done::countDown);
            firstChunkRows[0] = model.getRowCount();
        });

        // 首片同步写入，返回时立即可见 2000 行
        assertEquals(2000, firstChunkRows[0]);
        assertTrue(done.await(5, TimeUnit.SECONDS), "分片填充应在 5s 内完成");
        assertEquals(5001, model.getRowCount());
        assertEquals(3, inserts[0], "5001 行应分 3 片、发 3 次 INSERT 事件");
        assertEquals("row-5000", model.getValueAt(5000, 0));
    }

    @Test
    void newerFill_supersedesPendingChunks() throws Exception {
        DefaultTableModel model = newModel();
        AtomicBoolean firstDone = new AtomicBoolean(false);
        List<Object[]> big = rows(6000);
        List<Object[]> small = rows(10);
        SwingUtilities.invokeAndWait(() -> {
            TableFiller.fill(model, big, () -> firstDone.set(true));
            TableFiller.fill(model, small, null);
        });
        // 让已排队的旧分片跑完（应发现自己已作废）
        SwingUtilities.invokeAndWait(() -> { });
        assertEquals(10, model.getRowCount());
        assertFalse(firstDone.get(), "被后续填充作废的分片不应回调完成");
    }

    private static DefaultTableModel newModel() {
        return new DefaultTableModel(new String[]{"值"}, 0);
    }

    private static List<Object[]> rows(int count) {
        List<Object[]> rows = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            rows.add(new Object[]{"row-" + i});
        }
        return rows;
    }
}
