package com.bankflow.analysis;

import com.bankflow.model.TransactionRecord;
import com.bankflow.risk.PathRiskScorer;
import com.bankflow.risk.RiskLevel;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.ColumnIndices;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * 资金流向追踪分析器
 * 用于追踪资金从源头到终点的流向路径
 * 
 * 内存优化措施：
 * 1. 限制最大路径数量，防止路径爆炸
 * 2. 添加金额阈值过滤，减少无效路径
 * 3. 优化路径复制，减少内存占用
 * 4. 添加超时保护，防止长时间运行
 */
public class FundFlowAnalyzer implements Analyzer {
    
    private static final BankFlowLogger logger = BankFlowLogger.getLogger(FundFlowAnalyzer.class);

    // 预编译日期格式器（避免 parseTime 每行重复创建 DateTimeFormatter）
    private static final DateTimeFormatter[] DATE_FORMATTERS = {
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd")
    };

    // 内存保护配置
    private static final long MAX_EXECUTION_TIME_MS = 30000;

    // ===== 高频使用的 BigDecimal 常量，避免每次调用 new 重复创建 =====
    private static final BigDecimal AMOUNT_THRESHOLD = new BigDecimal("5000");
    private static final BigDecimal ANCHOR_DEFAULT = new BigDecimal("100000");
    private static final BigDecimal RATIO_30 = new BigDecimal("0.3");
    private static final BigDecimal RATIO_200 = new BigDecimal("2.0");
    private static final BigDecimal RATIO_500 = new BigDecimal("500000");
    private static final BigDecimal TOLERANCE_50 = new BigDecimal("0.5");
    private static final BigDecimal TOLERANCE_20 = new BigDecimal("0.2");
    private static final BigDecimal TOLERANCE_1 = new BigDecimal("0.01");
    private static final BigDecimal RATIO_01 = new BigDecimal("0.1");
    private static final BigDecimal RATIO_5 = new BigDecimal("5");
    private static final BigDecimal RATIO_100 = new BigDecimal("100");
    private static final BigDecimal BIG_10000 = new BigDecimal("10000");
    private static final BigDecimal BALANCE_RATIO = new BigDecimal("0.95");

    // 预编译正则：账号去空格、产品代码提取、曾用账号拆分
    private static final java.util.regex.Pattern WS_PATTERN = java.util.regex.Pattern.compile("\\s+");
    private static final java.util.regex.Pattern PRODUCT_CODE_PATTERN = java.util.regex.Pattern.compile("[A-Za-z0-9]{4,}");
    
    // 交易数据索引
    private int nameIndex = -1;
    private int counterpartyIndex = -1;
    private int amountIndex = -1;
    private int debitCreditIndex = -1;
    private int timeIndex = -1;
    private int tradeTypeIndex = -1;
    private int accountIndex = -1;          // 查询卡号（兼容本方卡号/本方账号）
    private int previousAccountIndex = -1;   // 曾用账号
    private int counterpartyAccountIndex = -1; // 交易对方账号
    private int counterpartyBankIndex = -1;   // 交易对方账号开户行
    private int accountBankIndex = -1;        // 本方账号开户行
    private int cardIndex = -1;               // 本方卡号列索引（与accountIndex互补匹配）
    private int balanceIndex = -1;            // 账户余额列索引（资金池归集用）
    
    // 分析结果
    private List<FundPath> fundPaths = new ArrayList<>();
    private Map<String, List<Transaction>> transactionMap = new HashMap<>();
    private Map<String, List<Transaction>> accountTransactionMap = new HashMap<>();
    
    // 当前追踪结果路由：tracePath 断链时将路径写入此列表（全链路追踪时指向临时列表）
    private List<FundPath> currentPathResults;
    
    // 曾用账号→当前主账号反向映射：通过曾用账号查到此人当前使用的账号
    // 使用场景：追踪到交易对方时，对方账号可能是其曾用账号，需要反查出当前主账号
    private Map<String, Set<String>> previousToCurrentAccountMap = new HashMap<>();
    
    // 内存保护状态
    private long startTime = 0;
    private boolean isStopped = false;
    
    // 追踪时间窗口（天）：正向/反向跨账户追踪限定在此窗口内，防止跨数月/数年的无关交易被串入
    private static final int DEFAULT_TRACK_WINDOW_DAYS = 30;
    /** 追踪窗口：人员默认 30 天；企业跨月结算多，可调大（如 90 天） */
    private int trackWindowDays = DEFAULT_TRACK_WINDOW_DAYS;

    public void setTrackWindowDays(int days) {
        if (days > 0) this.trackWindowDays = days;
    }
    
    @Override
    public void clear() {
        fundPaths.clear();
        transactionMap.clear();
        accountTransactionMap.clear();
        previousToCurrentAccountMap.clear();
        isStopped = false;
        startTime = 0;
    }
    
    /**
     * 初始化分析器
     * @param header 表头行
     */
    public void init(List<String> header) {
        ColumnIndices cols = ColumnIndices.fromHeader(header);
        this.nameIndex = cols.nameIndex;
        this.counterpartyIndex = cols.counterpartyNameIndex;
        this.amountIndex = cols.amountIndex;
        this.debitCreditIndex = cols.debitCreditIndex;
        this.timeIndex = cols.timeIndex;
        this.tradeTypeIndex = cols.tradeSummaryIndex;
        this.accountIndex = cols.accountIndex;
        this.previousAccountIndex = cols.previousAccountIndex;
        this.counterpartyAccountIndex = cols.counterpartyAccountIndex;
        this.counterpartyBankIndex = cols.counterpartyBankIndex;
        this.accountBankIndex = cols.accountBankIndex;
        this.balanceIndex = cols.balanceIndex;
        
        // 查找本方卡号列
        for (int i = 0; i < header.size(); i++) {
            if (header.get(i).contains("本方卡号")) { cardIndex = i; break; }
        }
        
        logger.info("资金流向分析器初始化完成, cardIndex=" + cardIndex);
        logger.debug("列索引: " + cols);
    }

    /**
     * 全链路追踪：以目标人员为枢纽，缝合上游来源链与下游去向链
     * 锚点：目标人员的大额进账（金额 ≥ anchorThreshold）
     * 保留条件：上游链 ≥ 1 步（锚点之外至少一个前手）且下游链 ≥ 1 步（锚点之后至少一笔本人转出）
     * 缝不上的锚点丢弃（由大额交易检测覆盖）
     * 
     * @param data 交易数据（不含表头）
     * @param targetName 目标人员名称
     * @param maxDepth 最大追踪深度
     * @param anchorThreshold 锚点金额阈值（元）
     * @return 缝合后的完整资金链路列表
     */
    public List<FundPath> analyzeFullChain(List<List<String>> data, String targetName, int maxDepth, BigDecimal anchorThreshold) {
        fundPaths.clear();
        // 注意：不再清空 transactionMap —— 同一数据集的分析器实例可复用于多个人员，
        // 交易索引只构建一次（buildTransactionMap 内部按数据引用做缓存），大幅降低大数据量下的内存峰值与耗时
        isStopped = false;
        startTime = System.currentTimeMillis();
        currentPathResults = fundPaths;
        
        buildTransactionMap(data);
        resetPreviousAccountFlags();

        // 锚点：目标人员发起的进账，金额不低于阈值
        BigDecimal threshold = anchorThreshold != null ? anchorThreshold : new BigDecimal("100000");
        List<Transaction> allRelatedTransactions = transactionMap.getOrDefault(targetName, new ArrayList<>());
        List<Transaction> anchors = allRelatedTransactions.stream()
            .filter(t -> targetName.equals(t.name))
            .filter(t -> "进".equals(t.debitCredit))
            .filter(t -> t.counterparty != null && !t.counterparty.trim().isEmpty() && !"-".equals(t.counterparty.trim()))
            .filter(t -> !isSystemAutoTransaction(t.tradeType))
            .filter(t -> !isSystemCounterparty(t.counterparty))
            .filter(t -> !isDailyConsumption(t.counterparty))
            .filter(t -> !isSelfTransfer(t))
            .filter(t -> t.amount != null && t.amount.compareTo(threshold) >= 0)
            .sorted((a, b) -> b.amount.compareTo(a.amount)) // 金额降序，优先追踪大额锚点
            .collect(Collectors.toList());
        
        logger.info("========== 全链路追踪开始 ==========");
        logger.info("目标人员: [" + targetName + "]，锚点进账数: " + anchors.size() + "（阈值: " + threshold + "元）");
        
        int anchorIdx = 0;
        for (Transaction anchor : anchors) {
            if (shouldStop()) break;
            anchorIdx++;
            logger.debug("[全链路] 锚点 " + anchorIdx + ": " + anchor.counterparty + " → " + targetName
                    + ", 金额: " + anchor.amount + ", 时间: " + anchor.time);
            
            // 1. 上游链：反向追溯（谁的钱经过谁转给目标人员）
            List<FundPath> upstreamResults = new ArrayList<>();
            currentPathResults = upstreamResults;
            FundPath upPath = new FundPath();
            upPath.addStep(anchor);
            tracePath(anchor, upPath, maxDepth, 1, false);
            
            // 2. 下游链：正向追踪（目标人员的钱转给谁、再流向谁）
            List<FundPath> downstreamResults = new ArrayList<>();
            currentPathResults = downstreamResults;
            FundPath downPath = new FundPath();
            downPath.addStep(anchor);
            tracePath(anchor, downPath, maxDepth, 1, true);
            
            // 恢复默认路由
            currentPathResults = fundPaths;

            // 2.5 缝合前各自去重，避免 Cartesian product 放大重复链
            // （进账多笔分叉可能让 downstreamResults 出现多条内容相同的链）
            upstreamResults = upstreamResults.stream().distinct().collect(Collectors.toList());
            downstreamResults = downstreamResults.stream().distinct().collect(Collectors.toList());

            // 3. 缝合：上游 × 下游。上游有效条件：锚点之外有外延（≥2步），或断链原因明确
            //    （对方不在数据/账号为空/30天窗口无匹配等）——"对方不在线索数据中，需调取其流水"本身即是办案线索，
            //    不应丢弃整条链；下游仍要求锚点之外至少1步转出。
            int stitchedCount = 0;
            for (FundPath up : upstreamResults) {
                boolean upValid = up.getSteps().size() >= 2
                        || (up.getTerminationReason() != null && !up.getTerminationReason().trim().isEmpty());
                if (!upValid) continue; // 上游无外延且无明确断链原因（如超时截断）
                for (FundPath down : downstreamResults) {
                    if (down.getSteps().size() < 2) continue; // 锚点之外无本人转出
                    if (shouldStop()) break;
                    
                    FundPath full = new FundPath();
                    // 上游链时间升序排列（up.steps 为时间递减：[锚点, 前手1, ...]，反转后 [前手N...前手1, 锚点]）
                    List<Transaction> upSteps = new ArrayList<>(up.getSteps());
                    Collections.reverse(upSteps);
                    full.getSteps().addAll(upSteps);
                    // 下游链跳过锚点本身，追加 [本人转出, 对方1, ...]
                    for (int i = 1; i < down.getSteps().size(); i++) {
                        full.getSteps().add(down.getSteps().get(i));
                    }
                    
                    full.setDirection("正向"); // steps 按时间升序，复用正向展示逻辑
                    full.setStitched(true);
                    full.setTargetPerson(targetName); // 链级记录目标人员，UI 展示【】标记不受页签刷新顺序影响
                    full.setUpstreamTerminationReason(up.getTerminationReason());
                    full.setDownstreamTerminationReason(down.getTerminationReason());
                    full.setAnchorAmount(anchor.amount != null ? anchor.amount : BigDecimal.ZERO);
                    Transaction firstOutflow = down.getSteps().get(1);
                    full.setOutflowAmount(firstOutflow.amount != null ? firstOutflow.amount : BigDecimal.ZERO);
                    if (up.isCircular() || down.isCircular()) full.setCircular(true);
                    if (up.isSuspectedBackflow() || down.isSuspectedBackflow()) full.setSuspectedBackflow(true);
                    
                    fundPaths.add(full);
                    stitchedCount++;
                    if (fundPaths.size() >= MAX_PATHS) {
                        isStopped = true;
                        break;
                    }
                }
            }
            logger.debug("[全链路] 锚点 " + anchorIdx + " 缝合 " + stitchedCount + " 条（上游结果: "
                    + upstreamResults.size() + "，下游结果: " + downstreamResults.size() + "）");
        }
        
        // 4. 资金池归集：多笔进账汇聚→大额支出（单锚点一对一匹配的结构性盲区）
        //    触发：出账无锚点匹配 或 多锚点共享同一出账（错配信号）；归集：子集和组合，失败降级余额归集
        poolUnmatchedOutflows(targetName, threshold);
        
        // 去重
        int beforeDedup = fundPaths.size();
        fundPaths = fundPaths.stream().distinct().collect(Collectors.toList());
        if (beforeDedup > fundPaths.size()) {
            logger.info("全链路去重完成：移除了 " + (beforeDedup - fundPaths.size()) + " 条重复路径");
        }
        
        // 风险评估与排序
        fundPaths.forEach(this::evaluatePathRisk);
        fundPaths.sort((a, b) -> Double.compare(b.getPathScore(), a.getPathScore()));
        
        logger.info("全链路追踪完成，发现 " + fundPaths.size() + " 条完整资金链路");
        return fundPaths;
    }
    
