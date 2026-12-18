package com.bankflow.analysis.trace;

/**
 * 汇总流水资金追踪所需的列索引。
 * <p>
 * 全部使用原始数据列索引（与 {@code deduplicatedData} 的表头一致），
 * 避免可见列索引与原始列索引混用：曾用账号列在界面上被隐藏，只有原始索引可用。
 */
public class TraceColumns {

    /** 姓名 */
    public final int name;
    /** 本人账号 */
    public final int account;
    /** 本方卡号 */
    public final int card;
    /** 对方账号 */
    public final int counterpartyAccount;
    /** 对方名称 */
    public final int counterpartyName;
    /** 交易时间 */
    public final int time;
    /** 交易金额 */
    public final int amount;
    /** 交易摘要 */
    public final int tradeSummary;
    /** 交易类型 */
    public final int tradeType;
    /** 借贷标志 */
    public final int debitCredit;
    /** 曾用账号（界面隐藏列，只能按原始列索引读取） */
    public final int previousAccount;

    public TraceColumns(int name, int account, int card, int counterpartyAccount,
                        int counterpartyName, int time, int amount, int tradeSummary,
                        int tradeType, int debitCredit, int previousAccount) {
        this.name = name;
        this.account = account;
        this.card = card;
        this.counterpartyAccount = counterpartyAccount;
        this.counterpartyName = counterpartyName;
        this.time = time;
        this.amount = amount;
        this.tradeSummary = tradeSummary;
        this.tradeType = tradeType;
        this.debitCredit = debitCredit;
        this.previousAccount = previousAccount;
    }
}
