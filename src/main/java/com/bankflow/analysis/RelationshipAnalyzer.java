package com.bankflow.analysis;

import com.bankflow.model.TransactionRecord;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.config.ConfigUtils;
import com.bankflow.util.DataParser;
import com.bankflow.util.ColumnIndices;
import com.bankflow.util.SalaryDetector;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 关联人识别分析器
 * 用于识别与目标人员有资金往来的关联人及关系网络
 */
public class RelationshipAnalyzer implements Analyzer {
    
    private static final BankFlowLogger logger = BankFlowLogger.getLogger(RelationshipAnalyzer.class);
    
    // ======== 姓名归一 ========
    /** 姓名归一键：去半角空白、全角空格、零宽字符 */
    private static final Pattern NAME_SPACE_PATTERN =
            Pattern.compile("[\\s\\u3000\\u200B\\u200C\\u200D\\uFEFF]");

    // ======== 交易笔数阈值 ========
    private static final int HIGH_FREQUENCY_THRESHOLD = 100;       // 高频交易笔数阈值
    private static final int FREQUENT_TRANSACTION_THRESHOLD = 50;  // 频繁交易笔数阈值
    private static final int TIME_CONCENTRATED_THRESHOLD = 20;     // 时间集中交易笔数阈值

    // ======== 比例/时间阈值 ========
    private static final int TIME_CONCENTRATION_DAYS = 30;          // 时间集中窗口（天）

    // ======== 亲密关系特殊金额 ========
    // 基础特殊金额（会自动匹配 x1, x10, x100, x1000 倍）
    private static final int[] INTIMATE_AMOUNT_BASE = {520, 521, 1314, 999, 2099, 2013, 9999, 10001};
    
    // 前缀匹配金额（金额以此数字开头且不超过上限即命中，如5201、52001等）
    private static final int[] INTIMATE_PREFIX_BASE = {520, 521, 1314};
    private static final BigDecimal PREFIX_UPPER_LIMIT = new BigDecimal("1000000"); // 上限100万
    
    // 亲密关系备注关键词（不含数字，数字由金额检测逻辑处理，避免误命中交易流水号）
    private static final String[] INTIMATE_REMARK_KEYWORDS = {
        "亲爱的", "老婆", "老公", "宝贝", "宝贝儿", " Darling",
        "love", "情人", "小三", "小四", "蜜", "甜",
        "一生一世", "我爱你"
    };

    // 列索引
    private int nameIndex = -1;
    private int counterpartyIndex = -1;
    private int amountIndex = -1;
    private int debitCreditIndex = -1;
    private int timeIndex = -1;
    private int remarkIndex = -1;  // 备注列
    private int tradeSummaryIndex = -1;  // 交易摘要列
    private int merchantIndex = -1;  // 商户名称列（空对手方时用于补全真实消费对手方）

    @Override
    public void clear() {
        nameIndex = -1;
        counterpartyIndex = -1;
        amountIndex = -1;
        debitCreditIndex = -1;
        timeIndex = -1;
        remarkIndex = -1;
        tradeSummaryIndex = -1;
        merchantIndex = -1;
    }
    
    /**
     * 初始化分析器
     */
    public void init(List<String> header) {
        ColumnIndices cols = ColumnIndices.fromHeader(header);
        this.nameIndex = cols.nameIndex;
        this.counterpartyIndex = cols.counterpartyNameIndex;
        this.amountIndex = cols.amountIndex;
        this.debitCreditIndex = cols.debitCreditIndex;
        this.timeIndex = cols.timeIndex;
        this.remarkIndex = cols.remarkIndex;
        this.tradeSummaryIndex = cols.tradeSummaryIndex;
        this.merchantIndex = cols.merchantIndex;
        
        logger.info("关联人分析器初始化完成");
        logger.debug("列索引: name=" + nameIndex + ", counterparty=" + counterpartyIndex + 
                    ", amount=" + amountIndex + ", debitCredit=" + debitCreditIndex);
    }
    
    /**
     * 识别关联人网络
     * @param data 交易数据（不含表头）
     * @param targetName 目标人员名称
     * @return 关联人列表
     */
    public List<Relationship> identifyRelationships(List<List<String>> data, String targetName) {
        Map<String, RelationshipInfo> relationshipMap = new HashMap<>();
        
        for (List<String> row : data) {
            try {
                String name = getValue(row, nameIndex);
                String counterparty = getValue(row, counterpartyIndex);
                String amountStr = getValue(row, amountIndex).replace(",", "").replace("元", "");
                String debitCredit = getValue(row, debitCreditIndex);
                String timeStr = getValue(row, timeIndex);
                String remark = remarkIndex >= 0 ? getValue(row, remarkIndex) : "";
                String tradeSummary = tradeSummaryIndex >= 0 ? getValue(row, tradeSummaryIndex) : "";
                String merchant = merchantIndex >= 0 ? getValue(row, merchantIndex) : "";

                // 关联对手方解析（空对手方/信用卡还款兜底/自身划转跳过）统一走同一规则
                String relatedParty = resolveRelatedParty(name, counterparty, debitCredit,
                        tradeSummary, remark, merchant, targetName);
                if (relatedParty == null) continue;

                // 安全解析金额
                BigDecimal amount = parseAmount(amountStr);
                if (amount == null) {
                    continue;
                }

                LocalDateTime time = parseTime(timeStr);

                RelationshipInfo info = relationshipMap.computeIfAbsent(relatedParty,
                    k -> new RelationshipInfo(k));

                info.addTransaction(amount, debitCredit, time, remark);
            } catch (Exception e) {
                logger.debug("交易解析失败: " + e.getMessage());
            }
        }
        
        // 计算统计数据
        int totalCount = 0;
        BigDecimal totalAmount = BigDecimal.ZERO;
        for (RelationshipInfo info : relationshipMap.values()) {
            totalCount += info.transactionCount;
            totalAmount = totalAmount.add(info.totalAmount);
        }
        
        // 转换为关系列表并排序
        List<Relationship> relationships = relationshipMap.values().stream()
            .map(this::convertToRelationship)
            .sorted((a, b) -> b.getTotalAmount().compareTo(a.getTotalAmount()))
            .collect(Collectors.toList());
        
        logger.info("关联人识别完成，发现 " + relationships.size() + " 个关联人");
        return relationships;
    }
    
