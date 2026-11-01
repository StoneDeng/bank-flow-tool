package com.bankflow.analysis;

import com.bankflow.model.AnalysisResultStore;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.DataFilterUtil;

import java.util.*;

/**
 * 风险地图构建器
 * 聚合所有人员的异常交易结果，构建全局行号→最高风险等级的映射
 */
public class RiskMapBuilder {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(RiskMapBuilder.class);

    /**
     * 构建汇总流水异常行风险等级Map
     * 通过行引用一致性（==）将人员局部行号映射为全局去重数据行号
     *
     * @param resultStore 分析结果存储
     * @return key=全局数据行号（0基，不含表头），value=最高风险等级
     */
    public Map<Integer, String> buildRiskMap(AnalysisResultStore resultStore) {
        Map<Integer, String> map = new HashMap<>();
        Map<String, AnalysisResultStore.PersonAnalysis> personMap = resultStore.getPersonAnalysisMap();
        if (personMap == null) return map;

        // 构建全局行引用→行号的恒等映射（O(n)）
        List<List<String>> globalData = resultStore.getDeduplicatedData();
        if (globalData == null || globalData.size() <= 1) return map;
        IdentityHashMap<List<String>, Integer> globalRowToIndex = new IdentityHashMap<>();
        for (int i = 1; i < globalData.size(); i++) {
            globalRowToIndex.put(globalData.get(i), i - 1); // 0基，不含表头
        }

        for (Map.Entry<String, AnalysisResultStore.PersonAnalysis> entry : personMap.entrySet()) {
            String person = entry.getKey();
            AnalysisResultStore.PersonAnalysis pa = entry.getValue();
            List<AnomalyDetector.AnomalyTransaction> txns = pa.getAnomalyTransactions();
            if (txns == null || txns.isEmpty()) continue;

            // 基于 TransactionRecord 检测时，行号已是全局行号，无需再做局部→全局映射（省一次全量过滤）
            boolean indicesGlobal = pa.isAnomalyIndicesGlobal();
            Map<Integer, Integer> localToGlobal = null;
            if (!indicesGlobal) {
                // 构建该人员的局部行号→全局行号映射
                List<List<String>> personFiltered = DataFilterUtil.filterTargetRelatedData(globalData, person);
                localToGlobal = new HashMap<>();
                for (int i = 1; i < personFiltered.size(); i++) {
                    Integer globalIdx = globalRowToIndex.get(personFiltered.get(i));
                    if (globalIdx != null) {
                        localToGlobal.put(i - 1, globalIdx); // 局部0基 → 全局0基
                    }
                }
            }

            for (AnomalyDetector.AnomalyTransaction txn : txns) {
                String risk = txn.getRiskLevel();
                // 收集所有需要标记的行号：主行 + 相关行（拆分/现金合并的所有参与行）
                List<Integer> allLocalIndices = new ArrayList<>();
                if (txn.getSourceRowIndex() >= 0) {
                    allLocalIndices.add(txn.getSourceRowIndex());
                }
                List<Integer> related = txn.getRelatedSourceRowIndices();
                if (related != null) {
                    for (int idx : related) {
                        if (idx >= 0 && !allLocalIndices.contains(idx)) {
                            allLocalIndices.add(idx);
                        }
                    }
                }
                for (int localIdx : allLocalIndices) {
                    Integer globalIdx = indicesGlobal ? Integer.valueOf(localIdx) : localToGlobal.get(localIdx);
                    if (globalIdx == null) continue;
                    String existing = map.get(globalIdx);
                    if (existing == null || riskPriority(risk) > riskPriority(existing)) {
                        map.put(globalIdx, risk);
                    }
                }
            }
        }
        return map;
    }

    private static int riskPriority(String level) {
        if (level == null) return 0;
        switch (level) {
            case "极高": return 4;
            case "高": return 3;
            case "中": return 2;
            case "低": return 1;
            default: return 0;
        }
    }
}
