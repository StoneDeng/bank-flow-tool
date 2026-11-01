package com.bankflow.util;

import java.util.List;

/**
 * rawData 列索引的共享载体 —— 一处创建，多处传递，避免各模块重复存储导致不同步。
 * <p>
 * 典型用法：
 * <pre>
 *   RawDataIndices indices = RawDataIndices.fromHeaders(headers);
 *   collisionTab.setRawDataIndices(rawData, indices);
 *   familyAssetTab.setRawDataIndices(rawData, headers, indices);
 * </pre>
 */
public final class RawDataIndices {

    public final int nameIndex;
    public final int counterpartyIndex;
    public final int amountIndex;
    public final int timeIndex;
    public final int debitCreditIndex;
    public final int summaryIndex;

    public RawDataIndices(int nameIndex, int counterpartyIndex, int amountIndex,
                          int timeIndex, int debitCreditIndex, int summaryIndex) {
        this.nameIndex = nameIndex;
        this.counterpartyIndex = counterpartyIndex;
        this.amountIndex = amountIndex;
        this.timeIndex = timeIndex;
        this.debitCreditIndex = debitCreditIndex;
        this.summaryIndex = summaryIndex;
    }

    /**
     * 从表头自动解析各列索引。
     * 未找到的列索引为 -1（debitCreditIndex / summaryIndex 允许缺失）。
     */
    public static RawDataIndices fromHeaders(List<String> headers) {
        int nameIdx = ColumnIndexFinder.findColumnIndex(headers, "名称");
        int cpIdx = ColumnIndexFinder.findColumnIndex(headers, "交易对方名称") >= 0
                ? ColumnIndexFinder.findColumnIndex(headers, "交易对方名称")
                : ColumnIndexFinder.findColumnIndex(headers, "对方名称");
        int amtIdx = ColumnIndexFinder.findColumnIndex(headers, "交易金额");
        int timeIdx = ColumnIndexFinder.findColumnIndex(headers, "交易时间");
        int dcIdx = ColumnIndexFinder.findColumnIndex(headers, "借贷标志");
        int summaryIdx = ColumnIndexFinder.findColumnIndex(headers, "摘要");
        return new RawDataIndices(nameIdx, cpIdx, amtIdx, timeIdx, dcIdx, summaryIdx);
    }

    /** 所有必要索引是否已就绪（name/counterparty/amount/time 均 >= 0） */
    public boolean isReady() {
        return nameIndex >= 0 && counterpartyIndex >= 0 && amountIndex >= 0 && timeIndex >= 0;
    }
}