    // ==================== 资金池归集（多进汇聚→大额支出） ====================

    /**
     * 资金池归集：识别"多笔进账汇聚成池 → 大额支出"模式，弥补单锚点一对一匹配的结构性盲区。
     * 触发条件：大额出账未被任何锚点匹配（0次），或被多个锚点共享（≥2次，错配信号）。
     * 归集方式（出账金额降序）：
     *   1) 子集和组合：出账前72小时内本人进账（≥max(5万, 出账×5%)）组合求和，误差≤5%
     *   2) 余额归集：组合无解时，若"出账后余额+出账金额"覆盖出账×95%，标记为既有余额支付
     * 去重：被归集出账覆盖的单锚点链，上游有外延则截断保留上游链，否则整链丢弃。
     */
    private void poolUnmatchedOutflows(String targetName, BigDecimal threshold) {
        List<Transaction> allRelated = transactionMap.getOrDefault(targetName, new ArrayList<>());
        if (allRelated.isEmpty()) return;
        
        // 1. 收集目标人员的大额出账（过滤条件与锚点进账对称）
        List<Transaction> largeOutflows = allRelated.stream()
            .filter(t -> targetName.equals(t.name))
            .filter(t -> "出".equals(t.debitCredit))
            .filter(t -> t.amount != null && t.amount.abs().compareTo(threshold) >= 0)
            .filter(t -> !isSystemAutoTransaction(t.tradeType))
            .filter(t -> !isSystemCounterparty(t.counterparty))
            .filter(t -> !isDailyConsumption(t.counterparty))
            .filter(t -> !isSelfTransfer(t))
            .sorted((a, b) -> b.amount.abs().compareTo(a.amount.abs())) // 金额降序，大额优先占用进账
            .collect(Collectors.toList());
        if (largeOutflows.isEmpty()) return;
        
        // 2. 统计每笔出账被单锚点链匹配的次数（下游首步指向它）
        Map<Long, Integer> outflowMatchCount = new HashMap<>();
        for (FundPath p : fundPaths) {
            if (!p.isStitched()) continue;
            Transaction firstOut = findFirstTargetOutflow(p, targetName);
            if (firstOut != null) outflowMatchCount.merge(firstOut.id, 1, Integer::sum);
        }
        
        // 3. 触发归集：未被匹配（0次）或多锚点共享（≥2次，错配信号）
        List<Transaction> toPool = largeOutflows.stream()
            .filter(t -> outflowMatchCount.getOrDefault(t.id, 0) != 1)
            .collect(Collectors.toList());
        if (toPool.isEmpty()) return;
        
        // 4. 逐个归集
        Set<Long> usedIncomeIds = new HashSet<>();
        Set<Long> pooledOutflowIds = new HashSet<>();
        List<FundPath> pooledPaths = new ArrayList<>();
        for (Transaction outflow : toPool) {
            if (shouldStop()) break;
            BigDecimal outflowAmt = outflow.amount.abs();
            
            // 4a. 候选进账：出账前72小时内本人进账，≥max(5万, 出账×5%)，排除已用
            BigDecimal minIncome = outflowAmt.multiply(new BigDecimal("0.05"));
            if (minIncome.compareTo(new BigDecimal("50000")) < 0) minIncome = new BigDecimal("50000");
            final BigDecimal minIncomeFinal = minIncome;
            List<Transaction> candidates = allRelated.stream()
                .filter(t -> "进".equals(t.debitCredit))
                .filter(t -> t.amount != null && t.amount.abs().compareTo(minIncomeFinal) >= 0)
                .filter(t -> t.time != null && outflow.time != null && t.time.isBefore(outflow.time))
                .filter(t -> daysBetween(t.time, outflow.time) <= 3) // 72小时汇聚窗口
                .filter(t -> !isSystemAutoTransaction(t.tradeType))
                .filter(t -> !isSystemCounterparty(t.counterparty))
                .filter(t -> !isDailyConsumption(t.counterparty))
                .filter(t -> !isSelfTransfer(t))
                .filter(t -> !usedIncomeIds.contains(t.id))
                .sorted((a, b) -> b.amount.abs().compareTo(a.amount.abs())) // 大额在前，利于组合剪枝
                .collect(Collectors.toList());
            
            // 4b. 子集和组合归集（误差≤5%）
            List<Transaction> combo = findSumCombination(candidates, outflowAmt, 0.05);
            if (combo != null && !combo.isEmpty()) {
                FundPath pooled = buildPooledPath(targetName, combo, outflow, true);
                pooledPaths.add(pooled);
                pooledOutflowIds.add(outflow.id);
                for (Transaction t : combo) usedIncomeIds.add(t.id);
                logger.debug("[资金池] 出账 " + outflowAmt + " 归集成功: " + combo.size() + " 笔进账组合");
                continue;
            }
            
            // 4c. 余额归集：出账前余额 = 出账后余额 + 出账金额，覆盖出账×95%即视为池内资金
            BigDecimal balanceBefore = null;
            if (outflow.balance != null) {
                balanceBefore = outflow.balance.add(outflowAmt);
            }
            if (balanceBefore != null && balanceBefore.compareTo(outflowAmt.multiply(new BigDecimal("0.95"))) >= 0) {
                // 窗口内未用进账一并展示为池内成分（不参与守恒，仅提示余额构成）
                FundPath pooled = buildPooledPath(targetName, candidates, outflow, false);
                pooledPaths.add(pooled);
                pooledOutflowIds.add(outflow.id);
                // 已展示的池内成分标记占用，避免后续出账重复展示
                for (Transaction t : candidates) usedIncomeIds.add(t.id);
                logger.debug("[资金池] 出账 " + outflowAmt + " 组合无解，按既有余额归集（出账前余额 " + balanceBefore + "）");
            } else {
                logger.debug("[资金池] 出账 " + outflowAmt + " 组合无解且余额不足，放弃归集");
            }
        }
        if (pooledPaths.isEmpty()) return;
        
        // 5. 去重：单锚点链下游首步被归集出账覆盖 → 上游有外延且未被其他链覆盖时截断保留，否则整链丢弃
        //    覆盖判断：已保留链的步骤序列以截断上游段为前缀 → 上游来源信息已由其他链展示，截断链属重复
        List<FundPath> retained = new ArrayList<>();
        List<List<Long>> keptStepIdSeqs = new ArrayList<>();
        for (FundPath p : fundPaths) {
            if (!p.isStitched()) { retained.add(p); keptStepIdSeqs.add(stepIdsOf(p)); continue; }
            Transaction firstOut = findFirstTargetOutflow(p, targetName);
            if (firstOut == null || !pooledOutflowIds.contains(firstOut.id)) {
                retained.add(p);
                keptStepIdSeqs.add(stepIdsOf(p));
                continue;
            }
            int idx = -1;
            for (int i = 0; i < p.getSteps().size(); i++) {
                if (p.getSteps().get(i).id == firstOut.id) { idx = i; break; }
            }
            if (idx <= 1) continue; // 只有锚点本身：整链丢弃（进账已在汇聚链中体现）
            // 上游有外延：检查上游段是否已被其他保留链覆盖（同一上游多分支时只保留一条）
            List<Long> upIds = new ArrayList<>();
            for (int i = 0; i < idx; i++) upIds.add(p.getSteps().get(i).id);
            if (isPrefixCovered(upIds, keptStepIdSeqs)) {
                logger.debug("[资金池] 截断上游段已被其他链覆盖，丢弃重复链");
                continue;
            }
            FundPath upstream = new FundPath();
            for (int i = 0; i < idx; i++) upstream.addStep(p.getSteps().get(i));
            upstream.setDirection("反向");
            upstream.setTargetPerson(targetName);
            // 继承原链上游信息：锚点金额与上游断链原因（截断仅移除下游支出段）
            upstream.setAnchorAmount(p.getAnchorAmount());
            upstream.setUpstreamTerminationReason(p.getUpstreamTerminationReason());
            upstream.setDownstreamTerminationReason("下游支出已归集至汇聚链");
            retained.add(upstream);
            keptStepIdSeqs.add(upIds);
            logger.debug("[资金池] 单锚点链截断保留上游链（" + idx + " 步）");
        }
        fundPaths = new ArrayList<>(retained);
        fundPaths.addAll(pooledPaths);
        logger.info("[资金池] 归集完成：新增汇聚链 " + pooledPaths.size() + " 条，当前总链数 " + fundPaths.size());
    }

    /** 路径的步骤ID序列（用于截断链上游段的重复覆盖判断） */
    private static List<Long> stepIdsOf(FundPath p) {
        List<Long> ids = new ArrayList<>();
        for (Transaction t : p.getSteps()) ids.add(t.id);
        return ids;
    }

    /** 判断 upIds 序列是否为某条已保留链步骤序列的前缀（即上游来源信息已展示） */
    private static boolean isPrefixCovered(List<Long> upIds, List<List<Long>> keptStepIdSeqs) {
        for (List<Long> kept : keptStepIdSeqs) {
            if (kept.size() < upIds.size()) continue;
            boolean prefix = true;
            for (int i = 0; i < upIds.size(); i++) {
                // Long 对象必须按值比较，!= 引用比较会让前缀覆盖判断恒失效
                if (!Objects.equals(kept.get(i), upIds.get(i))) { prefix = false; break; }
            }
            if (prefix) return true;
        }
        return false;
    }

    /** 查找缝合链中目标人员的第一笔出账（下游首步） */
    private Transaction findFirstTargetOutflow(FundPath path, String targetName) {
        for (Transaction t : path.getSteps()) {
            if (targetName.equals(t.name) && "出".equals(t.debitCredit)) return t;
        }
        return null;
    }

