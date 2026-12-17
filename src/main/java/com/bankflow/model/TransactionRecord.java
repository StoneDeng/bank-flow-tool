package com.bankflow.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 交易记录模型类
 * 强类型封装交易数据，提升代码可读性和类型安全性。
 * <p>
 * 核心字段为 public，供 FundFlowAnalyzer 等高频分析器直接访问（避免 getter 开销）；
 * 外部通过 getter/setter 操作。账号字段在构造时统一标准化（去空白、空串转 null）。
 */
public class TransactionRecord {

    private static final Pattern WS_PATTERN = Pattern.compile("\\s+");
    /** 清洗名称/对手名：trim + 去所有空白字符（含全角空格　、零宽字符 \u200B 等） */
    private static String cleanName(String s) {
        if (s == null) return "";
        return WS_PATTERN.matcher(s.trim()).replaceAll("");
    }
    /** 清洗账号/卡号：去所有空白，空串转 null */
    private static String normalizeAccount2(String s) {
        if (s == null) return null;
        String t = WS_PATTERN.matcher(s.trim()).replaceAll("");
        return t.isEmpty() ? null : t;
    }
    /** trim，null 安全 */
    private static String safeTrim(String s) {
        return s != null ? s.trim() : "";
    }
    /** 把字段值全部转换为快速版本——DataPreprocessingPipeline.toTransactions 时调用 */
    public void computeCleanFields() {
        this.nameClean = cleanName(this.name);
        this.counterpartyClean = cleanName(this.counterparty);
        this.debitCreditClean = safeTrim(this.debitCredit);
        this.summaryClean = safeTrim(this.summary);
        this.accountClean = normalizeAccount2(this.account);
        this.counterpartyAccountClean = normalizeAccount2(this.counterpartyAccount);
        this.cardClean = normalizeAccount2(this.card);
        this.ownAccountClean = normalizeAccount2(this.ownAccount);
        this.accountBankClean = safeTrim(this.accountBank);
        this.counterpartyBankClean = safeTrim(this.counterpartyBank);
        this.amountAbs = this.amount != null ? this.amount.abs() : BigDecimal.ZERO;
    }

    // 基础字段（从流水数据中提取）
    public String name;                    // 姓名/账户名
    public String counterparty;            // 对手方
    public BigDecimal amount;              // 交易金额
    public String debitCredit;             // 收支类型（进/出）
    public LocalDateTime time;             // 交易时间
    public String tradeType;               // 交易类型
    public String summary;                 // 交易摘要
    public String remark;                  // 备注
    public String merchant;                // 商户名称（部分银行流水含，保险机构判定多字段来源之一）
    public String cashFlag;                // 现金标志（是/否 或 现金交易/非现金交易）
    public String bank;                    // 银行名称
    public String accountNumber;           // 本方账号（脱敏）
    public String tradeBranch;             // 交易网点名称（现金交易展示用）
    public String teller;                  // 交易柜员号（现金存取现，用于"同一柜员"碰撞）

    // 账号相关字段（资金流追踪用）
    public String account;                 // 查询卡号（本方账号/卡号，已去空白）
    public String counterpartyAccount;     // 交易对方账号
    public String accountBank;             // 本方账号开户行
    public String counterpartyBank;        // 交易对方账号开户行
    public String card;                    // 本方卡号（与 account 互补）
    public String ownAccount;              // 本方账号（标准列「本方账号」，独立于查询卡号 account / 本方卡号 card）
    public BigDecimal balance;             // 交易后账户余额，可能为 null
    public List<String> previousAccounts;  // 曾用账号（已拆分，不可变）

    // 原始行数据（保留用于导出）。直接引用原始行列表，不做数组拷贝以节省大数据量下的内存
    public List<String> originalRow;

    // 额外字段（分析过程中添加）
    public String recordId;                // 记录唯一标识
    public int sourceRowIndex = -1;        // 在 deduplicatedData 中的数据行索引（0基，不含表头），-1表示未知
    public boolean isLargeAmount = false;  // 是否大额交易
    public boolean isCashTransaction = false; // 是否现金交易
    public String cashType;                // 现金类型（存款/取款/未知）
    public boolean isAnomaly = false;      // 是否异常交易
    public String anomalyType;             // 异常类型

    // 动态字段（用于存储不确定的额外信息）
    public Map<String, String> extraFields = new HashMap<>();

