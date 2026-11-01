package com.bankflow.config;

import com.bankflow.util.ColumnIndexFinder;

import java.util.Arrays;
import java.util.List;

/**
 * 列名配置管理类
 * 支持多种常见的列名变体，提高数据解析的灵活性
 */
public class ColumnNameConfig {
    
    // 名称列的可能列名（优先级从高到低）
    private static final List<String> NAME_COLUMNS = Arrays.asList(
            "名称",
            "姓名",
            "开户名",
            "账户名称",
            "客户名称",
            "持卡人姓名",
            "账户名",
            "户名",
            "客户姓名",
            "开户人",
            "持卡人"
    );

    // 交易对方名称列的可能列名（优先级从高到低）
    private static final List<String> COUNTERPARTY_COLUMNS = Arrays.asList(
            "交易对方名称",
            "对方名称",
            "交易对方",
            "对手方名称",
            "对方户名",
            "收款方名称",
            "付款方名称",
            "交易对手名称",
            "对方账户名称",
            "对方账号户名",
            "对方",
            "收款人",
            "付款人"
    );

    // 金额列的可能列名（优先级从高到低）
    private static final List<String> AMOUNT_COLUMNS = Arrays.asList(
            "交易金额",
            "发生金额",
            "收付金额",
            "金额",
            "发生额",
            "交易额",
            "金额(元)",
            "交易金额(元)",
            "支取金额",
            "存入金额",
            "贷方发生额",
            "借方发生额",
            "收入金额",
            "支出金额",
            "余额变动金额"
    );

    // 借贷标志列的可能列名（优先级从高到低）
    private static final List<String> DEBIT_CREDIT_COLUMNS = Arrays.asList(
            "借贷",
            "借贷标志",
            "收支类型",
            "收/付",
            "收付标志",
            "方向",
            "借贷方向",
            "收支方向",
            "交易方向",
            "收支"
    );

    // 时间列的可能列名（优先级从高到低）
    private static final List<String> TIME_COLUMNS = Arrays.asList(
            "交易时间",
            "发生时间",
            "记账日期",
            "交易日期",
            "时间",
            "日期",
            "记账时间",
            "交易日期时间",
            "日期时间",
            "业务日期",
            "入账时间",
            "入账日期"
    );

    // 卡号/账号列的可能列名（优先级从高到低）
    private static final List<String> ACCOUNT_COLUMNS = Arrays.asList(
            "本方账号",
            "本方卡号",
            "查询卡号",
            "卡号",
            "账号",
            "客户账号",
            "用户账号",
            "账户账号",
            "银行卡号",
            "账号/卡号",
            "交易账号",
            "本方账户",
            "账户号码"
    );

    // 交易类型列的可能列名（优先级从高到低）
    // 注意：不包含"类型"等过于通用的短词，避免误匹配"证件类型"等列
    private static final List<String> TRADE_TYPE_COLUMNS = Arrays.asList(
            "交易类型",
            "业务类型",
            "交易名称",
            "业务种类",
            "交易种类",
            "摘要",
            "交易摘要",
            "备注",
            "交易备注"
    );

    // 交易网点列的可能列名（优先级从高到低）
    private static final List<String> TRADE_BRANCH_COLUMNS = Arrays.asList(
            "交易网点",
            "网点名称",
            "开户行",
            "开户网点",
            "交易行",
            "交易机构",
            "网点",
            "交易场所",
            "开户行名称",
            "机构名称"
    );
    
    /**
     * 查找名称列索引
     */
    public static int findNameColumnIndex(List<String> headers) {
        return findColumnIndex(headers, NAME_COLUMNS);
    }
    
    /**
     * 查找交易对方名称列索引
     */
    public static int findCounterpartyColumnIndex(List<String> headers) {
        return findColumnIndex(headers, COUNTERPARTY_COLUMNS);
    }
    
    /**
     * 查找金额列索引
     */
    public static int findAmountColumnIndex(List<String> headers) {
        return findColumnIndex(headers, AMOUNT_COLUMNS);
    }
    