    /**
     * 从强类型交易记录识别关联人（与 identifyRelationships 等价，避免逐行字符串解析）。
     * 输入为已按目标人员过滤的记录列表（不含表头）。
     */
    public List<Relationship> identifyRelationshipsFromRecords(List<TransactionRecord> records, String targetName) {
        Map<String, RelationshipInfo> relationshipMap = new HashMap<>();

        for (TransactionRecord r : records) {
            try {
                if (r == null) continue;
                String name = r.name != null ? r.name.trim() : "";
                String counterparty = r.counterparty != null ? r.counterparty.trim() : "";
                String debitCredit = r.debitCredit != null ? r.debitCredit.trim() : "";
                String remark = r.remark != null ? r.remark.trim() : "";
                String tradeSummary = r.summary != null ? r.summary.trim() : "";

                // 关联对手方解析（空对手方/信用卡还款/商户补全/自身划转跳过）统一走同一规则
                String relatedParty = resolveRelatedParty(name, counterparty, debitCredit,
                        tradeSummary, remark, r.merchant, targetName);
                if (relatedParty == null) continue;

                BigDecimal amount = r.amount;
                if (amount == null) {
                    continue;
                }

                RelationshipInfo info = relationshipMap.computeIfAbsent(relatedParty,
                    k -> new RelationshipInfo(k));

                info.addTransaction(amount, debitCredit, r.time, remark);
            } catch (Exception e) {
                logger.debug("交易记录处理失败: " + e.getMessage());
            }
        }

        // 转换为关系列表并排序
        List<Relationship> relationships = relationshipMap.values().stream()
            .map(this::convertToRelationship)
            .sorted((a, b) -> b.getTotalAmount().compareTo(a.getTotalAmount()))
            .collect(Collectors.toList());

        logger.info("关联人识别完成（records 路径），发现 " + relationships.size() + " 个关联人");
        return relationships;
    }

    /**
     * 构建关联网络
     * @param data 交易数据（不含表头）
     * @return 关联网络
     */
    public RelationshipNetwork buildRelationshipNetwork(List<List<String>> data) {
        RelationshipNetwork network = new RelationshipNetwork();
        
        for (List<String> row : data) {
            try {
                String name = getValue(row, nameIndex);
                String counterparty = getValue(row, counterpartyIndex);
                String amountStr = getValue(row, amountIndex).replace(",", "").replace("元", "");
                
                BigDecimal amount = new BigDecimal(amountStr);
                
                // 添加节点
                network.addNode(name);
                network.addNode(counterparty);
                
                // 添加边
                network.addEdge(name, counterparty, amount);
                
            } catch (Exception e) {
                logger.debug("交易解析失败: " + e.getMessage());
            }
        }
        
        logger.info("关联网络构建完成，共 " + network.getNodeCount() + " 个节点，" + network.getEdgeCount() + " 条边");
        return network;
    }
    
