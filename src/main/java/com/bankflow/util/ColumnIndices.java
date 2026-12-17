package com.bankflow.util;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 列索引统一解析结果
 * 
 * 一次解析所有列索引，各分析器共享此结果，避免：
 * 1. 每个分析器各自维护 findColumnIndex 逻辑
 * 2. 数据预处理新增列后，下游分析器列索引不同步
 * 3. 并行任务中多次重复解析表头
 * 
 * 使用方式：
 *   ColumnIndices cols = ColumnIndices.fromHeader(headerRow);
 *   int nameIdx = cols.nameIndex;
 */
public final class ColumnIndices {

    /** 内容相等缓存：同一个 header List（equals 语义）多次调用 fromHeader 时复用解析结果。
     *  同一批数据预处理、FundFlowAnalyzer、RelationshipAnalyzer、Pipeline 都会传同一份 header 引用进来，
     *  一次解析，后续全部命中缓存；HashMap 本身线程不安全，但 header 解析发生在 EDT 或单线程预处理阶段，不会并发。*/
    private static final Map<List<String>, ColumnIndices> HEADER_CACHE = new java.util.HashMap<>(4);

    // ====== 核心列（所有分析器共用）======
    /** 名称 */
    public final int nameIndex;
    /** 交易对方名称（兼容"对方名称"） */
    public final int counterpartyNameIndex;
    /** 交易金额 */
    public final int amountIndex;
    /** 借贷标志（进/出） */
    public final int debitCreditIndex;
    /** 交易时间 */
    public final int timeIndex;

    // ====== 交易详情列 ======
    /** 交易摘要（如"手续费"、"利息"等） */
    public final int tradeSummaryIndex;
    /** 交易类型（如"现金"、"转账"） */
    public final int tradeTypeIndex;
    /** 现金标志 */
    public final int cashFlagIndex;
    /** 备注 */
    public final int remarkIndex;
    /** 商户名称（部分银行流水含，保险机构判定多字段来源之一） */
    public final int merchantIndex;
    /** 反馈单位 */
    public final int feedbackUnitIndex;
    /** 交易网点 */
    public final int tradeBranchIndex;
    /** 交易柜员号（现金存取现用于识别"同一柜员"） */
    public final int tellerIndex;

    // ====== 账号相关列 ======
    /** 查询卡号（兼容"本方卡号"、"本方账号"） */
    public final int accountIndex;
    /** 本方卡号（独立列，与查询卡号互补） */
    public final int cardIndex;
    /** 本方账号（标准列「本方账号」，独立于查询卡号/本方卡号） */
    public final int ownAccountIndex;
    /** 曾用账号 */
    public final int previousAccountIndex;
    /** 交易对方账号 */
    public final int counterpartyAccountIndex;
    /** 交易对方账号开户行 */
    public final int counterpartyBankIndex;
    /** 本方开户行（兼容"账号开户行"） */
    public final int accountBankIndex;
    /** 账户余额（交易后余额，资金池归集用） */
    public final int balanceIndex;

    private ColumnIndices(List<String> header) {
        // 核心列
        this.nameIndex = find(header, "名称");
        this.counterpartyNameIndex = find(header, "交易对方名称", "对方名称");
        this.amountIndex = find(header, "交易金额");
        this.debitCreditIndex = find(header, "借贷标志");
        this.timeIndex = find(header, "交易时间");

        // 交易详情列
        this.tradeSummaryIndex = find(header, "交易摘要");
        this.tradeTypeIndex = find(header, "交易类型");
        this.cashFlagIndex = find(header, "现金标志");
        this.remarkIndex = find(header, "备注");
        this.merchantIndex = find(header, "商户名称");
        this.feedbackUnitIndex = find(header, "反馈单位");
        this.tradeBranchIndex = find(header, "交易网点名称", "交易网点");
        this.tellerIndex = find(header, "交易柜员号", "柜员号", "经办柜员");

        // 账号相关列
        this.accountIndex = find(header, "查询卡号", "本方卡号", "本方账号");
        this.cardIndex = find(header, "本方卡号");
        this.ownAccountIndex = find(header, "本方账号");
        this.previousAccountIndex = find(header, "曾用账号");
        this.counterpartyAccountIndex = find(header, "交易对方账号");
        this.counterpartyBankIndex = find(header, "交易对方账号开户行");
        this.accountBankIndex = find(header, "本方开户行", "账号开户行");
        this.balanceIndex = find(header, "账户余额", "交易余额", "余额");
    }

    /**
     * 从表头行一次性解析所有列索引（带内容相等缓存，同一 header 多次调用只解析一次）
     * @param header 表头行（List<String>）
     * @return 列索引集合（不可变）
     */
    public static ColumnIndices fromHeader(List<String> header) {
        if (header == null) return new ColumnIndices(java.util.Collections.emptyList());
        ColumnIndices cached = HEADER_CACHE.get(header);
        if (cached != null) return cached;
        ColumnIndices fresh = new ColumnIndices(header);
        HEADER_CACHE.put(header, fresh);
        return fresh;
    }

    /** 清空缓存（切换案件或 target.headers 变更时调用） */
    public static void clearCache() {
        HEADER_CACHE.clear();
    }

    /**
     * 查找单个列索引（供外部临时使用）
     */
    public static int find(List<String> header, String columnName) {
        return ColumnIndexFinder.findColumnIndex(header, columnName);
    }

    /**
     * 按优先级查找多个可能的列名，返回第一个匹配的索引
     */
    public static int find(List<String> header, String... possibleNames) {
        return ColumnIndexFinder.findColumnIndex(header, possibleNames);
    }

    @Override
    public String toString() {
        return "ColumnIndices{" +
                "name=" + nameIndex +
                ", counterparty=" + counterpartyNameIndex +
                ", amount=" + amountIndex +
                ", debitCredit=" + debitCreditIndex +
                ", time=" + timeIndex +
                ", account=" + accountIndex
                + ", ownAccount=" + ownAccountIndex +
                ", previousAccount=" + previousAccountIndex +
                ", counterpartyAccount=" + counterpartyAccountIndex +
                '}';
    }
}