    // ==================== 快速字段（DataPreprocessingPipeline.toTransactions 时预计算，
    // 供 FundFlowAnalyzer.buildTransactionMapFromRecords 等高频分析器直接消费，省掉每行重复 trim/正则） ====================
    /** name 已 trim + 去空格/全角空格/零宽字符，Transaction 索引 key */
    public String nameClean;
    /** counterparty 已 trim + 去空格，FundFlowAnalyzer 追踪下一跳用 */
    public String counterpartyClean;
    /** debitCredit 已 trim，收支判断用 */
    public String debitCreditClean;
    /** summary 已 trim，交易描述用 */
    public String summaryClean;
    /** account 已 normalizeAccount（去空白），账号索引 key */
    public String accountClean;
    /** counterpartyAccount 已 normalizeAccount，追踪找对手账号用 */
    public String counterpartyAccountClean;
    /** card 已 normalizeAccount，卡号索引 key */
    public String cardClean;
    /** ownAccount 已 normalizeAccount，本方账号索引 key（存款按账户归并时用） */
    public String ownAccountClean;
    /** accountBank 已 trim */
    public String accountBankClean;
    /** counterpartyBank 已 trim */
    public String counterpartyBankClean;
    /** amount.abs() 预计算，金额统计用 */
    public BigDecimal amountAbs;

    // ==================== 构造函数 ====================
    
    public TransactionRecord() {
    }
    
    /**
     * 从原始行数据创建交易记录
     * @param row 原始行数据
     */
    public TransactionRecord(String[] row) {
        this.originalRow = java.util.Arrays.asList(row);
    }
    
    // ==================== Builder模式 ====================
    
    /**
     * 查询/导出文件里的缺失值常写作 \N，统一归一成空字符串，
     * 让对手方为空时走「空对手方」路径（现金存取、商户补全、工资文本识别）。
     */
    static String blankNullPlaceholder(String value) {
        if (value == null) return null;
        return "\\N".equals(value.trim()) ? "" : value;
    }

    public static Builder builder() {
        return new Builder();
    }
    
    public static class Builder {
        private final TransactionRecord record = new TransactionRecord();
        
        public Builder name(String name) {
            record.name = blankNullPlaceholder(name);
            return this;
        }
        
        public Builder counterparty(String counterparty) {
            record.counterparty = blankNullPlaceholder(counterparty);
            return this;
        }
        
        public Builder amount(BigDecimal amount) {
            record.amount = amount;
            return this;
        }
        
        public Builder debitCredit(String debitCredit) {
            record.debitCredit = debitCredit;
            return this;
        }
        
        public Builder time(LocalDateTime time) {
            record.time = time;
            return this;
        }
        
        public Builder tradeType(String tradeType) {
            record.tradeType = tradeType;
            return this;
        }
        
        public Builder bank(String bank) {
            record.bank = bank;
            return this;
        }
        
        public Builder accountNumber(String accountNumber) {
            record.accountNumber = accountNumber;
            return this;
        }
        
        public Builder tradeBranch(String tradeBranch) {
            record.tradeBranch = tradeBranch;
            return this;
        }

        public Builder teller(String teller) {
            record.teller = teller;
            return this;
        }

        public Builder summary(String summary) {
            record.summary = summary;
            return this;
        }

        public Builder remark(String remark) {
            record.remark = remark;
            return this;
        }

        public Builder merchant(String merchant) {
            record.merchant = merchant;
            return this;
        }

        public Builder cashFlag(String cashFlag) {
            record.cashFlag = cashFlag;
            return this;
        }

        public Builder account(String account) {
            record.account = normalizeAccount(account);
            return this;
        }

        public Builder counterpartyAccount(String counterpartyAccount) {
            record.counterpartyAccount = normalizeAccount(counterpartyAccount);
            return this;
        }

        public Builder accountBank(String accountBank) {
            record.accountBank = accountBank;
            return this;
        }

        public Builder counterpartyBank(String counterpartyBank) {
            record.counterpartyBank = counterpartyBank;
            return this;
        }

        public Builder card(String card) {
            record.card = normalizeAccount(card);
            return this;
        }

        public Builder ownAccount(String ownAccount) {
            record.ownAccount = normalizeAccount(ownAccount);
            return this;
        }

        public Builder balance(BigDecimal balance) {
            record.balance = balance;
            return this;
        }

        public Builder previousAccounts(String previousAccounts) {
            record.previousAccounts = splitPreviousAccounts(previousAccounts);
            return this;
        }
        
        public Builder originalRow(String[] row) {
            record.originalRow = row != null ? java.util.Arrays.asList(row) : null;
            return this;
        }

        /** 直接引用原始行列表（不拷贝，节省大数据量内存） */
        public Builder originalRow(List<String> row) {
            record.originalRow = row;
            return this;
        }
        
        public Builder recordId(String recordId) {
            record.recordId = recordId;
            return this;
        }

        public Builder sourceRowIndex(int sourceRowIndex) {
            record.sourceRowIndex = sourceRowIndex;
            return this;
        }
        
        public Builder isLargeAmount(boolean isLargeAmount) {
            record.isLargeAmount = isLargeAmount;
            return this;
        }
        