    /**
     * 识别共同账户
     * @param data 交易数据（不含表头）
     * @param threshold 交易次数阈值
     * @return 共同账户列表
     */
    public List<SharedAccount> identifySharedAccounts(List<List<String>> data, int threshold) {
        Map<String, Set<String>> accountUsers = new HashMap<>();
        
        for (List<String> row : data) {
            try {
                String name = getValue(row, nameIndex);
                String counterparty = getValue(row, counterpartyIndex);
                
                // 双向记录：A与B交易，说明双方都使用了相关账户
                accountUsers.computeIfAbsent(name, k -> new HashSet<>()).add(counterparty);
                accountUsers.computeIfAbsent(counterparty, k -> new HashSet<>()).add(name);
                
            } catch (Exception e) {
                logger.debug("交易解析失败: " + e.getMessage());
            }
        }
        
        // 找出与多人有频繁交易的账户（潜在共同账户）
        List<SharedAccount> sharedAccounts = new ArrayList<>();
        for (Map.Entry<String, Set<String>> entry : accountUsers.entrySet()) {
            Set<String> contacts = entry.getValue();
            if (contacts.size() >= threshold) {
                SharedAccount account = new SharedAccount(entry.getKey(), new ArrayList<>(contacts));
                sharedAccounts.add(account);
            }
        }
        
        sharedAccounts.sort((a, b) -> Integer.compare(b.getContactCount(), a.getContactCount()));
        
        logger.info("共同账户识别完成，发现 " + sharedAccounts.size() + " 个共同账户");
        return sharedAccounts;
    }
    private Relationship convertToRelationship(RelationshipInfo info) {
        Relationship relationship = new Relationship();
        relationship.setName(info.name);
        relationship.setTotalAmount(info.totalAmount);
        relationship.setTransactionCount(info.transactionCount);
        relationship.setIncomeAmount(info.incomeAmount);
        relationship.setExpenseAmount(info.expenseAmount);
        relationship.setFirstTransactionTime(info.firstTime);
        relationship.setLastTransactionTime(info.lastTime);
        
        // 计算轧差
        BigDecimal netFlow = info.incomeAmount.subtract(info.expenseAmount);
        relationship.setNetFlow(netFlow);
        
        // 判断资金流向
        if (netFlow.compareTo(BigDecimal.ZERO) > 0) {
            relationship.setFlowDirection("净流入");
        } else if (netFlow.compareTo(BigDecimal.ZERO) < 0) {
            relationship.setFlowDirection("净流出");
        } else {
            relationship.setFlowDirection("平衡");
        }
        
        // 判断关系类型
        relationship.setRelationshipType(determineRelationshipType(info.name, info));
        
        // 判断核心类型
        relationship.setCoreType(determineCoreType(info));
        
        // 评估可疑度（传入关系类型，公职关系不视为可疑）
        relationship.setSuspicionLevel(evaluateSuspicionLevel(info, relationship.getRelationshipType()));
        
        // 亲密关系检测数据
        relationship.setIntimateTransactionCount(info.intimateTransactionCount);
        relationship.setIntimateAmounts(new ArrayList<>(info.intimateAmounts));
        relationship.setIntimateRemarks(new ArrayList<>(info.intimateRemarks));
        relationship.setIntimateTransactionDetails(new ArrayList<>(info.intimateTransactionDetails));
        
        return relationship;
    }
    
    /**
     * 判断关系类型
     */
    private String determineRelationshipType(String name, RelationshipInfo info) {
        // 0. 贷款还款（基于对手方名称关键词判断，保留真实机构名称以区分信用卡/房贷/消费贷）
        if (name.contains("信用卡") || name.contains("贷记卡") ||
            name.contains("贷款") || name.contains("借呗") ||
            name.contains("花呗") || name.contains("白条") ||
            name.contains("房贷") || name.contains("按揭") ||
            name.contains("小额贷款") || name.contains("网贷") ||
            name.contains("信用卡还款")) {
            return TransactionCategoryAnalyzer.SUB_LOAN;
        }

        // 1. 检查是否为第三方支付通道（不是真实关联人）
        if (isPaymentPlatform(name)) {
            return "第三方支付";
        }

        // 2. 检查是否为工资收入
        // 2a. 普通薪资：委托给 SalaryDetector 统一判定（需要行为特征：≥6笔、月度规律）
        if (isSuspectedSalary(name, info)) {
            return TransactionCategoryAnalyzer.SUB_SALARY;
        }
        // 2b. 公积金相关：直接文本匹配（公积金是工资的组成部分，不需要行为特征）
        // 词表与分类空对手方分支共用 SalaryDetector.matchSalaryText，不再另抄一份常量；
        // 仍不委托 isSuspectedSalary，因为公积金交易可能只有1-2笔，过不了行为判定。
        if (SalaryDetector.matchSalaryText(name)) {
            return TransactionCategoryAnalyzer.SUB_SALARY;
        }

        // 3. 检查是否为金融理财（保险 → 家庭保险；证券/基金 → 证券基金；其余 → 信托理财）
        if (name.contains("保险") || name.contains("养老") || name.contains("人寿") ||
            name.contains("财险") || name.contains("寿险")) {
            return TransactionCategoryAnalyzer.SUB_INSURANCE;
        }
        if (name.contains("证券") || name.contains("基金") || name.contains("股票") ||
            name.contains("债券") || name.contains("期货") || name.contains("外汇") ||
            name.contains("资管") || name.contains("申购") || name.contains("赎回") ||
            name.contains("定投") || name.contains("开放式") || name.contains("封闭式") ||
            name.contains("净值")) {
            return TransactionCategoryAnalyzer.SUB_SECURITIES;
        }
        if (name.contains("理财") || name.contains("投资") || name.contains("信托") ||
            name.contains("乾元") || name.contains("日鑫") || name.contains("月溢") ||
            name.contains("天添") || name.contains("天溢") || name.contains("利得") ||
            name.contains("增利") || name.contains("稳利")) {
            return TransactionCategoryAnalyzer.SUB_FINANCE;
        }

        // 4. 检查是否为生活缴费
        if (name.contains("电力") || name.contains("燃气") || name.contains("水务") ||
            name.contains("电信") || name.contains("中国移动") || name.contains("中国联通") ||
            name.contains("中国电信") || name.contains("物业") || name.contains("供暖") || 
            name.contains("中国邮政")) {
            return "生活缴费";
        }
        
        // 5. 检查是否为医疗教育（优化：学校类关键词需出现在末尾或后接机构后缀）
        if (name.contains("医院") || name.contains("医疗") || name.contains("药店") ||
            name.contains("学校") || name.contains("教育") || name.contains("培训")) {
            return "医疗教育";
        }
        // 大学/中学/小学需要更精确匹配：出现在末尾或后接学院/分校等后缀
        if (isEducationInstitution(name)) {
            return "医疗教育";
        }
        
        // 6. 检查是否为日常消费（大幅扩展关键词范围，覆盖更多消费场景）
        if (name.contains("餐饮") || name.contains("美食") || name.contains("购物") ||
            name.contains("商场") || name.contains("便利店") || name.contains("影院") ||
            name.contains("娱乐") || name.contains("滴滴") || name.contains("美团") ||
            name.contains("饿了么") || name.contains("超市") || name.contains("商店") ||
            name.contains("商行") || name.contains("餐厅") || name.contains("饭店") ||
            name.contains("酒店") || name.contains("宾馆") || name.contains("酒家") ||
            name.contains("服饰") || name.contains("服装") || name.contains("鞋帽") ||
            name.contains("生鲜") || name.contains("食品") || name.contains("饮料") ||
            name.contains("水果") || name.contains("蔬菜") || name.contains("农产品") ||
            name.contains("电子商务") || name.contains("电商") || name.contains("网购") ||
            name.contains("专卖") || name.contains("母婴") || name.contains("宠物") ||
            name.contains("鲜花") || name.contains("礼品") || name.contains("珠宝") ||
            name.contains("化妆品") || name.contains("美容") || name.contains("健身") ||
            name.contains("旅游") || name.contains("票务") || name.contains("出行") ||
            name.contains("快递") || name.contains("物流") || name.contains("搬家") ||
            name.contains("装修") || name.contains("家具") || name.contains("家电") ||
            name.contains("数码") || name.contains("通讯") ||
            name.contains("汽车") || name.contains("加油") || name.contains("停车") ||
            name.contains("租赁") || name.contains("中介") || name.contains("咨询") ||
            name.contains("家政") || name.contains("维修") || name.contains("清洗")) {
            return "日常消费";
        }
        
        // 7. 家庭往来 → 不在这里判断！由多源数据融合机制自动标记
        
        return TransactionCategoryAnalyzer.SUB_UNKNOWN;
    }
    
