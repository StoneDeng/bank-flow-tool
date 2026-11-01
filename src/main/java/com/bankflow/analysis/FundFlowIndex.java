package com.bankflow.analysis;

import com.bankflow.model.TransactionRecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 全 JVM 共享的只读交易索引——避免多线程/多分析器实例对同一批 records 重复构建索引。
 * <p>
 * 设计规则：
 * <ul>
 *   <li>key 是 List<TransactionRecord> 的引用（IdentityHashMap 语义），按引用相等做缓存，同一份 records 全 JVM 只构建一次</li>
 *   <li>共享内容为 TransactionRecord 索引（只读），FundFlowAnalyzer 追踪时按需包装为 Transaction（带追踪专用字段）</li>
 *   <li>线程安全：ConcurrentHashMap + computeIfAbsent，读远多于写</li>
 * </ul>
 * <p>
 * 内存收益示例：100 万条 records
 * 原方案 = 每线程全量 Transaction 包装 ~280MB × 线程数
 * 共享后 = 索引只一份 ~50MB + Transaction 包装只给追踪路径上的几百条
 */
public final class FundFlowIndex {

    /** name → TransactionRecord 列表（用 nameClean 构建索引） */
    public final Map<String, List<TransactionRecord>> nameIndex;
    /** account/card/previousAccounts → TransactionRecord 列表（去空白标准化） */
    public final Map<String, List<TransactionRecord>> accountIndex;
    /** 曾用账号 → 主账号 反向映射（跨账号跳跃追踪用） */
    public final Map<String, String> prevToCurrentAccount;
    /** 原始 records 列表引用（便于上层做引用相等判断） */
    public final List<TransactionRecord> records;
    /** 构建耗时（毫秒） */
    public final long buildTimeMs;

    private static final ConcurrentHashMap<List<TransactionRecord>, FundFlowIndex> CACHE =
            new ConcurrentHashMap<>();

    /** 按 records 引用缓存，同一份 records 全 JVM 只构建一次。线程安全。 */
    public static FundFlowIndex getOrBuild(List<TransactionRecord> records) {
        if (records == null || records.isEmpty()) {
            throw new IllegalArgumentException("records 不能为 null 或空");
        }
        FundFlowIndex existing = CACHE.get(records);
        if (existing != null) return existing;
        return CACHE.computeIfAbsent(records, FundFlowIndex::doBuild);
    }

    public static void invalidate(List<TransactionRecord> records) { CACHE.remove(records); }
    public static void invalidateAll() { CACHE.clear(); }
    public static int cacheSize() { return CACHE.size(); }

    private static FundFlowIndex doBuild(List<TransactionRecord> records) {
        long start = System.currentTimeMillis();
        Map<String, List<TransactionRecord>> nameIdx = new HashMap<>();
        Map<String, List<TransactionRecord>> accIdx = new HashMap<>();

        for (TransactionRecord r : records) {
            if (r == null || r.amount == null) continue;

            String nameKey = r.nameClean != null ? r.nameClean
                    : (r.name != null ? r.name.trim() : null);
            if (nameKey != null && !nameKey.isEmpty()) {
                nameIdx.computeIfAbsent(nameKey, k -> new ArrayList<>()).add(r);
            }

            addAccKey(accIdx, r.accountClean, r);
            addAccKey(accIdx, r.cardClean, r);
            if (r.previousAccounts != null) {
                for (String pa : r.previousAccounts) {
                    if (pa != null) addAccKey(accIdx, pa.trim(), r);
                }
            }
        }

        Map<String, String> prevToCur = new HashMap<>();
        for (TransactionRecord r : records) {
            if (r.previousAccounts == null || r.account == null || r.account.isEmpty()) continue;
            String mainAcc = r.account.trim();
            if (mainAcc.isEmpty()) continue;
            for (String pa : r.previousAccounts) {
                if (pa != null && !pa.trim().isEmpty()) {
                    prevToCur.putIfAbsent(pa.trim(), mainAcc);
                }
            }
        }

        long elapsed = System.currentTimeMillis() - start;
        return new FundFlowIndex(
                Collections.unmodifiableMap(nameIdx),
                Collections.unmodifiableMap(accIdx),
                Collections.unmodifiableMap(prevToCur),
                records,
                elapsed
        );
    }

    private static void addAccKey(Map<String, List<TransactionRecord>> idx, String key, TransactionRecord record) {
        if (key == null) return;
        String k = key.trim();
        if (k.isEmpty()) return;
        idx.computeIfAbsent(k, x -> new ArrayList<>()).add(record);
    }

    private FundFlowIndex(Map<String, List<TransactionRecord>> nameIndex,
                          Map<String, List<TransactionRecord>> accountIndex,
                          Map<String, String> prevToCurrentAccount,
                          List<TransactionRecord> records,
                          long buildTimeMs) {
        this.nameIndex = nameIndex;
        this.accountIndex = accountIndex;
        this.prevToCurrentAccount = prevToCurrentAccount;
        this.records = records;
        this.buildTimeMs = buildTimeMs;
    }
}
