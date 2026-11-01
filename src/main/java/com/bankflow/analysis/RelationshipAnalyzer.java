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
import java.util.stream.Collectors;

/**
 * 关联人识别分析器
 * 用于识别与目标人员有资金往来的关联人及关系网络
 */
public class RelationshipAnalyzer implements Analyzer {
    
    private static final BankFlowLogger logger = BankFlowLogger.getLogger(RelationshipAnalyzer.class);
    
    // ======== 交易笔数阈值 ========
    private static final int HIGH_FREQUENCY_THRESHOLD = 100;       // 高频交易笔数阈值
    private static final int FREQUENT_TRANSACTION_THRESHOLD = 50;  // 频繁交易笔数阈值
    private static final int TIME_CONCENTRATED_THRESHOLD = 20;     // 时间集中交易笔数阈值

    // ======== 比例/时间阈值 ========
    private static final int TIME_CONCENTRATION_DAYS = 30;          // 时间集中窗口（天）

    // ======== 可疑度等级阈值 ========
    private static final int SUSPICION_LEVEL_HIGH = 6;   // 可疑度“高”阈值
    private static final int SUSPICION_LEVEL_MEDIUM = 3; // 可疑度“中”阈值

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
    
    @Override
    public void clear() {
        nameIndex = -1;
        counterpartyIndex = -1;
        amountIndex = -1;
        debitCreditIndex = -1;
        timeIndex = -1;
        remarkIndex = -1;
        tradeSummaryIndex = -1;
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
                
                // 跳过空的名称或交易对方
                if (name.isEmpty() || counterparty.isEmpty()) {
                    // 信用卡还款且对手方为空时，尝试从整行数据中提取银行名称
                    if ("出".equals(debitCredit) && isCreditCardRepayment(row) && counterparty.isEmpty()) {
                        String bankName = extractBankNameFromRow(row);
                        counterparty = (bankName != null && !bankName.isEmpty()) ? bankName : "未知银行";
                    } else {
                        continue;
                    }
                }
                
                // 安全解析金额
                BigDecimal amount = parseAmount(amountStr);
                if (amount == null) {
                    continue;
                }
                
                LocalDateTime time = parseTime(timeStr);
                
                // 只处理与目标人员相关的交易
                if (targetName.equals(name) || targetName.equals(counterparty)) {
                    String relatedParty = targetName.equals(name) ? counterparty : name;
                    
                    // 跳过目标人员自己（自转账户不应出现在关联人中）
                    // 但信用卡/贷款还款等摘要含特定关键词的交易，对手方虽是本人也应归类为贷款还款
                    if (relatedParty.equals(targetName)) {
                        if (isLoanRepaymentSummary(tradeSummary)) {
                            relatedParty = "信用卡还款";
                        } else {
                            continue;
                        }
                    }
                    
                    RelationshipInfo info = relationshipMap.computeIfAbsent(relatedParty, 
                        k -> new RelationshipInfo(k));
                    
                    info.addTransaction(amount, debitCredit, time, remark);
                }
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

                // 跳过空的名称或交易对方
                if (name.isEmpty() || counterparty.isEmpty()) {
                    // 信用卡还款且对手方为空时，尝试从整行数据中提取银行名称
                    if ("出".equals(debitCredit) && isCreditCardRepayment(r.originalRow) && counterparty.isEmpty()) {
                        String bankName = extractBankNameFromRow(r.originalRow);
                        counterparty = (bankName != null && !bankName.isEmpty()) ? bankName : "未知银行";
                    } else {
                        continue;
                    }
                }

                BigDecimal amount = r.amount;
                if (amount == null) {
                    continue;
                }
                LocalDateTime time = r.time;

                // 只处理与目标人员相关的交易
                if (targetName.equals(name) || targetName.equals(counterparty)) {
                    String relatedParty = targetName.equals(name) ? counterparty : name;

                    // 跳过目标人员自己（自转账户不应出现在关联人中）
                    if (relatedParty.equals(targetName)) {
                        if (isLoanRepaymentSummary(tradeSummary)) {
                            relatedParty = "信用卡还款";
                        } else {
                            continue;
                        }
                    }

                    RelationshipInfo info = relationshipMap.computeIfAbsent(relatedParty,
                        k -> new RelationshipInfo(k));

                    info.addTransaction(amount, debitCredit, time, remark);
                }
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
            return "贷款还款";
        }