    /**
     * 判断是否为疑似薪资
     * 条件：对手方名称预筛通过 + 月度规律性交易(≥6笔) + 净流入
     * 名称预筛覆盖：企业/公司/银行/政府机关/学校/医院/养老金等所有可能的发薪方
     */
    private boolean isSuspectedSalary(String name, RelationshipInfo info) {
        // 将 RelationshipInfo 的交易时间转换为月份集合，委托给统一工具类
        Set<String> months = new HashSet<>();
        if (info.transactionTimes != null) {
            for (LocalDateTime t : info.transactionTimes) {
                months.add(t.getYear() + "-" + t.getMonthValue());
            }
        }
        return SalaryDetector.isSuspectedSalary(name, info.transactionCount,
                info.incomeAmount, info.expenseAmount, months);
    }
    
    /**
     * 判断是否为第三方支付平台通道名
     * 使用宽泛匹配，覆盖各种变体（如"微信"覆盖微信支付/转账/红包等）
     */
    private boolean isPaymentPlatform(String name) {
        return SalaryDetector.isPaymentPlatform(name);
    }
    
    /**
     * 判断是否为教育机构（大学/中学/小学）
     * 策略：教育关键词后不能紧跟会组成其他词的字符
     * 避免误判"大学士"(士)、"中学生产"(生/产)等
     */
    private boolean isEducationInstitution(String name) {
        if (name == null || name.isEmpty()) return false;
        String[] eduKeywords = {"大学", "中学", "小学"};
        // 教育关键词后不应出现的字符（会组成其他词，如"大学士""中学生""大学生"）
        String[] invalidFollowers = {"士", "生", "产"};
        
        for (String keyword : eduKeywords) {
            int idx = name.indexOf(keyword);
            while (idx >= 0) {
                int endPos = idx + keyword.length();
                // 出现在末尾 → 是教育机构（如"北京大学"）
                if (endPos >= name.length()) return true;
                // 检查后面的字符是否是无效跟随字符
                char nextChar = name.charAt(endPos);
                boolean isValid = true;
                for (String invalid : invalidFollowers) {
                    if (String.valueOf(nextChar).equals(invalid)) {
                        isValid = false;
                        break;
                    }
                }
                if (isValid) return true; // 后面不是无效字符，认为是教育机构
                // 继续查找下一个匹配位置
                idx = name.indexOf(keyword, endPos);
            }
        }
        return false;
    }
    
    /** 信用卡还款类关键词：只认备注/交易摘要里的明确还款标记，避免把卡消费误当还款 */
    private static final String[] CREDIT_REPAY_WORDS = {
            "信用卡还款", "预约还款", "一键还款", "自动还款"};

    /** 商户名称里的记账标记词：不是真实商户，视为没有可用对手方 */
    private static final String[] MERCHANT_MARKERS = {"贷记卡代发代扣"};

    /**
     * 判断是否为信用卡还款交易：备注或交易摘要命中明确还款标记才算。
     */
    private static boolean isCreditCardRepayment(String remark, String tradeSummary) {
        String text = (remark == null ? "" : remark) + " " + (tradeSummary == null ? "" : tradeSummary);
        for (String word : CREDIT_REPAY_WORDS) {
            if (text.contains(word)) return true;
        }
        return false;
    }