    /**
     * 子集和组合搜索：在候选进账中找组合，使总额与目标出账误差≤tolerance
     * 候选数>15时返回null（组合爆炸保护，由调用方降级余额归集）
     * 提前找到精确匹配（diff==0）立即返回，不再遍历剩余组合
     */
    private List<Transaction> findSumCombination(List<Transaction> candidates, BigDecimal target, double tolerance) {
        if (candidates == null || candidates.isEmpty() || target == null || target.compareTo(BigDecimal.ZERO) <= 0) return null;
        if (candidates.size() > 15) return null;

        double[] vals = new double[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            vals[i] = candidates.get(i).amount.abs().doubleValue();
        }
        double targetD = target.doubleValue();
        double lower = targetD * (1 - tolerance);
        double upper = targetD * (1 + tolerance);

        int bestMask = -1;
        double bestDiff = Double.MAX_VALUE;
        int n = candidates.size();
        // 倒序遍历：优先尝试大额组合，更容易早停
        for (int mask = (1 << n) - 1; mask >= 1; mask--) {
            double sum = 0;
            for (int i = 0; i < n; i++) {
                if ((mask & (1 << i)) != 0) sum += vals[i];
                if (sum > upper) break; // 提前剪枝：已超上限就不用加剩余了
            }
            if (sum < lower || sum > upper) continue;
            double diff = Math.abs(sum - targetD);
            if (diff < bestDiff) {
                bestDiff = diff;
                bestMask = mask;
                if (bestDiff < 0.001) break; // 精确匹配，早停
            }
        }
        if (bestMask < 0) return null;
        List<Transaction> result = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if ((bestMask & (1 << i)) != 0) result.add(candidates.get(i));
        }
        return result;
    }

    /** 构建资金池汇聚链 */
    private FundPath buildPooledPath(String targetName, List<Transaction> incomes, Transaction outflow, boolean fromCombo) {
        FundPath pooled = new FundPath();
        List<Transaction> steps = new ArrayList<>(incomes);
        steps.sort((a, b) -> a.time.compareTo(b.time)); // 进账时间升序
        steps.add(outflow);
        for (Transaction s : steps) pooled.addStep(s);
        
        pooled.setStitched(true);
        pooled.setPooled(true);
        pooled.setDirection("正向");
        pooled.setTargetPerson(targetName);
        
        BigDecimal outflowAmt = outflow.amount != null ? outflow.amount.abs() : BigDecimal.ZERO;
        
        // 来源描述：组合版逐笔列出，余额版显示既有余额
        StringBuilder src = new StringBuilder();
        if (fromCombo && !incomes.isEmpty()) {
            for (int i = 0; i < incomes.size(); i++) {
                Transaction t = incomes.get(i);
                if (i > 0) src.append(" + ");
                String cp = (t.counterparty != null && !t.counterparty.trim().isEmpty() && !"-".equals(t.counterparty.trim()))
                        ? t.counterparty.trim() : "未知";
                src.append(cp).append("(").append(poolAmountText(t.amount)).append(")");
            }
        } else {
            src.append("既有余额");
            if (outflow.balance != null) {
                src.append("(").append(poolAmountText(outflow.balance.add(outflowAmt))).append(")");
            }
            if (!incomes.isEmpty()) {
                // 池内成分提示：窗口内未参与组合的进账仍属于余额构成（不参与守恒）
                src.append("[含");
                int showCount = Math.min(incomes.size(), 3);
                for (int i = 0; i < showCount; i++) {
                    Transaction t = incomes.get(i);
                    if (i > 0) src.append("、");
                    String cp = (t.counterparty != null && !t.counterparty.trim().isEmpty() && !"-".equals(t.counterparty.trim()))
                            ? t.counterparty.trim() : "未知";
                    src.append(cp).append("(").append(poolAmountText(t.amount)).append(")");
                }
                if (incomes.size() > showCount) src.append("等");
                src.append("]");
            }
        }
        pooled.setPooledSourceDesc(src.toString());
        
        // 去向描述：对方名称为空用摘要兜底（tradeType 实际解析自摘要列）
        String targetNode = (outflow.counterparty != null && !outflow.counterparty.trim().isEmpty() && !"-".equals(outflow.counterparty.trim()))
                ? outflow.counterparty.trim()
                : ((outflow.tradeType != null && !outflow.tradeType.trim().isEmpty()) ? outflow.tradeType.trim() : "未知");
        pooled.setPooledTargetDesc(targetNode + "(" + poolAmountText(outflow.amount) + ")");
        
        // 金额：上游=组合总额（余额归集时显示出账金额），下游=出账金额
        BigDecimal totalIn = BigDecimal.ZERO;
        for (Transaction t : incomes) totalIn = totalIn.add(t.amount.abs());
        pooled.setAnchorAmount(fromCombo && !incomes.isEmpty() ? totalIn : outflowAmt);
        pooled.setOutflowAmount(outflowAmt);
        
        // 断链提示：组合中对方不在线索数据的需调取流水
        List<String> needFetch = new ArrayList<>();
        for (Transaction t : incomes) {
            if (t.counterparty != null && !t.counterparty.trim().isEmpty() && !"-".equals(t.counterparty.trim())
                    && !transactionMap.containsKey(t.counterparty.trim())) {
                needFetch.add(t.counterparty.trim() + "(" + poolAmountText(t.amount) + ")");
            }
        }
        if (!needFetch.isEmpty()) {
            pooled.setUpstreamTerminationReason("归集来源需调取流水：" + String.join("、", needFetch));
        }
        if (outflow.counterparty == null || outflow.counterparty.trim().isEmpty() || "-".equals(outflow.counterparty.trim())) {
            String extra = (outflow.tradeType != null && !outflow.tradeType.trim().isEmpty())
                    ? "（" + outflow.tradeType.trim() + "）" : "";
            pooled.setDownstreamTerminationReason("交易对方为空" + extra);
        }
        return pooled;
    }

    /** 金额展示文本：万级显示"XX.XX万"，否则显示原值 */
    private String poolAmountText(BigDecimal amount) {
        if (amount == null) return "0";
        double value = amount.abs().doubleValue();
        if (value >= 10000) {
            return String.format("%.2f万", value / 10000);
        }
        return amount.abs().toPlainString();
    }
    
    /**
     * 检查是否应该停止分析
     */
    // 路径数量上限，防止路径爆炸。
    // 该上限是"每个主体一次分析"的上限：过低（原 500）会让链多的大主体都被截到同一个数，
    // 导致"资金流向追踪"顶部 KPI 看起来像全量统计、切换主体不变。2000 可覆盖常见企业主体，
    // 同时仍受 MAX_EXECUTION_TIME_MS 超时保护。
    private static final int MAX_PATHS = 2000;
    
    private boolean shouldStop() {
        if (isStopped) return true;
        
        // 检查超时
        if (System.currentTimeMillis() - startTime > MAX_EXECUTION_TIME_MS) {
            isStopped = true;
            logger.warn("分析超时，已停止追踪");
            return true;
        }
        
        // 检查路径数量上限
        if (fundPaths.size() >= MAX_PATHS) {
            isStopped = true;
            logger.warn("路径数量达到上限 " + MAX_PATHS + "，已停止追踪");
            return true;
        }
        
        return false;
    }
    
    /**
     * 评估路径风险评分
     * 基于办案经验，综合评估资金路径的风险程度
     */
    private void evaluatePathRisk(FundPath path) {
        path.clearRiskReasons();
        PathRiskScorer.PathRiskResult result = PathRiskScorer.score(path);
        path.setRiskScore(result.getScore());
        path.setRiskLevel(result.getLevel());
        // 将原因字符串拆分为列表
        String reasons = result.getReasons();
        if (reasons != null && !reasons.isEmpty()) {
            for (String r : reasons.split("；")) {
                if (!r.trim().isEmpty()) {
                    path.addRiskReason(r.trim());
                }
            }
        }
        // 计算路径优先级评分
        path.setPathScore(calculatePathScore(path));
        logger.debug("路径风险评估: 评分=" + result.getScore() + ", 等级=" + result.getLevel() + ", 优先级=" + path.getPathScore());
    }
    
    /**
     * 计算路径优先级评分（用于排序）
     * 评分维度：金额(40%)、速度(30%)、路径长度(15%)、风险分(15%)
     */
    private double calculatePathScore(FundPath path) {
        if (path.getSteps().isEmpty()) return 0;
        
        // 1. 金额得分（对数缩放，万为单位）：1万≈10分，10万≈20分，100万≈30分，1000万≈40分
        double amountWan = path.getTotalAmount().doubleValue() / 10000.0;
        double amountScore = Math.min(Math.log10(amountWan + 1) * 10, 40);
        
        // 2. 速度得分：路径时间跨度越短得分越高，24小时内满分30分，7天内递减
        double speedScore = 0;
        if (path.getSteps().size() >= 2) {
            LocalDateTime startTime = path.getSteps().get(0).time;
            LocalDateTime endTime = path.getSteps().get(path.getSteps().size() - 1).time;
            if (startTime != null && endTime != null) {
                long hours = Math.abs(java.time.Duration.between(startTime, endTime).toHours());
                if (hours <= 24) {
                    speedScore = 30;
                } else if (hours <= 72) {
                    speedScore = 25 - (hours - 24) * 0.1; // 1-3天：25~22.8分
                } else if (hours <= 168) {
                    speedScore = 20 - (hours - 72) * 0.05; // 3-7天：20~18.2分
                } else {
                    speedScore = Math.max(0, 15 - (hours - 168) * 0.02); // 7天以上递减
                }
            }
        } else {
            speedScore = 10; // 单步路径给基础分
        }
        
        // 3. 路径长度得分：多步路径得分更高，每步5分，上限15分
        double lengthScore = Math.min(path.getSteps().size() * 5, 15);
        
        // 4. 风险分加成：风险评分的15%
        double riskBonus = path.getRiskScore() * 0.15;
        
        return amountScore + speedScore + lengthScore + riskBonus;
    }
    
    /**
     * 递归追踪资金路径（统一引擎）
     * @param current 当前交易
     * @param path 当前路径
     * @param maxDepth 最大追踪深度
     * @param depth 当前深度
     * @param isForward 是否正向追踪（true=正向追踪，false=反向追溯）
     */
    private void tracePath(Transaction current, FundPath path, int maxDepth, int depth, boolean isForward) {
        // 检查是否应该停止
        if (shouldStop()) {
            return;
        }
        
        // 移除路径签名去重：数据已去重，不同起始交易应独立追踪
        // （原逻辑会导致同一起点不同金额的路径被误杀）
        
        // 检查深度限制
        if (depth > maxDepth) {
            path.setTerminationReason("达到最大追踪深度");
            currentPathResults.add(path);
            return;
        }
        
        try {
            String counterparty = current.counterparty;
            
            // 判断是否需要查找同一人物的后续支出（而非找对方的后续交易）
            // 仅"正向 + 进账"触发：钱到了本人账户，看本人后续怎么花。
            // 买理财等出账交易不触发——钱已付给基金公司（对方无流水），链路应终止，
            // 否则会跳回本人把一笔笔买基金串成 A→基金→A→基金 的无连贯链条。
            boolean needSamePersonOutflows = false;
            String traceReason = "";

            if (isForward && "进".equals(current.debitCredit)) {
                needSamePersonOutflows = true;
                traceReason = "进账交易，查找本人后续支出";
            }
            
            if (needSamePersonOutflows) {
                logger.debug("[tracePath] " + traceReason);
                currentPathResults.add(path);

                String personName = current.name;
                LocalDateTime currentTime = current.time;
                List<Transaction> personOtherTransactions = transactionMap.getOrDefault(personName, new ArrayList<>());

                List<Transaction> subsequentOutflows = personOtherTransactions.stream()
                    .filter(t -> t.id != current.id)
                    .filter(t -> "出".equals(t.debitCredit))
                    // 对方名称为空的出账（刷卡消费、取现等）同样纳入：钱已花出，去向由摘要/断链提示补充
                    .filter(t -> !isSystemAutoTransaction(t.tradeType))
                    .filter(t -> !isSystemCounterparty(t.counterparty))
                    .filter(t -> !isDailyConsumption(t.counterparty))
                    .filter(t -> !isSelfTransfer(t))
                    .filter(t -> t.amount.compareTo(new BigDecimal("5000")) >= 0)
                    .filter(t -> currentTime != null && t.time != null && t.time.isAfter(currentTime))
                    // 时间窗口：后续支出限定在30天内，防止跨数月/数年的无关支出被串入（如买理财1年后买房）
                    .filter(t -> currentTime != null && t.time != null && daysBetween(currentTime, t.time) <= trackWindowDays)
                    .sorted((a, b) -> a.time.compareTo(b.time))
                    .collect(Collectors.toList());

                if (!subsequentOutflows.isEmpty()) {
                    // 多笔分叉：一笔大额进账可能分多笔转出，对所有金额匹配的支出分别追踪去向，
                    // 避免只追踪时间最近一笔而遗漏其他去向（受 MAX_PATHS 上限保护不会爆炸）。
                    // 先按 findBestMatch 口径筛选出金额守恒范围内的候选，时间升序逐条分叉。
                    BigDecimal curAmt = current.amount.abs();
                    List<Transaction> matchedOutflows = subsequentOutflows.stream()
                        .filter(t -> t.amount != null)
                        .filter(t -> {
                            BigDecimal r = t.amount.abs().divide(curAmt, 4, RoundingMode.HALF_UP);
                            return r.compareTo(new BigDecimal("0.3")) >= 0 && r.compareTo(new BigDecimal("2.0")) <= 0;
                        })
                        .collect(Collectors.toList());
                    if (matchedOutflows.isEmpty()) matchedOutflows = subsequentOutflows; // 守恒范围内无候选则用全部，由findBestMatch回退
                    Transaction bestOutflow = findBestMatch(matchedOutflows, current);
                    if (bestOutflow != null) {
                        // 以最佳匹配为主干（对方无流水也保留，可能是唯一能追踪到下游的）
                        Set<Long> branched = new HashSet<>();
                        branched.add(bestOutflow.id);
                        traceOutflowBranch(bestOutflow, path, maxDepth, depth, isForward);

                        // 额外出账候选：按"与锚点金额差"升序排列，累计出账金额不超过锚点的2倍
                        // （一笔进账不可能同时"变成"远超其金额的多笔出账，超出2倍视为其他独立资金链）
                        // 同时只开给对方在线索数据中的，避免产生"锚点+出账"两步死胡同链
                        List<Transaction> sortedByDiff = new ArrayList<>(matchedOutflows);
                        sortedByDiff.sort((a, b) -> {
                            BigDecimal da = a.amount.abs().subtract(curAmt).abs();
                            BigDecimal db = b.amount.abs().subtract(curAmt).abs();
                            return da.compareTo(db);
                        });
                        double accumulated = bestOutflow.amount.abs().doubleValue();
                        double maxAccumulated = curAmt.doubleValue() * 2.0;
                        for (Transaction t : sortedByDiff) {
                            if (branched.contains(t.id)) continue;
                            BigDecimal diff = t.amount.abs().subtract(curAmt).abs();
                            if (diff.compareTo(curAmt.multiply(new BigDecimal("0.5"))) > 0) continue;
                            // t.counterpartyAccount 已标准化
                            String cpAcct = t.counterpartyAccount;
                            String cpName = t.counterparty != null ? t.counterparty.trim() : "";
                            boolean cpInData = (cpAcct != null && !cpAcct.isEmpty()
                                    && accountTransactionMap.containsKey(cpAcct))
                                    || (!cpName.isEmpty() && transactionMap.containsKey(cpName));
                            if (!cpInData) continue;
                            double newAccumulated = accumulated + t.amount.abs().doubleValue();
                            if (newAccumulated > maxAccumulated) continue; // 累计超2倍视为独立资金链，不再分叉
                            accumulated = newAccumulated;
                            branched.add(t.id);
                            traceOutflowBranch(t, path, maxDepth, depth, isForward);
                        }
                    } else {
                        logger.debug("[tracePath] " + personName + " " + trackWindowDays + "天窗口内无金额匹配的后续支出，路径到此结束");
                        path.setTerminationReason("本主体" + trackWindowDays + "天内无金额匹配的后续支出（资金留存）");
                    }
                } else {
                    logger.debug("[tracePath] " + personName + " " + trackWindowDays + "天内无其他支出交易，路径到此结束");
                    path.setTerminationReason("本主体" + trackWindowDays + "天内无其他支出交易（资金留存）");
                }
                return;
            }
            
            // 如果交易对方为空或空白或"-"，无法继续追踪，但保留已有路径（附摘要/交易类型信息供排查）
            if (counterparty == null || counterparty.trim().isEmpty() || "-".equals(counterparty.trim())) {
                logger.debug("交易对方为空，路径终止");
                String extra = (current.tradeType != null && !current.tradeType.trim().isEmpty())
                        ? "（" + current.tradeType.trim() + "）" : "";
                path.setTerminationReason("交易对方为空" + extra);
                currentPathResults.add(path);
                return;
            }
            
            // 循环检测基于起始账号集合（startAccountSet），而非 visited 集合
            // 自转账已在数据准备阶段过滤，这里只需要检查真正的循环路径

            // 获取当前交易对方账号（已在 buildTransactionMap 标准化去空格）
            final String counterpartyAccount = current.counterpartyAccount;

            // 同一账号在路径中多次出现是正常的（A↔B来回转账），由maxDepth限制深度
        
        // 获取交易对方作为发起方的所有交易（优先按账号匹配）
        List<Transaction> counterpartyTransactions = new ArrayList<>();
        
        // 优先按账号匹配：用交易对方账号去匹配查询卡号
        // 账号连续性验证：优先主账号匹配，其次曾用账号匹配
        // 关键修复：对方账号可能是曾用账号，需要反查出当前主账号再查主账号的全部交易
        if (counterpartyAccount != null && !counterpartyAccount.trim().isEmpty()) {
            String cpAccount = counterpartyAccount.trim();
            
            // 收集所有需要查询的账号：对方账号本身 + 对方账号作为曾用账号对应的当前主账号
            Set<String> lookupAccounts = new LinkedHashSet<>();
            lookupAccounts.add(cpAccount);
            Set<String> currentAccounts = previousToCurrentAccountMap.get(cpAccount);
            if (currentAccounts != null && !currentAccounts.isEmpty()) {
                lookupAccounts.addAll(currentAccounts);
                logger.debug("[tracePath] depth=" + depth + ", 曾用账号 " + cpAccount + " 反查出当前主账号: " + currentAccounts);
            }
            
            logger.debug("[tracePath] depth=" + depth + ", current=" + current.name + "→" + current.counterparty + 
                ", 对方账号=" + cpAccount + ", 查询账号集合=" + lookupAccounts);
            
            // 汇总所有查询账号下的交易（按交易ID去重，避免同一笔交易被多个账号索引重复返回）
            Set<Long> seenIds = new HashSet<>();
            List<Transaction> rawList = new ArrayList<>();
            for (String key : lookupAccounts) {
                if (accountTransactionMap.containsKey(key)) {
                    for (Transaction t : accountTransactionMap.get(key)) {
                        if (seenIds.add(t.id)) {
                            rawList.add(t);
                        }
                    }
                }
            }
            
            if (!rawList.isEmpty()) {
                logger.debug("[tracePath] 账号 " + cpAccount + "（含反查）原始交易数: " + rawList.size());
                for (int i = 0; i < Math.min(5, rawList.size()); i++) {
                    Transaction t = rawList.get(i);
                    logger.debug("[tracePath]   原始交易[" + i + "]: name=" + t.name + ", account=" + t.account + 
                        ", debitCredit=" + t.debitCredit + ", counterparty=" + t.counterparty + ", amount=" + t.amount);
                }
                final String cpAccountFinal = cpAccount;
                counterpartyTransactions = rawList.stream()
                    .filter(t -> t.name != null && !t.name.trim().isEmpty())
                    .filter(t -> {
                        // 验证name连续性：交易的name应该等于当前交易的counterparty
                        if (counterparty != null && !counterparty.trim().isEmpty() && !"-".equals(counterparty.trim())) {
                            if (!t.name.contains(counterparty.trim()) && !counterparty.trim().contains(t.name)) {
                                logger.debug("[tracePath] name不匹配: 交易name=" + t.name + ", 期望counterparty=" + counterparty + ", 跳过");
                                return false;
                            }
                        }
                        // 账号或本方卡号匹配（双列匹配）
                        if (matchesAccount(t, cpAccountFinal)) {
                            return true;
                        }
                        // 曾用账号匹配
                        if (t.previousAccounts != null && t.previousAccounts.contains(cpAccountFinal)) {
                            t.isPreviousAccountTransition = true;
                            t.previousTransitionNewAccount = t.account != null ? t.account.trim() : null; // 直接从查询卡号列取当前账号
                            return true;
                        }
                        return false;
                    })
                    .collect(Collectors.toList());
                logger.debug("[tracePath] 账号匹配后交易数: " + counterpartyTransactions.size());
                
                // 清除未入选交易的曾用账号跳跃标记，防止共享交易对象上的标记泄漏到其他路径步骤
                Set<Transaction> selected = Collections.newSetFromMap(new IdentityHashMap<>());
                selected.addAll(counterpartyTransactions);
                for (Transaction t : rawList) {
                    if (!selected.contains(t) && t.isPreviousAccountTransition) {
                        t.isPreviousAccountTransition = false;
                        t.previousTransitionNewAccount = null;
                    }
                }
            } else {
                logger.debug("[tracePath] 账号 " + cpAccount + "（及反查主账号）不在accountTransactionMap中（共 " + accountTransactionMap.size() + " 个索引键）");
            }
        }
        
        // 不回退到名称匹配，因为名称匹配无法保证账号连续性
        // 如果账号匹配为空，说明交易对方没有以该账号发起的交易，路径终止
        
        // 如果交易对方没有任何匹配的交易，尝试理财过桥配对（Level 2）
        // 借鉴汇总流水单笔追踪：按产品代码配对本人申购↔赎回，穿透理财平台无流水的断点
        if (counterpartyTransactions.isEmpty()) {
            Transaction wealthBridge = matchWealthBridge(current, isForward);
            if (wealthBridge != null) {
                logger.debug("[tracePath] Level2 理财过桥配对成功: " + current.name + " " + current.debitCredit
                        + current.amount + " ↔ " + wealthBridge.debitCredit + wealthBridge.amount);
                FundPath newPath = new FundPath(path);
                newPath.addStep(wealthBridge);
                tracePath(wealthBridge, newPath, maxDepth, depth + 1, isForward);
                return;
            }
            String reason;
            if (counterpartyAccount == null || counterpartyAccount.trim().isEmpty()) {
                reason = "对方账号为空，无法跨账户追踪";
            } else {
                reason = "对方【" + counterparty + "】不在线索数据中，需调取其流水";
            }
            logger.debug("交易对方 [" + counterparty + "] 账号匹配为空，路径终止 (depth=" + depth + ")，原因: " + reason);
            path.setTerminationReason(reason);
            currentPathResults.add(path);
            return;
        }
        
        logger.debug("[tracePath] 找到对方 [" + counterparty + "] 交易 " + counterpartyTransactions.size() + " 条");
        
        // 筛选：根据追踪方向选择交易类型和时间条件
        final LocalDateTime currentTime = current.time;
        final long currentId = current.id;
        final BigDecimal currentAmount = current.amount;
        
        // 收集候选交易（方向+时间+基本过滤）
        List<Transaction> candidates = counterpartyTransactions.stream()
            .filter(t -> t.id != currentId)
            .filter(t -> isForward ? "出".equals(t.debitCredit) : "进".equals(t.debitCredit))
            .filter(t -> {
                if (currentTime == null) return false;
                if (isForward) return t.time != null && t.time.isAfter(currentTime);
                else return t.time != null && t.time.isBefore(currentTime);
            })
            .filter(t -> !isSystemAutoTransaction(t.tradeType))
            .filter(t -> !isCashWithdrawal(t))
            .filter(t -> !isSystemCounterparty(t.counterparty))
            .filter(t -> !isDailyConsumption(t.counterparty))
            .filter(t -> t.counterparty != null && !isSelfTransfer(t))
            .filter(t -> daysBetween(currentTime, t.time) <= trackWindowDays) // 追踪时间窗口
            .collect(Collectors.toList());
        
        // 时间优先匹配：在金额容差范围内取时间最近的，时间相同取金额最接近
        Transaction bestMatch = findBestMatch(candidates, current);
        
        if (bestMatch == null) {
            // 匹配失败，路径到此终止
            String reason = candidates.isEmpty()
                    ? trackWindowDays + "天窗口内无符合条件的后续交易"
                    : trackWindowDays + "天窗口内金额不匹配（含容差）";
            path.setTerminationReason(reason);
            currentPathResults.add(path);
            return;
        }
        
        List<Transaction> mergedTransactions = Collections.singletonList(bestMatch);
        // 路径起点账号集合（含曾用账号）：用于循环路径检测
        // 规则：仅当资金回流到起始账号时才标记为循环路径，基于账号而非姓名
        Set<String> startAccountSet = new HashSet<>();
        if (!path.getSteps().isEmpty()) {
            Transaction startTx = path.getSteps().get(0);
            if (startTx.account != null && !startTx.account.isEmpty()) {
                startAccountSet.add(startTx.account); // 已标准化
            }
            if (startTx.previousAccounts != null) {
                for (String acc : startTx.previousAccounts) {
                    startAccountSet.add(acc); // 已标准化
                }
            }
        }
        for (Transaction next : mergedTransactions) {
            // 数据已去重，不再做路径签名去重，不同起始交易独立追踪

            FundPath newPath = new FundPath(path);
            newPath.addStep(next);

            // 循环路径检测：资金回流到起始账号才标记（next.counterpartyAccount 已标准化）
            String nextCpAccount = next.counterpartyAccount;
            if (nextCpAccount != null && !nextCpAccount.isEmpty()
                    && startAccountSet.contains(nextCpAccount)) {
                newPath.setCircular(true);
                newPath.setTerminationReason("资金回流形成闭环");
                logger.debug("[tracePath] 检测到循环路径：资金回流到起始账号 " + nextCpAccount
                        + " (depth=" + depth + ")");
                // 形成闭环，终止该分支避免无限递归
                currentPathResults.add(newPath);
                continue;
            }

            // 疑似回流检测：路径终点向起点方向的任意账号转账（非起点本身）也标记
            // 用于辅助调查人员识别资金回流迹象，不加分仅提示
            if (nextCpAccount != null && !nextCpAccount.isEmpty()
                    && !startAccountSet.contains(nextCpAccount)
                    && isSuspectedBackflow(nextCpAccount, path)) {
                newPath.setSuspectedBackflow(true);
                logger.debug("[tracePath] 疑似回流：对方账号 " + nextCpAccount
                        + " 出现在路径中间节点 (depth=" + depth + ")");
            }

            tracePath(next, newPath, maxDepth, depth + 1, isForward);
            }
        } catch (Exception e) {
            logger.warn("资金路径追踪异常: " + e.getMessage(), e);
            path.setTerminationReason("追踪异常终止");
            currentPathResults.add(path);
        }
    }

    /**
     * 疑似回流检测：检查对方账号是否出现在路径的中间节点账号中
     * 路径 A→B→C，若 next 对方账号等于中间节点 B 的账号（或其曾用账号），
     * 说明资金回流到路径中间节点，标记"疑似回流"辅助调查（不加分仅提示）
     */
    private boolean isSuspectedBackflow(String cpAccount, FundPath path) {
        if (cpAccount == null || path == null || path.getSteps().size() < 2) {
            return false;
        }
        // 跳过起点（index 0，已由循环检测处理），检查中间节点账号（账号已标准化，直接比较）
        for (int i = 1; i < path.getSteps().size(); i++) {
            Transaction step = path.getSteps().get(i);
            if (step.account != null && cpAccount.equals(step.account)) return true;
            if (step.previousAccounts != null) {
                for (String acc : step.previousAccounts) {
                    if (cpAccount.equals(acc)) return true;
                }
            }
        }
        return false;
    }

    /**
     * 判断是否自转账（自己给自己转账）
     * 优先基于账号比较（同人不同名/同名不同人都能正确识别），账号缺失时回退用姓名
     * 规则：循环路径判定应基于账号而非姓名
     */
    /**
     * Level 2 理财过桥配对：Level 1 账号匹配落空（理财平台无流水）时触发。
     * 借鉴汇总流水单笔追踪的理财产品匹配：
     * - 正向 + 出账（本人买理财）→ 找本人后续同产品"进"账（赎回）
     * - 反向 + 进账（本人赎回）→ 找本人前序同产品"出"账（申购）
     * 配对条件：同名 + 同账号 + 方向相反 + 对方名称含同一产品代码 + 365天窗口 + 金额守恒（10%-500%）
     * 返回配对交易；无产品代码或不匹配返回 null。
     */
    private Transaction matchWealthBridge(Transaction current, boolean isForward) {
        if (current == null || current.name == null || current.counterparty == null) return null;
        
        // 触发场景判断（仅两个场景，其余 Level 1 已覆盖）
        String targetDebitCredit;
        if (isForward && "出".equals(current.debitCredit)) {
            targetDebitCredit = "进"; // 买理财 → 找赎回进账
        } else if (!isForward && "进".equals(current.debitCredit)) {
            targetDebitCredit = "出"; // 赎回 → 追溯申购出账
        } else {
            return null;
        }
        
        // 从对方名称提取产品代码（无产品代码不配对，防止把不同理财串成噪音链）
        String productCode = extractProductCode(current.counterparty);
        if (productCode.isEmpty()) return null;
        
        // 本人账号集合（account + card + 曾用账号），用于同账号校验
        Set<String> ownAccounts = new LinkedHashSet<>();
        if (current.account != null && !current.account.trim().isEmpty()) ownAccounts.add(current.account.trim().replaceAll("\\s+", ""));
        if (current.card != null && !current.card.trim().isEmpty()) ownAccounts.add(current.card.trim().replaceAll("\\s+", ""));
        if (current.previousAccounts != null) {
            for (String acc : current.previousAccounts) {
                ownAccounts.add(acc);
            }
        }
        
        // 本人全部交易中找配对候选
        List<Transaction> personTxns = transactionMap.getOrDefault(current.name, new ArrayList<>());
        List<Transaction> candidates = personTxns.stream()
            .filter(t -> t.id != current.id)
            .filter(t -> targetDebitCredit.equals(t.debitCredit))
            .filter(t -> t.counterparty != null && t.counterparty.contains(productCode))
            .filter(t -> isSameOwnAccount(t, ownAccounts))
            .filter(t -> current.time != null && t.time != null)
            .filter(t -> isForward ? t.time.isAfter(current.time) : t.time.isBefore(current.time))
            .filter(t -> daysBetween(current.time, t.time) <= 365) // 理财持有期可达数月/数年
            .filter(t -> {
                // 金额守恒：理财申购/赎回金额天然含收益差，只校验比例（10%-500%）
                if (current.amount == null || t.amount == null || current.amount.compareTo(BigDecimal.ZERO) == 0) return true;
                BigDecimal ratio = t.amount.abs().divide(current.amount.abs(), 4, RoundingMode.HALF_UP);
                return ratio.compareTo(new BigDecimal("0.1")) >= 0 && ratio.compareTo(new BigDecimal("5")) <= 0;
            })
            .sorted((a, b) -> isForward ? a.time.compareTo(b.time) : b.time.compareTo(a.time)) // 时间优先：正向取最近未来，反向取最近过去
            .collect(Collectors.toList());
        
        return candidates.isEmpty() ? null : candidates.get(0);
    }
    
    /**
     * 校验交易是否属于本人同一账户（account/card/曾用账号任一匹配）
     */
    private boolean isSameOwnAccount(Transaction t, Set<String> ownAccounts) {
        if (ownAccounts.isEmpty()) return true; // 无账号信息时宽松放行
        if (t.account != null && !t.account.trim().isEmpty()
                && ownAccounts.contains(t.account.trim().replaceAll("\\s+", ""))) return true;
        if (t.card != null && !t.card.trim().isEmpty()
                && ownAccounts.contains(t.card.trim().replaceAll("\\s+", ""))) return true;
        if (t.previousAccounts != null) {
            for (String acc : t.previousAccounts) {
                if (ownAccounts.contains(acc)) return true;
            }
        }
        return false;
    }
    
    /**
     * 从文本中提取产品代码：4位以上字母数字组合，取最长的（必须包含至少一个数字）
     * 支持 "JX072018QYHY03Y99产品实时赎回户"、"ZH072011001000Y01产品实时申购户" 等格式
     */
    private String extractProductCode(String text) {
        if (text == null || text.isEmpty()) return "";
        java.util.regex.Matcher m = PRODUCT_CODE_PATTERN.matcher(text);
        String longest = "";
        while (m.find()) {
            String token = m.group();
            // 产品代码必须包含至少一个数字（排除纯文字如"理财产品赎回"）
            boolean hasDigit = false;
            for (int i = 0; i < token.length(); i++) {
                if (Character.isDigit(token.charAt(i))) { hasDigit = true; break; }
            }
            if (!hasDigit) continue;
            if (token.length() > longest.length()) longest = token;
        }
        return longest;
    }
    
    private boolean isSelfTransfer(Transaction t) {
        // 比较前归一化去空格（buildTransactionMap 已处理，此处兜底防御）
        String acct = t.account != null ? t.account.replaceAll("\\s+", "") : "";
        String cpAcct = t.counterpartyAccount != null ? t.counterpartyAccount.replaceAll("\\s+", "") : "";
        if (!acct.isEmpty() && !cpAcct.isEmpty()) {
            return acct.equals(cpAcct);
        }
        // 账号缺失时回退到姓名比较。此方法在路径追踪/资金池归集中逐笔调用，
        // 缺账号的数据集会产生海量重复日志（曾刷出数百MB），降级为DEBUG仅排查时开启
        logger.debug("账号信息缺失，isSelfTransfer 回退到姓名比较：name=" + t.name
                + ", counterparty=" + t.counterparty + ", account=" + t.account
                + ", counterpartyAccount=" + t.counterpartyAccount);
        return t.name != null && t.name.equals(t.counterparty);
    }

    /**
     * 最佳匹配（两层策略，避免仅金额不连续就截断路径）：
     *   第一层（精确）：金额在当前的 50%~150%（50%容差）内，取时间最近，时间相同取金额最接近。
     *   第二层（回退）：金额在 30%~200% 守恒范围内（精确层未命中），取时间最近。
     * 两层均无命中才返回 null（金额离谱到守恒范围外才终止）。
     */
    private Transaction findBestMatch(List<Transaction> candidates, Transaction current) {
        if (candidates == null || candidates.isEmpty() || current == null || current.amount == null) return null;

        BigDecimal currentAmount = current.amount.abs();
        if (currentAmount.compareTo(BigDecimal.ZERO) == 0) return null;

        BigDecimal tolerance = currentAmount.multiply(TOLERANCE_50);
        BigDecimal lowerBound = currentAmount.multiply(RATIO_30);   // 30%守恒下限
        BigDecimal upperBound = currentAmount.multiply(RATIO_200);  // 200%守恒上限
        Transaction best = null;          // 精确层最佳
        BigDecimal bestDiff = null;
        LocalDateTime bestTime = null;
        Transaction fallback = null;      // 回退层（守恒范围内）时间最近
        LocalDateTime fallbackTime = null;

        for (Transaction t : candidates) {
            if (t.amount == null || t.time == null) continue;
            BigDecimal tAmount = t.amount.abs();

            // 金额守恒约束：30%-200%（同时作为回退层的过滤条件）
            if (tAmount.compareTo(lowerBound) < 0 || tAmount.compareTo(upperBound) > 0) continue;

            BigDecimal diff = tAmount.subtract(currentAmount).abs();
            boolean inTolerance = diff.compareTo(tolerance) <= 0;

            if (inTolerance) {
                // 精确层：时间最近，时间相同取金额最接近
                if (best == null || isCloserInTime(t.time, bestTime, current.time)
                        || (t.time.equals(bestTime) && diff.compareTo(bestDiff) < 0)) {
                    best = t;
                    bestDiff = diff;
                    bestTime = t.time;
                }
            } else {
                // 回退层：守恒范围内但容差外，仅取时间最近
                if (fallback == null || isCloserInTime(t.time, fallbackTime, current.time)) {
                    fallback = t;
                    fallbackTime = t.time;
                }
            }
        }
        // 精确层优先，否则回退到守恒范围内时间最近（保留路径供人工排查）
        return best != null ? best : fallback;
    }

    /** 判断 candidateTime 是否比 currentBestTime 更接近 currentTime（按绝对时间差） */
    private boolean isCloserInTime(LocalDateTime candidateTime, LocalDateTime currentBestTime, LocalDateTime currentTime) {
        if (currentBestTime == null) return true;
        if (candidateTime == null || currentTime == null) return false;
        long candidateDist = Math.abs(java.time.Duration.between(currentTime, candidateTime).toMillis());
        long bestDist = Math.abs(java.time.Duration.between(currentTime, currentBestTime).toMillis());
        return candidateDist < bestDist;
    }

    /** 进账后多笔转出分叉：以指定支出为起点继续递归追踪 */
    private void traceOutflowBranch(Transaction outflow, FundPath basePath, int maxDepth, int depth, boolean isForward) {
        FundPath newPath = new FundPath(basePath);
        newPath.addStep(outflow);
        tracePath(outflow, newPath, maxDepth, depth + 1, isForward);
    }


    /**
     * 创建合并交易对象
     */
    private Transaction createMergedTransaction(String name, String counterparty, List<Transaction> transactions) {
        BigDecimal totalAmount = transactions.stream()
            .map(t -> t.amount)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        
        LocalDateTime earliestTime = transactions.stream()
            .map(t -> t.time)
            .filter(t -> t != null)
            .min(LocalDateTime::compareTo)
            .orElse(null);
        LocalDateTime latestTime = transactions.stream()
            .map(t -> t.time)
            .filter(t -> t != null)
            .max(LocalDateTime::compareTo)
            .orElse(null);
        
        Transaction first = transactions.get(0);
        
        Set<String> allAccounts = new HashSet<>();
        Set<String> allPreviousAccounts = new HashSet<>();
        Set<String> allCounterpartyAccounts = new HashSet<>();
        // 按付款方/收款方分别收集开户行（避免不同方向交易的银行混淆）
        Set<String> senderBanks = new HashSet<>();   // 付款方开户行
        Set<String> receiverBanks = new HashSet<>();  // 收款方开户行
        
        for (Transaction t : transactions) {
            if (t.account != null && !t.account.trim().isEmpty()) {
                allAccounts.add(t.account.trim());
            }
            if (t.previousAccounts != null) {
                allPreviousAccounts.addAll(t.previousAccounts);
            }
            if (t.counterpartyAccount != null && !t.counterpartyAccount.trim().isEmpty()) {
                allCounterpartyAccounts.add(t.counterpartyAccount.trim());
            }
            // 根据交易方向确定付款方和收款方的开户行
            boolean isIncome = t.debitCredit != null && t.debitCredit.contains("进");
            if (isIncome) {
                // 收入：counterparty(付款方) → name(收款方)
                if (t.counterpartyBank != null && !t.counterpartyBank.trim().isEmpty()) {
                    senderBanks.add(t.counterpartyBank.trim());
                }
                if (t.accountBank != null && !t.accountBank.trim().isEmpty()) {
                    receiverBanks.add(t.accountBank.trim());
                }
            } else {
                // 支出：name(付款方) → counterparty(收款方)
                if (t.accountBank != null && !t.accountBank.trim().isEmpty()) {
                    senderBanks.add(t.accountBank.trim());
                }
                if (t.counterpartyBank != null && !t.counterpartyBank.trim().isEmpty()) {
                    receiverBanks.add(t.counterpartyBank.trim());
                }
            }
        }
        
        String mergedAccount = allAccounts.isEmpty() ? first.account : String.join(",", allAccounts);
        String mergedPreviousAccountsStr = allPreviousAccounts.isEmpty()
                ? String.join(",", first.previousAccounts)
                : String.join(",", allPreviousAccounts);
        String mergedCounterpartyAccount = allCounterpartyAccounts.isEmpty() ? first.counterpartyAccount : String.join(",", allCounterpartyAccounts);
        // 合并交易的 accountBank 存付款方开户行，counterpartyBank 存收款方开户行
        String mergedSenderBank = senderBanks.isEmpty() ? "" : String.join(",", senderBanks);
        String mergedReceiverBank = receiverBanks.isEmpty() ? "" : String.join(",", receiverBanks);
        
        Transaction merged = new Transaction(name, counterparty, totalAmount, 
            first.debitCredit, earliestTime, first.tradeType, 
            mergedAccount, mergedSenderBank, mergedPreviousAccountsStr, 
            mergedCounterpartyAccount, mergedReceiverBank);
        
        merged.isMerged = true;
        merged.mergedCount = transactions.size();
        merged.timeRangeStart = earliestTime;
        merged.timeRangeEnd = latestTime;
        merged.mergedSubTransactions = new ArrayList<>(transactions); // 保存原始子交易
        
        // 传播曾用账号跳跃标记和新账号
        boolean hasPrevTransition = false;
        Map<String, Integer> newAccCount = new LinkedHashMap<>();
        for (Transaction t : transactions) {
            if (t.isPreviousAccountTransition) {
                hasPrevTransition = true;
                String na = t.previousTransitionNewAccount;
                if (na != null && !na.trim().isEmpty()) {
                    newAccCount.merge(na.trim(), 1, Integer::sum);
                }
            }
        }
        if (hasPrevTransition) {
            merged.isPreviousAccountTransition = true;
            merged.previousTransitionNewAccount = newAccCount.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey).orElse(null);
            // 清除子交易上的标记，防止递归时泄漏到其他路径步骤
            for (Transaction t : transactions) {
                t.isPreviousAccountTransition = false;
                t.previousTransitionNewAccount = null;
            }
        }
        
        return merged;
    }

    /**
     * 构建交易映射表
     */
    private List<List<String>> lastBuiltData; // 缓存引用，避免重复构建
    private List<TransactionRecord> lastBuiltRecords; // 记录源缓存引用
    private List<TransactionRecord> recordSourceOverride; // 非空时索引改从强类型记录构建

    /**
     * 清除上一轮分析在共享交易对象上残留的曾用账号跳跃标记。
     * 同一分析器实例依次分析多个人员时，防止上一人的标记泄漏到下一人的路径判定中。
     */
    private void resetPreviousAccountFlags() {
        for (List<Transaction> list : transactionMap.values()) {
            for (Transaction t : list) {
                if (t.isPreviousAccountTransition) {
                    t.isPreviousAccountTransition = false;
                    t.previousTransitionNewAccount = null;
                }
            }
        }
    }

    /**
     * 从强类型交易记录直接构建索引并执行全链路追踪（与 analyzeFullChain(rawData) 完全等价，
     * 但跳过逐行字符串解析，供已持有 TransactionRecord 的调用方使用）
     */
    public List<FundPath> analyzeFullChainFromRecords(List<TransactionRecord> records, String targetName,
                                                      int maxDepth, BigDecimal anchorThreshold) {
        this.recordSourceOverride = records;
        try {
            return analyzeFullChain(null, targetName, maxDepth, anchorThreshold);
        } finally {
            this.recordSourceOverride = null;
        }
    }

    private void buildTransactionMap(List<List<String>> data) {
        if (data == null) {
            buildTransactionMapFromRecords(recordSourceOverride);
            return;
        }
        if (data == lastBuiltData && !transactionMap.isEmpty()) return;
        lastBuiltData = data;
        lastBuiltRecords = null;
        transactionMap.clear();
        accountTransactionMap.clear();

        for (List<String> row : data) {
            Transaction transaction = parseTransaction(row);
            if (transaction != null) {
                // 账号字段已在 parseTransaction 里标准化去空格，直接使用
                indexTransaction(transaction);
            }
        }
        finalizeTransactionIndex();
    }

    /** 从强类型记录构建索引：零字段复制，Transaction 直接包装原始 TransactionRecord */
    private void buildTransactionMapFromRecords(List<TransactionRecord> records) {
        if (records == null) return;
        if (records == lastBuiltRecords && !transactionMap.isEmpty()) return;
        transactionMap.clear();
        accountTransactionMap.clear();

        int seen = 0;
        for (TransactionRecord r : records) {
            // 切换主体时上一个后台任务会被 cancel(true)，这里定期响应中断，避免它继续占着 CPU 跑完
            // 中断时只建了一半索引：不更新缓存标记，下次同数据会全量重建，避免复用不完整索引
            if ((++seen & 0x1FFF) == 0 && Thread.currentThread().isInterrupted()) return;
            if (r == null || r.amount == null) continue;
            // 直接包装——字段零复制，引用 TransactionRecord 的不可变 String/BigDecimal/LocalDateTime
            Transaction transaction = new Transaction(r);
            indexTransaction(transaction);
        }
        finalizeTransactionIndex();
        // 仅在完整构建成功后才写入缓存标记
        lastBuiltRecords = records;
        lastBuiltData = null;
    }

    private static String trim(String s) {
        return s != null ? s.trim() : "";
    }

    private void indexTransaction(Transaction transaction) {
        transactionMap.computeIfAbsent(transaction.name, k -> new ArrayList<>()).add(transaction);

        if (transaction.account != null && !transaction.account.isEmpty()) {
            accountTransactionMap.computeIfAbsent(transaction.account, k -> new ArrayList<>()).add(transaction);
        }

        // 本方卡号也加入索引（与账号互补，解决不同银行字段不一致问题）
        if (transaction.card != null && !transaction.card.isEmpty()
                && !transaction.card.equals(transaction.account)) {
            accountTransactionMap.computeIfAbsent(transaction.card, k -> new ArrayList<>()).add(transaction);
        }

        if (transaction.previousAccounts != null) {
            for (String prevAcc : transaction.previousAccounts) {
                accountTransactionMap.computeIfAbsent(prevAcc, k -> new ArrayList<>()).add(transaction);
            }
        }
    }

    private void finalizeTransactionIndex() {
        logger.debug("交易映射构建完成，共 " + transactionMap.size() + " 个账户，" +
                    accountTransactionMap.size() + " 个账号索引");

        // 构建曾用账号→主账号反向映射
        previousToCurrentAccountMap.clear();
        for (Map.Entry<String, List<Transaction>> entry : accountTransactionMap.entrySet()) {
            for (Transaction t : entry.getValue()) {
                if (t.previousAccounts != null && t.account != null && !t.account.isEmpty()) {
                    for (String prevAcc : t.previousAccounts) {
                        previousToCurrentAccountMap
                            .computeIfAbsent(prevAcc, k -> new HashSet<>())
                            .add(t.account);
                    }
                }
            }
        }
        logger.debug("曾用账号→主账号反向映射构建完成，共 " + previousToCurrentAccountMap.size() + " 个曾用账号条目");

        for (Map.Entry<String, List<Transaction>> entry : transactionMap.entrySet()) {
            logger.debug("账户 [" + entry.getKey() + "] 的交易数量: " + entry.getValue().size());
        }
    }

    /**
     * 解析交易记录
     */
    private Transaction parseTransaction(List<String> row) {
        try {
            String name = getValue(row, nameIndex);
            String counterparty = getValue(row, counterpartyIndex);
            String amountStr = getValue(row, amountIndex).replace(",", "").replace("元", "");
            String debitCredit = getValue(row, debitCreditIndex);
            String timeStr = getValue(row, timeIndex);
            String tradeType = getValue(row, tradeTypeIndex);
            // 账号相关字段一次性标准化（去所有空白），避免后续 tracePath 高频 replaceAll
            String account = normalizeAccount(getValue(row, accountIndex));
            String previousAccounts = normalizePreviousAccounts(getValue(row, previousAccountIndex));
            String counterpartyAccount = normalizeAccount(getValue(row, counterpartyAccountIndex));
            String counterpartyBank = getValue(row, counterpartyBankIndex);
            String accountBank = getValue(row, accountBankIndex);
            String card = normalizeAccount(getValue(row, cardIndex));
            String balanceStr = getValue(row, balanceIndex);
            
            BigDecimal amount = new BigDecimal(amountStr);
            LocalDateTime time = parseTime(timeStr);
            BigDecimal balance = null;
            if (!balanceStr.isEmpty()) {
                try {
                    balance = new BigDecimal(balanceStr.replace(",", "").replace("元", ""));
                } catch (NumberFormatException e) {
                    balance = null; // 余额列解析失败不影响追踪
                }
            }
            
            return new Transaction(name, counterparty, amount, debitCredit, time, tradeType,
                                  account, accountBank, previousAccounts, counterpartyAccount, counterpartyBank, card, balance, row);
        } catch (Exception e) {
            logger.debug("交易解析失败: " + e.getMessage());
            return null;
        }
    }

    /** 标准化账号字段：去所有空白，空串转 null */
    private String normalizeAccount(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String s = WS_PATTERN.matcher(raw).replaceAll("");
        return s.isEmpty() ? null : s;
    }

    /** 标准化曾用账号：逗号分隔，每个去空白，整体去首尾逗号 */
    private String normalizePreviousAccounts(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (String prevAcc : raw.split("[,，]")) {
            String trimmed = WS_PATTERN.matcher(prevAcc).replaceAll("");
            if (!trimmed.isEmpty()) {
                if (sb.length() > 0) sb.append(",");
                sb.append(trimmed);
            }
        }
        return sb.length() > 0 ? sb.toString() : null;
    }
    
    private String getValue(List<String> row, int index) {
        return index >= 0 && index < row.size() ? row.get(index).trim() : "";
    }

    private LocalDateTime parseTime(String timeStr) {
        for (DateTimeFormatter fmt : DATE_FORMATTERS) {
            try {
                return LocalDateTime.parse(timeStr, fmt);
            } catch (DateTimeParseException e) {
                continue;
            }
        }
        return null;
    }

    

    /**
     * 检查交易的账号是否匹配目标账号（同时检查账号列和本方卡号列）
     * 解决不同银行字段不一致问题（如平安银行“本方账号”≠“本方卡号”）
     */
    private boolean matchesAccount(Transaction t, String targetAcct) {
        if (targetAcct == null || targetAcct.isEmpty()) return false;
        // t.account/t.card 已在 buildTransactionMap 时标准化去空格，
        // targetAcct 来自 counterpartyAccount（同已标准化），直接 equals 即可
        if (t.account != null && targetAcct.equals(t.account)) return true;
        if (t.card != null && targetAcct.equals(t.card)) return true;
        return false;
    }
    
    /**
     * 计算两个时间之间的天数差
     */
    private long daysBetween(LocalDateTime time1, LocalDateTime time2) {
        if (time1 == null || time2 == null) {
            return Long.MAX_VALUE;
        }
        return Math.abs(java.time.Duration.between(time1, time2).toDays());
    }

    
    private boolean isSystemAutoTransaction(String tradeType) {
        if (tradeType == null) {
            return false;
        }
        String lowerTradeType = tradeType.toLowerCase();
        return lowerTradeType.contains("利息") ||
               lowerTradeType.contains("结息") ||
               lowerTradeType.contains("股息") ||
               lowerTradeType.contains("分红") ||
               lowerTradeType.contains("手续费") ||
               lowerTradeType.contains("年费") ||
               lowerTradeType.contains("管理费") ||
               lowerTradeType.contains("代扣") ||
               lowerTradeType.contains("自动") ||
               lowerTradeType.contains("清算") ||
               lowerTradeType.contains("结算") ||
               lowerTradeType.contains("转账费") ||
               lowerTradeType.contains("工本费") ||
               lowerTradeType.contains("服务费");
        // 注意："理财"不作为系统自动交易过滤，理财申购/赎回是合法的资金流向节点
    }
    
    /**
     * 判断交易对方是否为银行系统内部账户（过渡户、代扣代缴户等）
     * 这类账户不是真正的资金转移对象，应过滤掉
     */
    private boolean isSystemCounterparty(String counterparty) {
        if (counterparty == null || counterparty.trim().isEmpty()) {
            return false;
        }
        // 理财产品/基金/信托/资管类交易对方不是系统内部账户，是合法的资金流向节点
        if (counterparty.contains("理财") || counterparty.contains("基金") || 
            counterparty.contains("信托") || counterparty.contains("资管") ||
            counterparty.contains("稳享") || counterparty.contains("添利")) {
            return false;
        }
        return counterparty.contains("过渡户") ||
               counterparty.contains("代扣") ||
               counterparty.contains("代缴") ||
               counterparty.contains("待清算") ||
               counterparty.contains("待结算") ||
               counterparty.contains("内部账户") ||
               counterparty.contains("过渡账户") ||
               counterparty.contains("汇总账户");
    }
    
    /**
     * 判断交易对方是否为日常消费/公共服务类账户
     * 这类账户的资金流向对办案追踪无意义，应过滤
     */
    private boolean isDailyConsumption(String counterparty) {
        if (counterparty == null || counterparty.trim().isEmpty()) {
            return false;
        }
        // 支付通道（第三方支付平台内部过渡）
        if (counterparty.contains("支付宝") || counterparty.contains("财付通") ||
            counterparty.contains("微信支付")) {
            return true;
        }
        // 公共服务（水电燃气、通信、社保公积金）
        if (counterparty.contains("水费") || counterparty.contains("电费") ||
            counterparty.contains("燃气") || counterparty.contains("物业费") ||
            counterparty.contains("公积金") || counterparty.contains("社保") ||
            counterparty.contains("通信") || counterparty.contains("电信") ||
            counterparty.contains("移动") || counterparty.contains("联通") ||
            counterparty.contains("保险") || counterparty.contains("供暖")) {
            return true;
        }
        return false;
    }
    
    /**
     * 判断是否为取现交易
     * 取现后资金离开银行系统，无法继续追踪，应作为路径终点
     */
    private boolean isCashWithdrawal(Transaction transaction) {
        if (transaction == null) {
            return false;
        }
        String tradeType = transaction.tradeType;
        if (tradeType != null) {
            String lowerTradeType = tradeType.toLowerCase();
            if (lowerTradeType.contains("取现") ||
                lowerTradeType.contains("atm") ||
                lowerTradeType.contains("现金支取") ||
                lowerTradeType.contains("现金取款") ||
                lowerTradeType.contains("自助取款")) {
                return true;
            }
        }
        // 检查交易对方是否为空或为银行网点（取现通常无交易对方或对方是银行网点）
        String counterparty = transaction.counterparty;
        if (counterparty == null || counterparty.trim().isEmpty()) {
            return true;
        }
        return false;
    }

    /**
     * 资金路径
     */
    public static class FundPath implements PathRiskScorer.PathRiskInput {
        private List<Transaction> steps = new ArrayList<>();
        private boolean isCircular = false;
        private boolean suspectedBackflow = false; // 疑似回流（资金回流到路径中间节点）
        private String direction; // 追踪方向：正向、反向
        private BigDecimal totalAmount = BigDecimal.ZERO; // 流转总金额
        
        // 路径终止原因（单端追踪时）：记录链断在哪一步、为什么断
        private String terminationReason;
        
        // 缝合链（以目标人员为枢纽）字段
        private boolean stitched = false;                    // 是否为缝合的上下游完整链路
        private String targetPerson;                         // 本链路的目标人员（枢纽），UI 用于【】标记
        private String upstreamTerminationReason;            // 上游断链原因
        private String downstreamTerminationReason;          // 下游断链原因
        private BigDecimal anchorAmount = BigDecimal.ZERO;   // 锚点进账金额（目标人员收款）
        private BigDecimal outflowAmount = BigDecimal.ZERO;  // 目标人员转出金额
        
        // 资金池汇聚链字段（多笔进账汇聚→大额支出，单锚点一对一匹配的结构性盲区）
        private boolean pooled = false;                      // 是否为资金池汇聚链
        private String pooledSourceDesc;                     // 归集来源描述（如"殷勇(20万) + 朱玉红(80万)"或"既有余额(41.76万)"）
        private String pooledTargetDesc;                     // 归集去向描述（如"农商行新建商品房资金监管项目(133.39万)"）
        
        // 风险评估字段（使用统一风险等级体系）
        private int riskScore = 0;
        private RiskLevel riskLevel = RiskLevel.LOW;
        private List<String> riskReasons = new ArrayList<>();
        
        // 路径优先级评分（用于排序，值越大优先级越高）
        private double pathScore = 0;
        
        public FundPath() {}
        
        public FundPath(FundPath other) {
            this.steps = new ArrayList<>(other.steps);
            this.isCircular = other.isCircular;
            this.suspectedBackflow = other.suspectedBackflow;
            this.direction = other.direction;
            this.totalAmount = other.totalAmount;
            this.riskScore = other.riskScore;
            this.riskLevel = other.riskLevel;
            this.riskReasons = new ArrayList<>(other.riskReasons);
            this.pathScore = other.pathScore;
            this.terminationReason = other.terminationReason;
            this.stitched = other.stitched;
            this.targetPerson = other.targetPerson;
            this.upstreamTerminationReason = other.upstreamTerminationReason;
            this.downstreamTerminationReason = other.downstreamTerminationReason;
            this.anchorAmount = other.anchorAmount;
            this.outflowAmount = other.outflowAmount;
            this.pooled = other.pooled;
            this.pooledSourceDesc = other.pooledSourceDesc;
            this.pooledTargetDesc = other.pooledTargetDesc;
        }
        
        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            FundPath other = (FundPath) o;

            if (this.steps.size() != other.steps.size()) return false;

            for (int i = 0; i < this.steps.size(); i++) {
                Transaction t1 = this.steps.get(i);
                Transaction t2 = other.steps.get(i);

                if (!Objects.equals(t1.name, t2.name)
                        || !Objects.equals(t1.counterparty, t2.counterparty)
                        || !Objects.equals(t1.time, t2.time)
                        || !Objects.equals(t1.debitCredit, t2.debitCredit)) {
                    return false;
                }
                // BigDecimal.equals 是 scale-sensitive 的，改用 compareTo 比较数值相等
                if (t1.amount == null || t2.amount == null) {
                    if (t1.amount != t2.amount) return false;
                } else if (t1.amount.compareTo(t2.amount) != 0) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public int hashCode() {
            // 统一 BigDecimal scale 后再计算哈希，确保 50000 和 50000.00 哈希相同
            int hash = 1;
            for (Transaction t : steps) {
                BigDecimal amtNorm = t.amount != null ? t.amount.stripTrailingZeros() : null;
                hash = 31 * hash + Objects.hash(t.name, t.counterparty, amtNorm, t.time, t.debitCredit);
            }
            return hash;
        }
        
        public void addStep(Transaction transaction) {
            steps.add(transaction);
        }
        
        public List<Transaction> getSteps() {
            return steps;
        }
        
        public boolean isCircular() {
            return isCircular;
        }
        
        public void setCircular(boolean circular) {
            isCircular = circular;
        }

        public boolean isSuspectedBackflow() {
            return suspectedBackflow;
        }

        public void setSuspectedBackflow(boolean suspectedBackflow) {
            this.suspectedBackflow = suspectedBackflow;
        }

        public String getDirection() {
            return direction;
        }
        
        public void setDirection(String direction) {
            this.direction = direction;
        }

        public String getTerminationReason() {
            return terminationReason;
        }

        public void setTerminationReason(String terminationReason) {
            this.terminationReason = terminationReason;
        }

        public boolean isStitched() {
            return stitched;
        }

        public void setStitched(boolean stitched) {
            this.stitched = stitched;
        }

        /** 本链路的目标人员（枢纽），用于 UI【】标记 */
        public String getTargetPerson() {
            return targetPerson;
        }

        public void setTargetPerson(String targetPerson) {
            this.targetPerson = targetPerson;
        }

        /** 是否为资金池汇聚链（多笔进账归集→大额支出） */
        public boolean isPooled() {
            return pooled;
        }

        public void setPooled(boolean pooled) {
            this.pooled = pooled;
        }

        /** 归集来源描述 */
        public String getPooledSourceDesc() {
            return pooledSourceDesc;
        }

        public void setPooledSourceDesc(String pooledSourceDesc) {
            this.pooledSourceDesc = pooledSourceDesc;
        }

        /** 归集去向描述 */
        public String getPooledTargetDesc() {
            return pooledTargetDesc;
        }

        public void setPooledTargetDesc(String pooledTargetDesc) {
            this.pooledTargetDesc = pooledTargetDesc;
        }

        public String getUpstreamTerminationReason() {
            return upstreamTerminationReason;
        }

        public void setUpstreamTerminationReason(String upstreamTerminationReason) {
            this.upstreamTerminationReason = upstreamTerminationReason;
        }

        public String getDownstreamTerminationReason() {
            return downstreamTerminationReason;
        }

        public void setDownstreamTerminationReason(String downstreamTerminationReason) {
            this.downstreamTerminationReason = downstreamTerminationReason;
        }

        public BigDecimal getAnchorAmount() {
            return anchorAmount;
        }

        public void setAnchorAmount(BigDecimal anchorAmount) {
            this.anchorAmount = anchorAmount;
        }

        public BigDecimal getOutflowAmount() {
            return outflowAmount;
        }

        public void setOutflowAmount(BigDecimal outflowAmount) {
            this.outflowAmount = outflowAmount;
        }
        
        public BigDecimal getTotalAmountValue() {
            return totalAmount;
        }
        
        public void setTotalAmountValue(BigDecimal totalAmount) {
            this.totalAmount = totalAmount;
        }
        
        public int getRiskScore() {
            return riskScore;
        }
        
        public void setRiskScore(int riskScore) {
            this.riskScore = riskScore;
        }
        
        public RiskLevel getRiskLevel() {
            return riskLevel;
        }
        
        public String getRiskLevelName() {
            return riskLevel != null ? riskLevel.name() : "低";
        }
        
        public void setRiskLevel(RiskLevel riskLevel) {
            this.riskLevel = riskLevel;
        }
        
        public List<String> getRiskReasons() {
            return riskReasons;
        }
        
        public void addRiskReason(String reason) {
            if (!riskReasons.contains(reason)) {
                riskReasons.add(reason);
            }
        }
        
        public void clearRiskReasons() {
            riskReasons.clear();
        }
        
        public double getPathScore() {
            return pathScore;
        }
        
        public void setPathScore(double pathScore) {
            this.pathScore = pathScore;
        }
        
        /** 节点名兜底：对方为空时用交易摘要/交易类型（tradeType 字段实际解析自摘要列） */
        private String nodeFallbackName(Transaction t) {
            if (t.tradeType != null && !t.tradeType.trim().isEmpty()) {
                return t.tradeType.trim();
            }
            return "未知";
        }
        
        public String getPathDescription() {
            if (steps.isEmpty()) {
                return "";
            }
            
            if (pooled) {
                // 资金池汇聚链：来源描述 → 目标人员 → 去向描述（简明表达多进汇聚）
                String src = pooledSourceDesc != null ? pooledSourceDesc : "多笔进账";
                String dst = pooledTargetDesc != null ? pooledTargetDesc : "未知去向";
                String hub = targetPerson != null && !targetPerson.trim().isEmpty() ? targetPerson.trim() : "目标人员";
                return src + " → " + hub + " → " + dst;
            }
            
            StringBuilder sb = new StringBuilder();
            
            if (stitched) {
                // 缝合链：每步按借贷标志决定方向（进→counterparty付款给name；出→name付款给counterparty）
                for (int i = 0; i < steps.size(); i++) {
                    Transaction t = steps.get(i);
                    boolean income = "进".equals(t.debitCredit);
                    String from = income ? t.counterparty : t.name;
                    String to = income ? t.name : t.counterparty;
                    String fromAccount = income ? t.counterpartyAccount : t.account;
                    String fromBank = income ? t.counterpartyBank : t.accountBank;
                    String toAccount = income ? t.account : t.counterpartyAccount;
                    String toBank = income ? t.accountBank : t.counterpartyBank;
                    if (from == null || from.trim().isEmpty() || "-".equals(from.trim())) from = nodeFallbackName(t);
                    if (to == null || to.trim().isEmpty() || "-".equals(to.trim())) to = nodeFallbackName(t);
                    if (i == 0) {
                        sb.append(formatNodeWithAccount(from, fromAccount));
                    }
                    sb.append(" → ").append(formatNodeWithAccountAndBank(to, toAccount, toBank));
                    if (t.amount != null && t.time != null) {
                        if (t.isMerged && t.mergedCount > 1) {
                            sb.append("(共").append(formatAmount(t.amount)).append(", ")
                              .append(t.mergedCount).append("笔, ")
                              .append(formatTime(t.time, true, t.timeRangeStart, t.timeRangeEnd)).append(")");
                        } else {
                            sb.append("(").append(formatAmount(t.amount)).append(", ")
                              .append(formatTime(t.time, false, null, null)).append(")");
                        }
                    }
                }
            } else if ("反向".equals(direction)) {
                Transaction first = steps.get(0);
                sb.append(formatNodeWithAccount(first.name, first.account));
                
                for (int i = 0; i < steps.size(); i++) {
                    Transaction t = steps.get(i);
                    // 反向追踪：交易方向是 counterparty(付款方) → name(收款方)
                    // 上游节点（资金来源）是 counterparty，不是 name
                    String upstreamNode = t.counterparty;
                    String upstreamAccount = t.counterpartyAccount;
                    String upstreamBank = t.counterpartyBank;
                    
                    // 如果counterparty为空，尝试用name作为fallback
                    if ((upstreamNode == null || upstreamNode.trim().isEmpty() || "-".equals(upstreamNode.trim())) 
                            && t.name != null && !t.name.trim().isEmpty()) {
                        upstreamNode = t.name;
                        upstreamAccount = t.account;
                        upstreamBank = null;
                    }
                    
                    if (upstreamNode != null && !upstreamNode.isEmpty()) {
                        sb.append(" ← ");
                        sb.append(formatNodeWithAccountAndBank(upstreamNode, upstreamAccount, upstreamBank));
                        
                        if (t.amount != null && t.time != null) {
                            if (t.isMerged && t.mergedCount > 1) {
                                sb.append("(共").append(formatAmount(t.amount)).append(", ")
                                  .append(t.mergedCount).append("笔, ")
                                  .append(formatTime(t.time, true, t.timeRangeStart, t.timeRangeEnd)).append(")");
                            } else {
                                sb.append("(").append(formatAmount(t.amount)).append(", ")
                                  .append(formatTime(t.time, false, null, null)).append(")");
                            }
                        }
                    }
                }
            } else {
                Transaction first = steps.get(0);
                sb.append(formatNodeWithAccount(first.name, first.account));
                
                for (int i = 0; i < steps.size(); i++) {
                    Transaction t = steps.get(i);
                    sb.append(" → ");
                    sb.append(formatNodeWithAccountAndBank(t.counterparty, t.counterpartyAccount, t.counterpartyBank));
                    
                    // 账号变更信息已移至详情弹窗展示，流转路径保持简洁
                    
                    if (t.amount != null && t.time != null) {
                        if (t.isMerged && t.mergedCount > 1) {
                            sb.append("(共").append(formatAmount(t.amount)).append(", ")
                              .append(t.mergedCount).append("笔, ")
                              .append(formatTime(t.time, true, t.timeRangeStart, t.timeRangeEnd)).append(")");
                        } else {
                            sb.append("(").append(formatAmount(t.amount)).append(", ")
                              .append(formatTime(t.time, false, null, null)).append(")");
                        }
                    }
                }
            }
            
            // 添加风险等级和原因
            if (riskLevel != null && riskLevel != RiskLevel.LOW) {
                sb.append(" [").append(riskLevel.getDescription());
                if (!riskReasons.isEmpty()) {
                    sb.append(": ").append(String.join("; ", riskReasons));
                }
                sb.append("]");
            }
            
            return sb.toString();
        }
        
        /**
         * 获取起点名称
         */
        public String getStartNode() {
            if (steps.isEmpty()) {
                return "";
            }
            Transaction first = steps.get(0);
            return first.name != null ? first.name : "未知";
        }
        
        /**
         * 获取终点名称
         */
        public String getEndNode() {
            if (steps.isEmpty()) {
                return "";
            }
            Transaction last = steps.get(steps.size() - 1);
            return last.counterparty != null ? last.counterparty : "未知";
        }
        
        /**
         * 获取途径节点数（不含起点，即步骤数）
         */
        public int getIntermediateNodeCount() {
            return steps.size();
        }
        
        /**
         * 获取起点金额（第一笔交易金额）
         */
        public BigDecimal getStartAmount() {
            if (steps.isEmpty()) {
                return BigDecimal.ZERO;
            }
            return steps.get(0).amount != null ? steps.get(0).amount : BigDecimal.ZERO;
        }
        
        /**
         * 获取终点金额（最后一笔交易金额）
         */
        public BigDecimal getEndAmount() {
            if (steps.isEmpty()) {
                return BigDecimal.ZERO;
            }
            return steps.get(steps.size() - 1).amount != null ? steps.get(steps.size() - 1).amount : BigDecimal.ZERO;
        }
        
        /**
         * 获取总金额
         */
        public BigDecimal getTotalAmount() {
            return steps.stream()
                .map(t -> t.amount != null ? t.amount : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        }
        
        /**
         * 获取总交易笔数
         */
        public int getTotalTransactionCount() {
            int count = 0;
            for (Transaction t : steps) {
                count += t.isMerged ? t.mergedCount : 1;
            }
            return count;
        }
        
        private String formatNodeWithAccount(String name, String account) {
            StringBuilder sb = new StringBuilder();
            sb.append(name != null ? name : "未知");
            if (account != null && !account.trim().isEmpty()) {
                sb.append("(卡号:").append(account.trim()).append(")");
            }
            return sb.toString();
        }
        
        private String formatNodeWithAccountAndBank(String name, String account, String bank) {
            StringBuilder sb = new StringBuilder();
            sb.append(name != null ? name : "未知");
            
            boolean hasAccount = account != null && !account.trim().isEmpty();
            boolean hasBank = bank != null && !bank.trim().isEmpty();
            
            if (hasAccount || hasBank) {
                sb.append("(");
                if (hasAccount) {
                    sb.append("卡号:").append(account.trim());
                    if (hasBank) {
                        sb.append(", ");
                    }
                }
                if (hasBank) {
                    sb.append("开户行:").append(bank.trim());
                }
                sb.append(")");
            }
            return sb.toString();
        }
        
        private String formatAmount(BigDecimal amount) {
            if (amount == null) return "";
            double value = amount.doubleValue();
            if (value >= 10000) {
                return String.format("%.2f万", value / 10000);
            }
            return amount.toPlainString();
        }
        
        private String formatTime(LocalDateTime time) {
            return formatTime(time, false, null, null);
        }
        
        private String formatTime(LocalDateTime time, boolean isMerged, LocalDateTime timeRangeStart, LocalDateTime timeRangeEnd) {
            if (time == null) return "";
            
            if (isMerged && timeRangeStart != null && timeRangeEnd != null) {
                // 合并交易：显示时间范围
                String start = timeRangeStart.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));
                String end = timeRangeEnd.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));
                return start + "~" + end;
            }
            
            return time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        }
    }
    
    /**
     * 交易记录
     */
    public static class Transaction extends com.bankflow.model.TransactionRecord implements PathRiskScorer.StepInfo {

        // 资金流追踪专用字段
        public final long id;
        // 原子自增保证并发追踪下 ID 唯一（非原子 ++ 可能撞号，导致 equals/hashCode 误判同一条交易）
        private static final AtomicLong nextId = new AtomicLong(0);

        // 合并交易相关字段
        public boolean isMerged = false;
        public int mergedCount = 0;
        public LocalDateTime timeRangeStart;
        public LocalDateTime timeRangeEnd;
        public List<Transaction> mergedSubTransactions; // 合并前的原始子交易列表
        public Set<String> personValidAccounts; // 该人物的所有合法账号（合并交易时预计算）

        // 曾用账号跳跃标记
        public boolean isPreviousAccountTransition = false;
        public String previousTransitionNewAccount;

        /**
         * 轻量包装 TransactionRecord——零字段复制，直接引用父类字段（String/BigDecimal/LocalDateTime 全不可变，安全）。
         * Transaction 独有的追踪专用字段在追踪过程中按线程独立修改，不影响原始 TransactionRecord。
         */
        public Transaction(TransactionRecord source) {
            // 直接持有父类引用——不复制任何字段
            this.id = nextId.getAndIncrement();
            this.name = source.name;
            this.counterparty = source.counterparty;
            this.amount = source.amount;
            this.debitCredit = source.debitCredit;
            this.time = source.time;
            this.tradeType = source.tradeType;
            this.summary = source.summary;
            this.remark = source.remark;
            this.cashFlag = source.cashFlag;
            this.bank = source.bank;
            this.accountNumber = source.accountNumber;
            this.tradeBranch = source.tradeBranch;
            this.account = source.account;
            this.counterpartyAccount = source.counterpartyAccount;
            this.accountBank = source.accountBank;
            this.counterpartyBank = source.counterpartyBank;
            this.card = source.card;
            this.balance = source.balance;
            this.previousAccounts = source.previousAccounts;
            this.originalRow = source.originalRow;
            // 快速字段也直接引用——不可变，安全
            this.nameClean = source.nameClean;
            this.counterpartyClean = source.counterpartyClean;
            this.debitCreditClean = source.debitCreditClean;
            this.summaryClean = source.summaryClean;
            this.accountClean = source.accountClean;
            this.counterpartyAccountClean = source.counterpartyAccountClean;
            this.cardClean = source.cardClean;
            this.accountBankClean = source.accountBankClean;
            this.counterpartyBankClean = source.counterpartyBankClean;
            this.amountAbs = source.amountAbs;
        }

        /** 原始全参数构造器（仅旧字符串数据管道用，保留签名但委托给包装式） */
        public Transaction(String name, String counterparty, BigDecimal amount,
                          String debitCredit, LocalDateTime time, String tradeType,
                          String account, String accountBank, String previousAccounts,
                          String counterpartyAccount, String counterpartyBank) {
            this(buildRecord(name, counterparty, amount, debitCredit, time, tradeType,
                    account, accountBank, previousAccounts, counterpartyAccount, counterpartyBank, "", null, null));
        }

        public Transaction(String name, String counterparty, BigDecimal amount,
                          String debitCredit, LocalDateTime time, String tradeType,
                          String account, String accountBank, String previousAccounts,
                          String counterpartyAccount, String counterpartyBank, String card) {
            this(buildRecord(name, counterparty, amount, debitCredit, time, tradeType,
                    account, accountBank, previousAccounts, counterpartyAccount, counterpartyBank, card, null, null));
        }

        public Transaction(String name, String counterparty, BigDecimal amount,
                          String debitCredit, LocalDateTime time, String tradeType,
                          String account, String accountBank, String previousAccounts,
                          String counterpartyAccount, String counterpartyBank, String card, BigDecimal balance) {
            this(buildRecord(name, counterparty, amount, debitCredit, time, tradeType,
                    account, accountBank, previousAccounts, counterpartyAccount, counterpartyBank, card, balance, null));
        }

        public Transaction(String name, String counterparty, BigDecimal amount,
                          String debitCredit, LocalDateTime time, String tradeType,
                          String account, String accountBank, String previousAccounts,
                          String counterpartyAccount, String counterpartyBank, String card,
                          BigDecimal balance, List<String> rawRow) {
            this(buildRecord(name, counterparty, amount, debitCredit, time, tradeType,
                    account, accountBank, previousAccounts, counterpartyAccount, counterpartyBank, card, balance, rawRow));
        }

        /** 从全参数构建临时 TransactionRecord（仅旧字符串数据管道用） */
        private static TransactionRecord buildRecord(String name, String counterparty, BigDecimal amount,
                String debitCredit, LocalDateTime time, String tradeType,
                String account, String accountBank, String previousAccounts,
                String counterpartyAccount, String counterpartyBank, String card,
                BigDecimal balance, List<String> rawRow) {
            TransactionRecord r = new TransactionRecord();
            r.name = name;
            r.counterparty = counterparty;
            r.amount = amount;
            r.debitCredit = debitCredit;
            r.time = time;
            r.tradeType = tradeType;
            r.account = account;
            r.accountBank = accountBank;
            r.counterpartyAccount = counterpartyAccount;
            r.counterpartyBank = counterpartyBank;
            r.card = card;
            r.balance = balance;
            r.previousAccounts = splitPreviousAccounts(previousAccounts);
            r.originalRow = rawRow;
            return r;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            return this.id == ((Transaction) o).id;
        }

        @Override
        public int hashCode() {
            return Long.hashCode(id);
        }

        // ====== StepInfo 接口实现 ======

        @Override
        public LocalDateTime getTime() { return time; }

        @Override
        public String getTradeType() { return tradeType; }

        @Override
        public boolean isMerged() { return isMerged; }

        @Override
        public int getMergedCount() { return mergedCount; }
    }

    @Override
    public String getName() {
        return "资金流向追踪";
    }

    /**
     * Analyzer 接口入口：统一委托全链路追踪。
     * 旧的正向/反向独立追踪入口（analyzeFundFlow/traceFundSource）已删除，
     * 资金流向追踪的唯一实现为 analyzeFullChain（UI/统计/风险评估均经由 FundFlowService 调用）。
     */
    @Override
    public AnalysisResult analyze(List<List<String>> data, AnalysisContext context) {
        AnalysisResult result = new AnalysisResult(getName());

        if (context == null || context.getTargetName() == null) {
            return result;
        }

        int depth = context.getDepth() > 0 ? context.getDepth() : 3;
        List<FundPath> chains = analyzeFullChain(data, context.getTargetName(), depth, null);

        result.setRecordCount(chains.size());
        result.addMetadata("chainCount", chains.size());
        result.setSummary("【资金流向追踪】全链路 " + chains.size() + " 条（详见资金流向追踪页签）");

        return result;
    }

    @Override
    public List<List<String>> getExportData() {
        return new ArrayList<>();
    }

    public List<FundPath> getFundPaths() {
        return fundPaths;
    }
}