        public Builder isCashTransaction(boolean isCashTransaction) {
            record.isCashTransaction = isCashTransaction;
            return this;
        }
        
        public Builder cashType(String cashType) {
            record.cashType = cashType;
            return this;
        }
        
        public Builder isAnomaly(boolean isAnomaly) {
            record.isAnomaly = isAnomaly;
            return this;
        }
        
        public Builder anomalyType(String anomalyType) {
            record.anomalyType = anomalyType;
            return this;
        }
        
        public TransactionRecord build() {
            return record;
        }
    }
    
    // ==================== 静态工厂方法 ====================
    
    /**
     * 创建大额交易记录
     */
    public static TransactionRecord createLargeAmountRecord(String[] row, String name, 
                                                           BigDecimal amount, LocalDateTime time) {
        return TransactionRecord.builder()
                .originalRow(row)
                .name(name)
                .amount(amount)
                .time(time)
                .isLargeAmount(true)
                .build();
    }
    
    /**
     * 创建现金交易记录
     */
    public static TransactionRecord createCashTransactionRecord(String[] row, String name,
                                                               BigDecimal amount, 
                                                               String cashType, 
                                                               LocalDateTime time) {
        return TransactionRecord.builder()
                .originalRow(row)
                .name(name)
                .amount(amount)
                .cashType(cashType)
                .time(time)
                .isCashTransaction(true)
                .build();
    }
    
    // ==================== 业务方法 ====================
    
    /**
     * 判断是否为收入（贷方）
     */
    public boolean isIncome() {
        if (debitCredit == null) return false;
        return debitCredit.contains("进");
    }
    
    /**
     * 判断是否为支出（借方）
     */
    public boolean isExpense() {
        if (debitCredit == null) return false;
        return debitCredit.contains("出");
    }
    
    /**
     * 获取金额的绝对值
     */
    public BigDecimal getAbsoluteAmount() {
        return amount != null ? amount.abs() : BigDecimal.ZERO;
    }
    
    /**
     * 获取格式化的金额字符串
     */
    public String getFormattedAmount() {
        return amount != null ? amount.toPlainString() : "0";
    }
    
    /**
     * 获取格式化的时间字符串
     */
    public String getFormattedTime() {
        if (time == null) return "";
        return time.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
    }
    
    /**
     * 添加额外字段
     */
    public void addExtraField(String key, String value) {
        extraFields.put(key, value);
    }
    
    /**
     * 获取额外字段
     */
    public String getExtraField(String key) {
        return extraFields.get(key);
    }
    
    /**
     * 转换为行数据（用于导出）
     */
    public String[] toRowArray() {
        if (originalRow != null) {
            return originalRow.toArray(new String[0]);
        }
        // 如果没有原始行数据，构建一个基本的行数据
        return new String[]{
            name != null ? name : "",
            counterparty != null ? counterparty : "",
            getFormattedAmount(),
            debitCredit != null ? debitCredit : "",
            getFormattedTime(),
            tradeType != null ? tradeType : ""
        };
    }
    
    // ==================== Getters and Setters ====================
    
    public String getName() {
        return name;
    }
    
    public void setName(String name) {
        this.name = name;
    }
    
    public String getCounterparty() {
        return counterparty;
    }
    
    public void setCounterparty(String counterparty) {
        this.counterparty = counterparty;
    }
    