    /** 商户名称可用于补全对手方时返回其值；空值或记账标记词返回 null */
    private static String usableMerchant(String merchant) {
        String m = merchant == null ? "" : merchant.trim();
        if (m.isEmpty()) return null;
        for (String marker : MERCHANT_MARKERS) {
            if (m.contains(marker)) return null;
        }
        return m;
    }

    /**
     * 判断交易摘要是否属于贷款还款类（用于自转场景下识别信用卡自动还款等）
     */
    private static boolean isLoanRepaymentSummary(String tradeSummary) {
        if (tradeSummary == null || tradeSummary.isEmpty()) return false;
        return tradeSummary.contains("信用卡") || tradeSummary.contains("贷记卡") ||
               tradeSummary.contains("贷款") || tradeSummary.contains("借呗") ||
               tradeSummary.contains("花呗") || tradeSummary.contains("白条") ||
               tradeSummary.contains("房贷") || tradeSummary.contains("按揭");
    }
    
    /**
     * 解析一笔流水在目标人员视角下的关联对手方（统一供关系汇总与分类期间汇总使用）。
     * <p>
     * 对手方为空时不再用银行名兜底：信用卡还款归「信用卡还款」，其余卡消费用商户名称补全；
     * 商户名称本身是记账标记词时视为没有可用对手方。
     *
     * @return 关联对手方名称；null 表示该笔不参与关联统计（自身划转、与目标无关等）
     */
    public static String resolveRelatedParty(String name, String counterparty, String debitCredit,
                                             String tradeSummary, String remark, String merchant,
                                             String targetName) {
        String n = name == null ? "" : name.trim();
        String cp = counterparty == null ? "" : counterparty.trim();
        String dc = debitCredit == null ? "" : debitCredit.trim();

        if (n.isEmpty()) return null;
        if (cp.isEmpty()) {
            if (!"出".equals(dc)) return null;
            if (isCreditCardRepayment(remark, tradeSummary)) {
                // 还自己的卡，没有对家；归信用卡还款
                cp = "信用卡还款";
            } else {
                // 卡消费：优先用商户名称补全；记账标记词视为无可用对手方
                String merchantName = usableMerchant(merchant);
                if (merchantName == null) return null;
                cp = merchantName;
            }
        }
        if (targetName == null) return cp;
        String target = targetName.trim();
        if (target.equals(n) || target.equals(cp)) {
            String relatedParty = target.equals(n) ? cp : n;
            // 目标人员自己（自转账户）不进入关联人；信用卡/贷款还款等摘要例外；
            // 对手方名可能被银行拼上「ADD.地址」，同名本人同样按自转处理
            if (isSamePersonName(relatedParty, target)) {
                return (isLoanRepaymentSummary(tradeSummary) || isCreditCardRepayment(remark, tradeSummary))
                        ? "信用卡还款" : null;
            }
            return relatedParty;
        }
        // 本方姓名在名称列、对手方列则是「本人姓名 + ADD.地址」：同一人的自转，不单独成对手方
        if (isSamePersonName(cp, target)) {
            return (isLoanRepaymentSummary(tradeSummary) || isCreditCardRepayment(remark, tradeSummary))
                    ? "信用卡还款" : null;
        }
        return null;
    }

    /** 姓名归一键：去半角/全角空白与零宽字符，供同名本人比对 */
    private static String personKey(String name) {
        return name == null ? "" : NAME_SPACE_PATTERN.matcher(name).replaceAll("");
    }

    /**
     * 同名本人判定：银行常把对手方名拼上「ADD.地址」（如「彭丹  ADD.北京市西城区…」），
     * 去掉地址后缀后与本方姓名一致即视为同一人，不单独成对手方，也不落消费。
     */
    static boolean isSamePersonName(String a, String b) {
        String ra = a == null ? "" : a.trim();
        String rb = b == null ? "" : b.trim();
        if (ra.isEmpty() || rb.isEmpty()) return false;
        // 常见情况没有空白或地址后缀，先走零分配的快速比较
        if (ra.equals(rb)) return true;
        String ka = personKey(ra);
        String kb = personKey(rb);
        if (ka.equals(kb)) return true;
        return stripAddressSuffix(ka).equals(kb) || stripAddressSuffix(kb).equals(ka);
    }

    /** 截掉「ADD.」起的地址后缀；没有则原样返回 */
    private static String stripAddressSuffix(String key) {
        int idx = key.toUpperCase(java.util.Locale.ROOT).indexOf("ADD.");
        return idx > 0 ? key.substring(0, idx) : key;
    }

    /**
     * 判断核心类型
     */
    private String determineCoreType(RelationshipInfo info) {
        // 双向高频交易 → 双重核心
        if (info.transactionCount > HIGH_FREQUENCY_THRESHOLD && 
            info.incomeAmount.compareTo(ConfigUtils.getRelationshipLargeTotalAmount()) > 0 &&
            info.expenseAmount.compareTo(ConfigUtils.getRelationshipLargeTotalAmount()) > 0) {
            return "双重核心";
        }
        
        // 大额单向交易 → 单边核心
        if (info.totalAmount.compareTo(ConfigUtils.getRelationshipVeryLargeTotalAmount()) > 0) {
            return "单边核心";
        }
        
        // 高频交易但金额中等 → 资金枢纽
        if (info.transactionCount > FREQUENT_TRANSACTION_THRESHOLD && 
            info.totalAmount.compareTo(ConfigUtils.getRelationshipLargeTotalAmount()) > 0 &&
            info.totalAmount.compareTo(ConfigUtils.getRelationshipVeryLargeTotalAmount()) <= 0) {
            return "资金枢纽";
        }
        
        return "普通节点";
    }
    
