package com.bankflow.model;

import com.bankflow.analysis.result.AnalysisResultStore;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class AnalysisResultStoreSubjectIndexTest {

    @Test
    void 主体索引可预建且数据源替换后失效() throws Exception {
        AnalysisResultStore store = new AnalysisResultStore();
        List<TransactionRecord> records = Arrays.asList(record("张三"), record("李四"));
        store.setDeduplicatedTransactions(records);

        store.prebuildSubjectTransactionIndex();

        Field indexField = com.bankflow.analysis.result.GlobalAnalysisResults.class
                .getDeclaredField("subjectTransactionIndex");
        indexField.setAccessible(true);
        Field sourceField = com.bankflow.analysis.result.GlobalAnalysisResults.class
                .getDeclaredField("subjectIndexSource");
        sourceField.setAccessible(true);
        assertNotNull(indexField.get(store.getGlobalResults()));
        assertSame(records, sourceField.get(store.getGlobalResults()));

        store.setDeduplicatedTransactions(Arrays.asList(record("王五")));

        assertNull(indexField.get(store.getGlobalResults()));
        assertNull(sourceField.get(store.getGlobalResults()));
    }

    private static TransactionRecord record(String name) {
        TransactionRecord record = TransactionRecord.builder().name(name).build();
        record.computeCleanFields();
        return record;
    }
}