    /**
     * 查找借贷标志列索引
     */
    public static int findDebitCreditColumnIndex(List<String> headers) {
        return findColumnIndex(headers, DEBIT_CREDIT_COLUMNS);
    }
    
    /**
     * 查找时间列索引
     */
    public static int findTimeColumnIndex(List<String> headers) {
        return findColumnIndex(headers, TIME_COLUMNS);
    }
    
    /**
     * 查找卡号/账号列索引
     */
    public static int findAccountColumnIndex(List<String> headers) {
        return findColumnIndex(headers, ACCOUNT_COLUMNS);
    }
    
    /**
     * 查找交易类型列索引
     */
    public static int findTradeTypeColumnIndex(List<String> headers) {
        return findColumnIndex(headers, TRADE_TYPE_COLUMNS);
    }
    
    /**
     * 查找交易网点列索引
     */
    public static int findTradeBranchColumnIndex(List<String> headers) {
        return findColumnIndex(headers, TRADE_BRANCH_COLUMNS);
    }
    
    /**
     * 获取卡号/账号列的可能列名列表
     */
    public static List<String> getAccountColumns() {
        return ACCOUNT_COLUMNS;
    }
    
    /**
     * 根据优先级列表查找列索引（委托给 ColumnIndexFinder，匹配逻辑统一由 HeaderMatcher 处理）
     */
    private static int findColumnIndex(List<String> headers, List<String> possibleNames) {
        return ColumnIndexFinder.findColumnIndex(headers, possibleNames.toArray(new String[0]));
    }
    
    /**
     * 获取名称列的可能列名列表
     */
    public static List<String> getNameColumns() {
        return NAME_COLUMNS;
    }
    
    /**
     * 获取交易对方名称列的可能列名列表
     */
    public static List<String> getCounterpartyColumns() {
        return COUNTERPARTY_COLUMNS;
    }
    
    /**
     * 获取金额列的可能列名列表
     */
    public static List<String> getAmountColumns() {
        return AMOUNT_COLUMNS;
    }
    
    /**
     * 获取借贷标志列的可能列名列表
     */
    public static List<String> getDebitCreditColumns() {
        return DEBIT_CREDIT_COLUMNS;
    }
    
    /**
     * 获取时间列的可能列名列表
     */
    public static List<String> getTimeColumns() {
        return TIME_COLUMNS;
    }

    /**
     * 根据标准表头名获取对应的列名变体列表（用于模糊匹配）
     * @param targetHeader 标准表头名（如"交易金额"、"交易时间"等）
     * @return 变体列表，无匹配返回null
     */
    public static List<String> getVariantsForColumn(String targetHeader) {
        if (targetHeader == null || targetHeader.isEmpty()) return null;
        // 按优先级依次检查各类列
        if (containsVariant(targetHeader, NAME_COLUMNS)) return NAME_COLUMNS;
        if (containsVariant(targetHeader, COUNTERPARTY_COLUMNS)) return COUNTERPARTY_COLUMNS;
        if (containsVariant(targetHeader, AMOUNT_COLUMNS)) return AMOUNT_COLUMNS;
        if (containsVariant(targetHeader, TIME_COLUMNS)) return TIME_COLUMNS;
        if (containsVariant(targetHeader, DEBIT_CREDIT_COLUMNS)) return DEBIT_CREDIT_COLUMNS;
        if (containsVariant(targetHeader, ACCOUNT_COLUMNS)) return ACCOUNT_COLUMNS;
        if (containsVariant(targetHeader, TRADE_TYPE_COLUMNS)) return TRADE_TYPE_COLUMNS;
        if (containsVariant(targetHeader, TRADE_BRANCH_COLUMNS)) return TRADE_BRANCH_COLUMNS;
        return null;
    }

    /**
     * 检查标准表头是否匹配某个变体列表（精确匹配或包含匹配）
     */
    private static boolean containsVariant(String targetHeader, List<String> variants) {
        for (String v : variants) {
            if (targetHeader.equals(v) || targetHeader.contains(v)) return true;
        }
        return false;
    }
}