    /**
     * 评估可疑度
     * 公职关系不视为可疑（公对公往来），其他关系根据交易特征评估
     */
    private String evaluateSuspicionLevel(RelationshipInfo info, String relationshipType) {
        // 贷款还款不视为可疑（正常往来）
        if (TransactionCategoryAnalyzer.SUB_LOAN.equals(relationshipType)) {
            return "低";
        }
        
        int riskScore = 0;
        
        // 1. 大额净流入风险（降低阈值：50万/100万）
        BigDecimal netFlow = info.incomeAmount.subtract(info.expenseAmount);
        if (netFlow.abs().compareTo(new BigDecimal("1000000")) > 0) { // 净流入超过100万
            riskScore += 3;
        } else if (netFlow.abs().compareTo(new BigDecimal("500000")) > 0) { // 净流入超过50万
            riskScore += 2;
        }
        
        // 2. 高频交易风险（降低阈值：30笔/80笔）
        if (info.transactionCount > 80) {
            riskScore += 2;
        } else if (info.transactionCount > 30) {
            riskScore += 1;
        }
        
        // 3. 资金集中度风险（降低阈值：500万）
        if (info.totalAmount.compareTo(new BigDecimal("5000000")) > 0) {
            riskScore += 2;
        }
        
        // 4. 时间集中风险（短时间内大量交易）
        if (info.firstTime != null && info.lastTime != null) {
            long days = java.time.temporal.ChronoUnit.DAYS.between(info.firstTime, info.lastTime);
            if (days < TIME_CONCENTRATION_DAYS && info.transactionCount > TIME_CONCENTRATED_THRESHOLD) {
                riskScore += 2;
            }
        }
        
        // 5. 单边大额交易（新增：只出不进或只进不出，更可疑）
        if (info.transactionCount >= 3) {
            BigDecimal minAmount = info.incomeAmount.min(info.expenseAmount);
            if (minAmount.compareTo(BigDecimal.ZERO) == 0) {
                // 单边交易，且金额较大
                if (info.totalAmount.compareTo(new BigDecimal("300000")) > 0) {
                    riskScore += 2;
                }
            }
        }
        
        // 6. 大额交易风险（非金融机构的大额交易更可疑）
        if (TransactionCategoryAnalyzer.SUB_UNKNOWN.equals(relationshipType)) {
            if (info.totalAmount.compareTo(new BigDecimal("1000000")) > 0) {
                riskScore += 1;
            }
        }
        
        // 7. 亲密关系特殊金额/备注（新增：特殊金额转账提高可疑度）
        if (info.intimateTransactionCount > 0) {
            riskScore += 2;  // 有特殊金额或亲密备注，直接加2分
            if (info.intimateTransactionCount >= 3) {
                riskScore += 1;  // 多次特殊交易再加1分
            }
        }
        
        // 判断可疑度等级（降低阈值：4分高，2分中）
        if (riskScore >= 4) {
            return "高";
        } else if (riskScore >= 2) {
            return "中";
        } else {
            return "低";
        }
    }
    
    private String getValue(List<String> row, int index) {
        return DataParser.getValue(row, index);
    }
    
    private LocalDateTime parseTime(String timeStr) {
        return DataParser.parseTime(timeStr);
    }
    
    /**
     * 安全解析金额
     */
    private BigDecimal parseAmount(String amountStr) {
        return DataParser.parseAmount(amountStr);
    }
    
    /**
     * 关系信息（内部使用）
     */
    private static class RelationshipInfo {
        String name;
        BigDecimal totalAmount = BigDecimal.ZERO;
        BigDecimal incomeAmount = BigDecimal.ZERO;
        BigDecimal expenseAmount = BigDecimal.ZERO;
        int transactionCount = 0;
        int incomeCount = 0;
        int expenseCount = 0;
        LocalDateTime firstTime = null;
        LocalDateTime lastTime = null;
        Set<LocalDateTime> transactionTimes = new HashSet<>();
        
        // 亲密关系检测
        List<String> intimateAmounts = new ArrayList<>();   // 特殊金额列表（如"520.00", "1314.00"）
        List<String> intimateRemarks = new ArrayList<>();   // 含亲密关键词的备注
        List<String> intimateTransactionDetails = new ArrayList<>(); // 亲密交易明细
        int intimateTransactionCount = 0;                   // 特殊交易总笔数
        
        RelationshipInfo(String name) {
            this.name = name;
        }
        