        // 1. 检查是否为第三方支付通道（不是真实关联人）
        if (isPaymentPlatform(name)) {
            return "第三方支付";
        }

        // 2. 检查是否为工资收入
        // 2a. 普通薪资：委托给 SalaryDetector 统一判定（需要行为特征：≥6笔、月度规律）
        if (isSuspectedSalary(name, info)) {
            return "工资收入";
        }
        // 2b. 公积金相关：直接关键词匹配（公积金是工资的组成部分，不需要行为特征）
        // 注意：此处不委托 SalaryDetector，因为公积金交易可能只有1-2笔，过不了行为判定
        if (name.contains("住房公积金") || name.contains("住房资金") ||
            name.contains("公积金管理") || name.contains("国管中心") ||
            name.contains("归集资金")) {
            return "工资收入";
        }

        // 3. 检查是否为金融理财（扩大关键词范围，覆盖所有金融机构）
        if (name.contains("证券") || name.contains("基金") || name.contains("理财") ||
            name.contains("投资") || name.contains("信托") || name.contains("保险") ||
            name.contains("开放式") || name.contains("封闭式") || name.contains("净值") ||
            name.contains("申购") || name.contains("赎回") || name.contains("定投") ||
            name.contains("乾元") || name.contains("日鑫") || name.contains("月溢") ||
            name.contains("天添") || name.contains("天溢") || name.contains("利得") ||
            name.contains("增利") || name.contains("稳利") || name.contains("股票") ||
            name.contains("债券") || name.contains("期货") || name.contains("外汇") ||
            name.contains("资管") || name.contains("养老") || name.contains("人寿") ||
            name.contains("财险") || name.contains("寿险")) {
            return "金融理财";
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
        
        return "其他交易";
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
    
    /**
     * 判断是否为信用卡还款交易（用于自转/空对手方场景识别）
     * 只要整行数据中任意字段含"信用卡"或"贷记卡"即判定
     */
    private boolean isCreditCardRepayment(List<String> row) {
        for (String cell : row) {
            if (cell != null && (cell.contains("信用卡") || cell.contains("贷记卡"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断交易摘要是否属于贷款还款类（用于自转场景下识别信用卡自动还款等）
     */
    private boolean isLoanRepaymentSummary(String tradeSummary) {
        if (tradeSummary == null || tradeSummary.isEmpty()) return false;
        return tradeSummary.contains("信用卡") || tradeSummary.contains("贷记卡") ||
               tradeSummary.contains("贷款") || tradeSummary.contains("借呗") ||
               tradeSummary.contains("花呗") || tradeSummary.contains("白条") ||
               tradeSummary.contains("房贷") || tradeSummary.contains("按揭");
    }
    
    /**
     * 从整行数据中提取银行名称（用于信用卡还款对手方为空时）
     * 扫描所有字段，查找包含银行名称关键词的内容
     * @return 银行名称，未找到返回null
     */
    private String extractBankNameFromRow(List<String> row) {
        String[] bankKeywords = {
            "工商银行", "建设银行", "农业银行", "中国银行", "交通银行",
            "招商银行", "浦发银行", "中信银行", "光大银行", "民生银行",
            "兴业银行", "华夏银行", "平安银行", "广发银行",
            "邮储银行", "邮政储蓄", "北京银行", "上海银行",
            "农商银行", "农村商业", "信用社", "村镇银行",
            "汇丰银行", "渣打银行", "东亚银行", "星展银行"
        };
        for (String cell : row) {
            if (cell == null || cell.isEmpty()) continue;
            for (String bankName : bankKeywords) {
                if (cell.contains(bankName)) {
                    return bankName;
                }
            }
        }
        return null;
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
        if ("贷款还款".equals(relationshipType)) {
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
        if ("其他交易".equals(relationshipType)) {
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
            
            if ("进".equals(debitCredit)) {
                incomeAmount = incomeAmount.add(amount.abs());
                incomeCount++;
            } else if ("出".equals(debitCredit)) {
                expenseAmount = expenseAmount.add(amount.abs());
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