    public BigDecimal getAmount() {
        return amount;
    }
    
    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }
    
    public String getDebitCredit() {
        return debitCredit;
    }
    
    public void setDebitCredit(String debitCredit) {
        this.debitCredit = debitCredit;
    }
    
    public LocalDateTime getTime() {
        return time;
    }
    
    public void setTime(LocalDateTime time) {
        this.time = time;
    }
    
    public String getTradeType() {
        return tradeType;
    }
    
    public void setTradeType(String tradeType) {
        this.tradeType = tradeType;
    }
    
    public String getBank() {
        return bank;
    }
    
    public void setBank(String bank) {
        this.bank = bank;
    }
    
    public String getAccountNumber() {
        return accountNumber;
    }
    
    public void setAccountNumber(String accountNumber) {
        this.accountNumber = accountNumber;
    }
    
    public String getTradeBranch() {
        return tradeBranch;
    }
    
    public void setTradeBranch(String tradeBranch) {
        this.tradeBranch = tradeBranch;
    }

    public String getTeller() { return teller; }
    public void setTeller(String teller) { this.teller = teller; }

    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }

    public String getRemark() { return remark; }
    public void setRemark(String remark) { this.remark = remark; }

    public String getCashFlag() { return cashFlag; }
    public void setCashFlag(String cashFlag) { this.cashFlag = cashFlag; }

    public String getAccount() { return account; }
    public void setAccount(String account) { this.account = normalizeAccount(account); }

    public String getCounterpartyAccount() { return counterpartyAccount; }
    public void setCounterpartyAccount(String counterpartyAccount) { this.counterpartyAccount = normalizeAccount(counterpartyAccount); }

    public String getAccountBank() { return accountBank; }
    public void setAccountBank(String accountBank) { this.accountBank = accountBank; }

    public String getCounterpartyBank() { return counterpartyBank; }
    public void setCounterpartyBank(String counterpartyBank) { this.counterpartyBank = counterpartyBank; }

    public String getCard() { return card; }
    public String getOwnAccount() { return ownAccount; }
    public void setCard(String card) { this.card = normalizeAccount(card); }

    public BigDecimal getBalance() { return balance; }
    public void setBalance(BigDecimal balance) { this.balance = balance; }

    public List<String> getPreviousAccounts() { return previousAccounts; }
    public void setPreviousAccounts(List<String> previousAccounts) { this.previousAccounts = previousAccounts; }

    /** 标准化账号：去所有空白，空串转 null */
    private static String normalizeAccount(String raw) {
        if (raw == null) return null;
        String s = WS_PATTERN.matcher(raw).replaceAll("");
        return s.isEmpty() ? null : s;
    }

    /** 拆分曾用账号（逗号/分号分隔），返回不可变列表 */
    protected static List<String> splitPreviousAccounts(String raw) {
        if (raw == null || raw.trim().isEmpty()) return Collections.emptyList();
        String[] parts = raw.split("[,，;；]");
        java.util.List<String> result = new java.util.ArrayList<>(parts.length);
        for (String p : parts) {
            String s = WS_PATTERN.matcher(p).replaceAll("");
            if (!s.isEmpty()) result.add(s);
        }
        return Collections.unmodifiableList(result);
    }
    
    public List<String> getOriginalRow() {
        return originalRow;
    }

    public void setOriginalRow(List<String> originalRow) {
        this.originalRow = originalRow;
    }

    /** 以数组形式获取原始行（仅在确实需要数组时使用） */
    public String[] getOriginalRowArray() {
        return originalRow != null ? originalRow.toArray(new String[0]) : null;
    }
    
    public String getRecordId() {
        return recordId;
    }

    public void setRecordId(String recordId) {
        this.recordId = recordId;
    }

    public int getSourceRowIndex() {
        return sourceRowIndex;
    }

    public void setSourceRowIndex(int sourceRowIndex) {
        this.sourceRowIndex = sourceRowIndex;
    }
    
    public boolean isLargeAmount() {
        return isLargeAmount;
    }
    
    public void setLargeAmount(boolean largeAmount) {
        isLargeAmount = largeAmount;
    }
    
    public boolean isCashTransaction() {
        return isCashTransaction;
    }
    
    public void setCashTransaction(boolean cashTransaction) {
        isCashTransaction = cashTransaction;
    }
    
    public String getCashType() {
        return cashType;
    }
    
    public void setCashType(String cashType) {
        this.cashType = cashType;
    }
    
    public boolean isAnomaly() {
        return isAnomaly;
    }
    
    public void setAnomaly(boolean anomaly) {
        isAnomaly = anomaly;
    }
    
    public String getAnomalyType() {
        return anomalyType;
    }
    
    public void setAnomalyType(String anomalyType) {
        this.anomalyType = anomalyType;
    }
    
    public Map<String, String> getExtraFields() {
        return extraFields;
    }
    
    public void setExtraFields(Map<String, String> extraFields) {
        this.extraFields = extraFields;
    }
    
    // ==================== Object方法重写 ====================
    
    @Override
    public String toString() {
        return "TransactionRecord{" +
                "name='" + name + '\'' +
                ", counterparty='" + counterparty + '\'' +
                ", amount=" + amount +
                ", time=" + time +
                ", tradeType='" + tradeType + '\'' +
                '}';
    }
    
    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        
        TransactionRecord that = (TransactionRecord) o;
        
        // 按业务字段判等：recordId 全工程从未赋值，不能作为判等依据
        return Objects.equals(account, that.account)
                && Objects.equals(time, that.time)
                && amountEquals(amount, that.amount)
                && Objects.equals(counterpartyAccount, that.counterpartyAccount)
                && Objects.equals(summary, that.summary);
    }
    
    @Override
    public int hashCode() {
        return Objects.hash(account, time, amountText(amount), counterpartyAccount, summary);
    }

    /** 金额判等：null 安全，按数值比较（忽略 scale 差异） */
    private static boolean amountEquals(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : (b != null && a.compareTo(b) == 0);
    }

    /** 金额哈希：与 amountEquals 口径一致（忽略 scale 差异） */
    private static String amountText(BigDecimal a) {
        return a == null ? null : a.stripTrailingZeros().toPlainString();
    }
}