        void addTransaction(BigDecimal amount, String debitCredit, LocalDateTime time, String remark) {
            totalAmount = totalAmount.add(amount.abs());
            transactionCount++;

            // 金额汇总保留符号（负数视为冲正，反向抵减同方向合计），与交易类型统计的分类口径一致；
            // totalAmount 仍用绝对值，只服务于“按规模排序”，不参与净额计算
            if ("进".equals(debitCredit)) {
                incomeAmount = incomeAmount.add(amount);
                incomeCount++;
            } else if ("出".equals(debitCredit)) {
                expenseAmount = expenseAmount.add(amount);
                expenseCount++;
            }
            
            if (firstTime == null || (time != null && time.isBefore(firstTime))) {
                firstTime = time;
            }
            if (lastTime == null || (time != null && time.isAfter(lastTime))) {
                lastTime = time;
            }
            
            if (time != null) {
                transactionTimes.add(time);
            }
            
            // 亲密关系检测
            checkIntimateTransaction(amount, debitCredit, time, remark);
        }
        
        /**
         * 检测是否为亲密关系交易（特殊金额或备注关键词）
         */
        private void checkIntimateTransaction(BigDecimal amount, String debitCredit, LocalDateTime time, String remark) {
            boolean isIntimate = false;
            String intimateReason = "";
            
            // 1. 特殊金额检测
            if (amount != null) {
                BigDecimal absAmount = amount.abs();
                String amountStr = absAmount.stripTrailingZeros().toPlainString();
                
                // 1a. 前缀匹配：520/521/1314开头且不超过上限
                if (absAmount.compareTo(PREFIX_UPPER_LIMIT) <= 0) {
                    for (int prefix : INTIMATE_PREFIX_BASE) {
                        String prefixStr = String.valueOf(prefix);
                        // 去掉小数点后的部分比较整数前缀
                        String intPart = amountStr.contains(".") ? amountStr.substring(0, amountStr.indexOf('.')) : amountStr;
                        if (intPart.startsWith(prefixStr) && intPart.length() > prefixStr.length() - 1) {
                            isIntimate = true;
                            intimateReason = "特殊金额";
                            if (!intimateAmounts.contains(amountStr + "(前缀" + prefix + ")")) {
                                intimateAmounts.add(amountStr + "(前缀" + prefix + ")");
                            }
                            break;
                        }
                    }
                }
                
                // 1b. 精确倍数匹配：其他基础金额
                if (!isIntimate) {
                    for (int base : INTIMATE_AMOUNT_BASE) {
                        for (int multiplier = 1; multiplier <= 10000; multiplier *= 10) {
                            BigDecimal target = new BigDecimal(base * multiplier);
                            if (absAmount.compareTo(target) == 0) {
                                isIntimate = true;
                                intimateReason = "特殊金额";
                                String label = base + (multiplier > 1 ? "×" + multiplier : "");
                                if (!intimateAmounts.contains(amountStr + "(" + label + ")")) {
                                    intimateAmounts.add(amountStr + "(" + label + ")");
                                }
                                break;
                            }
                        }
                        if (isIntimate) break;
                    }
                }
            }
            
            // 2. 备注关键词检测
            if (remark != null && !remark.trim().isEmpty()) {
                String remarkLower = remark.toLowerCase();
                for (String keyword : INTIMATE_REMARK_KEYWORDS) {
                    if (remarkLower.contains(keyword.toLowerCase())) {
                        isIntimate = true;
                        intimateReason = "亲密备注";
                        if (!intimateRemarks.contains(remark.trim())) {
                            intimateRemarks.add(remark.trim());
                        }
                        break;
                    }
                }
            }
            
            if (isIntimate) {
                intimateTransactionCount++;
                // 记录交易明细
                StringBuilder detail = new StringBuilder();
                if (time != null) {
                    detail.append(time.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
                }
                detail.append(" | ").append("进".equals(debitCredit) ? "进账" : "出账");
                detail.append(" ¥").append(amount != null ? amount.abs().stripTrailingZeros().toPlainString() : "0");
                if (remark != null && !remark.trim().isEmpty()) {
                    detail.append(" | 备注：").append(remark.trim());
                }
                detail.append(" [").append(intimateReason).append("]");
                intimateTransactionDetails.add(detail.toString());
            }
        }
    }
    
    /**
     * 关系对象
     */
    public static class Relationship {
        private String name;
        private BigDecimal totalAmount;
        private int transactionCount;
        private BigDecimal incomeAmount;
        private BigDecimal expenseAmount;
        private BigDecimal netFlow; // 轧差
        private String flowDirection; // 资金流向：净流入/净流出/平衡
        private LocalDateTime firstTransactionTime;
        private LocalDateTime lastTransactionTime;
        private String relationshipType; // 关系类型
        private String coreType; // 核心类型：双重核心、资金枢纽、单边核心、普通节点
        private String suspicionLevel; // 可疑度：高/中/低
        
        // 亲密关系检测
        private int intimateTransactionCount; // 特殊交易笔数
        private List<String> intimateAmounts;  // 特殊金额列表
        private List<String> intimateRemarks;  // 亲密备注列表
        private List<String> intimateTransactionDetails; // 亲密交易明细
        
        // Getters and Setters
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public BigDecimal getTotalAmount() { return totalAmount; }
        public void setTotalAmount(BigDecimal totalAmount) { this.totalAmount = totalAmount; }
        public int getTransactionCount() { return transactionCount; }
        public void setTransactionCount(int transactionCount) { this.transactionCount = transactionCount; }
        public BigDecimal getIncomeAmount() { return incomeAmount; }
        public void setIncomeAmount(BigDecimal incomeAmount) { this.incomeAmount = incomeAmount; }
        public BigDecimal getExpenseAmount() { return expenseAmount; }
        public void setExpenseAmount(BigDecimal expenseAmount) { this.expenseAmount = expenseAmount; }
        public BigDecimal getNetFlow() { return netFlow; }
        public void setNetFlow(BigDecimal netFlow) { this.netFlow = netFlow; }
        public String getFlowDirection() { return flowDirection; }
        public void setFlowDirection(String flowDirection) { this.flowDirection = flowDirection; }
        public LocalDateTime getFirstTransactionTime() { return firstTransactionTime; }
        public void setFirstTransactionTime(LocalDateTime firstTransactionTime) { this.firstTransactionTime = firstTransactionTime; }
        public LocalDateTime getLastTransactionTime() { return lastTransactionTime; }
        public void setLastTransactionTime(LocalDateTime lastTransactionTime) { this.lastTransactionTime = lastTransactionTime; }
        public String getRelationshipType() { return relationshipType; }
        public void setRelationshipType(String relationshipType) { this.relationshipType = relationshipType; }
        public String getCoreType() { return coreType; }
        public void setCoreType(String coreType) { this.coreType = coreType; }
        public String getSuspicionLevel() { return suspicionLevel; }
        public void setSuspicionLevel(String suspicionLevel) { this.suspicionLevel = suspicionLevel; }
        public int getIntimateTransactionCount() { return intimateTransactionCount; }
        public void setIntimateTransactionCount(int intimateTransactionCount) { this.intimateTransactionCount = intimateTransactionCount; }
        public List<String> getIntimateAmounts() { return intimateAmounts; }
        public void setIntimateAmounts(List<String> intimateAmounts) { this.intimateAmounts = intimateAmounts; }
        public List<String> getIntimateRemarks() { return intimateRemarks; }
        public void setIntimateRemarks(List<String> intimateRemarks) { this.intimateRemarks = intimateRemarks; }
        public List<String> getIntimateTransactionDetails() { return intimateTransactionDetails; }
        public void setIntimateTransactionDetails(List<String> intimateTransactionDetails) { this.intimateTransactionDetails = intimateTransactionDetails; }
    }
    
    /**
     * 关联网络
     */
    public static class RelationshipNetwork {
        private Set<String> nodes = new HashSet<>();
        private Map<String, List<Edge>> edges = new HashMap<>();
        
        public void addNode(String node) {
            nodes.add(node);
        }
        
        public void addEdge(String from, String to, BigDecimal amount) {
            edges.computeIfAbsent(from, k -> new ArrayList<>()).add(new Edge(from, to, amount));
            edges.computeIfAbsent(to, k -> new ArrayList<>()).add(new Edge(to, from, amount));
        }
        
        public int getNodeCount() { return nodes.size(); }
        public int getEdgeCount() { return edges.values().stream().mapToInt(List::size).sum() / 2; }
        public Set<String> getNodes() { return nodes; }
        public Map<String, List<Edge>> getEdges() { return edges; }
        
        public static class Edge {
            public final String from;
            public final String to;
            public final BigDecimal amount;
            
            public Edge(String from, String to, BigDecimal amount) {
                this.from = from;
                this.to = to;
                this.amount = amount;
            }
        }
    }
    
    /**
     * 共同账户
     */
    public static class SharedAccount {
        private String accountName;
        private List<String> contacts;
        
        public SharedAccount(String accountName, List<String> contacts) {
            this.accountName = accountName;
            this.contacts = contacts;
        }
        
        public String getAccountName() { return accountName; }
        public List<String> getContacts() { return contacts; }
        public int getContactCount() { return contacts.size(); }
    }
    
    @Override
    public String getName() {
        return "关联人分析";
    }

    @Override
    public AnalysisResult analyze(List<List<String>> data, AnalysisContext context) {
        AnalysisResult result = new AnalysisResult("关联人分析");
        
        if (context == null || context.getTargetName() == null) {
            return result;
        }
        
        List<Relationship> relationships = identifyRelationships(data, context.getTargetName());
        
        result.setRecordCount(relationships.size());
        
        List<List<String>> exportData = new ArrayList<>();
        exportData.add(Arrays.asList("序号", "关联人姓名", "关系类型", "交易笔数", "交易金额(元)", "净流入(元)", "可疑度"));
        
        int index = 1;
        for (Relationship rel : relationships) {
            BigDecimal netFlow = rel.getNetFlow() != null ? rel.getNetFlow() : BigDecimal.ZERO;
            String suspicionLevel = rel.getSuspicionLevel() != null ? rel.getSuspicionLevel() : "低";
            exportData.add(Arrays.asList(
                String.valueOf(index),
                rel.getName(),
                rel.getRelationshipType(),
                String.valueOf(rel.getTransactionCount()),
                rel.getTotalAmount().toPlainString(),
                netFlow.toPlainString(),
                suspicionLevel
            ));
            index++;
        }
        
        result.setExportData(exportData);
        
        StringBuilder summary = new StringBuilder();
        summary.append("【关联人分析】\n");
        summary.append("  目标人员：").append(context.getTargetName()).append("\n");
        summary.append("  发现关联人：").append(relationships.size()).append(" 人\n");
        result.setSummary(summary.toString());
        
        return result;
    }

    @Override
    public List<List<String>> getExportData() {
        return new ArrayList<>();
    }
}
