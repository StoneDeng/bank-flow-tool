package com.bankflow.config;

import com.bankflow.util.BankFlowLogger;
import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.stream.Collectors;
import java.util.concurrent.CopyOnWriteArrayList;

public class ConfigUtils {
    private static final BankFlowLogger logger = BankFlowLogger.getLogger(ConfigUtils.class);
    
    // 【关键修改】配置文件路径调整为程序运行目录（可写），避免resources目录只读问题
    private static final String CONFIG_FILE_PATH = "application.properties";
    private static final String CONFIG_FILE_ENCODING = StandardCharsets.UTF_8.name();
    private static final Properties props = new Properties();
    // 配置读写锁：保存、热加载、初始加载共用，避免并发写坏配置文件或读到半截内容
    private static final Object CONFIG_LOCK = new Object();
    
    // 配置变更监听器列表
    private static final List<ConfigChangeListener> changeListeners = new CopyOnWriteArrayList<>();
    
    // 热加载相关
    private static long lastModifiedTime = 0;
    private static final long HOT_RELOAD_INTERVAL_MS = 5000; // 5秒检查一次
    private static volatile boolean hotReloadEnabled = false;
    private static Thread hotReloadThread = null;

    static {
        loadProperties();
    }

    /**
     * 加载配置文件（优先读取运行目录，不存在则从resources复制默认配置）
     */
    private static void loadProperties() {
        File configFile = new File(CONFIG_FILE_PATH);
        InputStream inputStream = null;
        // 先加载到临时对象，加载成功后再整体替换，避免读取失败时把内存中的有效配置清空
        Properties loaded = new Properties();

        try {
            // 1. 尝试从运行目录读取配置文件
            if (configFile.exists() && configFile.isFile()) {
                inputStream = new FileInputStream(configFile);
                lastModifiedTime = configFile.lastModified();
                logger.info("从运行目录加载配置：" + configFile.getAbsolutePath());
            } 
            // 2. 运行目录无配置，从resources读取默认配置
            else {
                inputStream = ConfigUtils.class.getClassLoader().getResourceAsStream(CONFIG_FILE_PATH);
                if (inputStream != null) {
                    logger.info("从resources加载默认配置：" + CONFIG_FILE_PATH);
                    // 复制默认配置到运行目录（方便后续修改）
                    copyDefaultConfigToRuntimeDir(inputStream);
                    // 重新从复制的文件读取（确保使用可写文件）
                    inputStream = new FileInputStream(configFile);
                    lastModifiedTime = configFile.lastModified();
                } else {
                    logger.warn("未找到配置文件，使用空配置");
                }
            }

            // 3. 加载配置到Properties
            if (inputStream != null) {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(inputStream, CONFIG_FILE_ENCODING))) {
                    loaded.load(reader);
                }
                synchronized (CONFIG_LOCK) {
                    props.clear();
                    props.putAll(loaded);
                }
                logger.debug("已加载配置项数量：" + loaded.size());
            }
            
            // 4. 验证配置
            validateConfig();
            
        } catch (Exception e) {
            logger.error("加载配置失败，保留原配置: " + e.getMessage());
        } finally {
            if (inputStream != null) {
                try {
                    inputStream.close();
                } catch (IOException e) {
                    // 忽略关闭异常
                }
            }
        }
    }

    /**
     * 将resources中的默认配置复制到运行目录（确保可写）
     */
    private static void copyDefaultConfigToRuntimeDir(InputStream defaultStream) {
        File configFile = new File(CONFIG_FILE_PATH);
        try (OutputStream out = new FileOutputStream(configFile)) {
            byte[] buffer = new byte[1024];
            int bytesRead;
            while ((bytesRead = defaultStream.read(buffer)) != -1) {
                out.write(buffer, 0, bytesRead);
            }
            logger.info("已复制默认配置到运行目录：" + configFile.getAbsolutePath());
        } catch (IOException e) {
            logger.warn("复制默认配置失败（可能无写入权限）：" + e.getMessage());
        }
    }

    /**
     * 配置验证
     */
    private static void validateConfig() {
        List<String> warnings = new ArrayList<>();
        
        // 1. 验证关键字匹配模式
        String matchMode = getKeywordMatchMode();
        if (!Arrays.asList("CONTAINS", "EQUALS").contains(matchMode)) {
            warnings.add("cash.keyword.match.mode 值无效，当前值: " + matchMode);
        }
        
        // 2. 验证去重字段
        List<String> dedupFields = getDeduplicationFields();
        if (dedupFields.isEmpty()) {
            warnings.add("deduplication.fields 配置为空");
        }
        
        // 3. 验证 target.headers 包含必要列
        String headers = getProperty("target.headers");
        if (headers != null && !headers.isEmpty()) {
            String[] requiredCols = {"名称", "交易金额", "借贷标志", "交易时间"};
            for (String col : requiredCols) {
                if (!headers.contains(col)) {
                    warnings.add("target.headers 缺少必要列: " + col);
                }
            }
            // 检查曾用账号列
            if (!headers.contains("曾用账号")) {
                warnings.add("target.headers 缺少'曾用账号'列，资金流向追踪可能不完整");
            }
        }
        
        // 4. 验证 9 维评估器权重不越界（权重合计由 RiskAssessmentEngine 归一化）
        for (String key : Arrays.asList(
                AppConfig.RISK_EVAL_LARGE_AMOUNT,
                AppConfig.RISK_EVAL_SPLITTING,
                AppConfig.RISK_EVAL_UNUSUAL_TIME,
                AppConfig.RISK_EVAL_CASH,
                AppConfig.RISK_EVAL_FREQUENT,
                AppConfig.RISK_EVAL_RELATIONSHIP,
                AppConfig.RISK_EVAL_FUND_FLOW,
                AppConfig.RISK_EVAL_FAMILY_ASSET,
                AppConfig.RISK_EVAL_MULTI_SOURCE)) {
            validateNumericConfig(warnings, key, 0, 100);
        }

        // 输出警告
        for (String warning : warnings) {
            logger.warn("[配置验证] " + warning);
        }
        
        if (warnings.isEmpty()) {
            logger.info("配置验证通过（共 " + props.size() + " 项）");
        } else {
            logger.info("配置验证完成，发现 " + warnings.size() + " 个警告");
        }
    }
    
    /**
     * 验证单个数值型配置项是否在合法范围内
     */
    private static void validateNumericConfig(List<String> warnings, String key, double min, double max) {
        String val = getProperty(key);
        if (val == null) {
            // 配置缺失不报错（有默认值）
            return;
        }
        try {
            double num = Double.parseDouble(val.trim());
            if (num < min || num > max) {
                warnings.add(key + " 超出合理范围 [" + min + ", " + max + "]，当前值: " + val);
            }
        } catch (NumberFormatException e) {
            warnings.add(key + " 格式错误，当前值: " + val);
        }
    }

    /**
     * 读取单个配置项
     */
    public static String getProperty(String key) {
        if (key == null || key.trim().isEmpty() || props.isEmpty()) {
            return null;
        }
        String value = props.getProperty(key.trim());
        return (value == null || value.trim().isEmpty()) ? null : value.trim();
    }

    /**
     * 读取单个配置项（带默认值）
     */
    public static String getProperty(String key, String defaultValue) {
        String value = getProperty(key);
        return (value == null) ? defaultValue : value;
    }

    /**
     * 写入配置项到文件（支持保存路径等用户配置）
     */
    public static void setProperty(String key, String value) throws IOException {
        if (key == null || key.trim().isEmpty() || value == null) {
            return; // 忽略无效键值
        }

        String k = key.trim();
        String v = value.trim();
        String oldValue;
        synchronized (CONFIG_LOCK) {
            // 1. 更新内存中的配置
            oldValue = props.getProperty(k);
            props.setProperty(k, v);

            // 2. 原子写入运行目录的配置文件
            saveProperties();

            // 本进程自己写入的变更不需要热加载再处理一遍
            lastModifiedTime = new File(CONFIG_FILE_PATH).lastModified();
            logger.debug("已保存配置：" + k + "=" + v);
        }

        // 3. 通知监听器（锁外回调，避免监听器内部再读写配置造成阻塞）
        fireConfigChange(k, oldValue, v);
    }

    /**
     * 原子保存配置：先写临时文件，再一次性替换正式文件。
     * 直接截断写入时，一旦写入中途失败或与热加载线程并发，配置会被写坏或读成半截。
     */
    private static void saveProperties() throws IOException {
        File configFile = new File(CONFIG_FILE_PATH);
        File dir = configFile.getAbsoluteFile().getParentFile();
        if (dir != null && !dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建配置目录：" + dir);
        }

        // 保存前补回硬编码必需键：target.headers 从未被 UI 设置过就不会出现在 props 里，
        // 但银行专用解析器（CCB/ICBC/CMB/BOB/ABC）依赖它来决定输出列数，
        // 一旦缺失会静默退回到 LoadNameTask 的 6 列回退表头，导致汇总流水只剩几列。
        synchronized (CONFIG_LOCK) {
            if (!props.containsKey(AppConfig.TARGET_HEADERS)) {
                InputStream cp = ConfigUtils.class.getClassLoader()
                        .getResourceAsStream(CONFIG_FILE_PATH);
                if (cp != null) {
                    Properties defaults = new Properties();
                    try (BufferedReader r = new BufferedReader(
                            new InputStreamReader(cp, CONFIG_FILE_ENCODING))) {
                        defaults.load(r);
                    }
                    String defaultsValue = defaults.getProperty(AppConfig.TARGET_HEADERS);
                    if (defaultsValue != null && !defaultsValue.trim().isEmpty()) {
                        props.setProperty(AppConfig.TARGET_HEADERS, defaultsValue);
                        logger.info("保存配置前自动补回默认 target.headers");
                    }
                }
            }
        }

        File tmpFile = new File(dir, configFile.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmpFile);
             OutputStreamWriter osw = new OutputStreamWriter(fos, CONFIG_FILE_ENCODING);
             BufferedWriter writer = new BufferedWriter(osw)) {
            props.store(writer, "Updated by BankFlowUI at " + new Date());
        }

        try {
            Files.move(tmpFile.toPath(), configFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmpFile.toPath(), configFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            if (tmpFile.exists()) {
                Files.deleteIfExists(tmpFile.toPath());
            }
        }
    }

    /**
     * 注册配置变更监听器
     */
    public static void addChangeListener(ConfigChangeListener listener) {
        if (listener != null && !changeListeners.contains(listener)) {
            changeListeners.add(listener);
            logger.debug("已注册配置变更监听器: " + listener.getClass().getSimpleName());
        }
    }

    /**
     * 移除配置变更监听器
     */
    public static void removeChangeListener(ConfigChangeListener listener) {
        if (listener != null) {
            changeListeners.remove(listener);
            logger.debug("已移除配置变更监听器: " + listener.getClass().getSimpleName());
        }
    }

    /**
     * 通知所有监听器配置变更
     */
    private static void fireConfigChange(String key, String oldValue, String newValue) {
        for (ConfigChangeListener listener : changeListeners) {
            try {
                listener.onConfigChanged(key, oldValue, newValue);
            } catch (Exception e) {
                logger.error("配置变更监听器执行失败: " + e.getMessage());
            }
        }
    }

    /**
     * 启用配置热加载
     *
     * @deprecated 热加载未启用（全局无调用点），考虑在第 3 期案件级配置引入时移除
     */
    @Deprecated
    public static synchronized void enableHotReload() {
        if (hotReloadEnabled) {
            logger.debug("配置热加载已启用");
            return;
        }
        
        hotReloadEnabled = true;
        hotReloadThread = new Thread(() -> {
            logger.info("配置热加载线程已启动");
            while (hotReloadEnabled) {
                try {
                    Thread.sleep(HOT_RELOAD_INTERVAL_MS);
                    checkAndReload();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            logger.info("配置热加载线程已停止");
        }, "ConfigHotReload");
        hotReloadThread.setDaemon(true);
        hotReloadThread.start();
    }

    /**
     * 禁用配置热加载
     */
    public static synchronized void disableHotReload() {
        hotReloadEnabled = false;
        if (hotReloadThread != null) {
            hotReloadThread.interrupt();
            hotReloadThread = null;
        }
        logger.info("配置热加载已禁用");
    }

    /**
     * 检查并重新加载配置
     */
    private static void checkAndReload() {
        File configFile = new File(CONFIG_FILE_PATH);
        if (!configFile.exists()) {
            return;
        }

        List<String[]> changes = new ArrayList<>();
        long currentModifiedTime = configFile.lastModified();
        synchronized (CONFIG_LOCK) {
            // 加锁后二次判断，避免与 setProperty 的原子替换交错
            if (currentModifiedTime <= lastModifiedTime) {
                return;
            }
            currentModifiedTime = configFile.lastModified();
            if (currentModifiedTime <= lastModifiedTime) {
                return;
            }

            logger.debug("检测到配置文件变更，重新加载...");
            Properties reloaded = new Properties();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(new FileInputStream(configFile), CONFIG_FILE_ENCODING))) {
                reloaded.load(reader);
            } catch (Exception e) {
                // 读取失败时保留内存中的原配置，避免配置被瞬时不可读的文件清空
                logger.error("重新加载配置失败，保留原配置: " + e.getMessage());
                return;
            }

            Properties oldProps = new Properties();
            oldProps.putAll(props);
            props.clear();
            props.putAll(reloaded);
            lastModifiedTime = currentModifiedTime;
            validateConfig();

            for (String key : props.stringPropertyNames()) {
                String oldValue = oldProps.getProperty(key);
                String newValue = props.getProperty(key);
                if (!Objects.equals(oldValue, newValue)) {
                    changes.add(new String[]{key, oldValue, newValue});
                }
            }
            logger.debug("配置文件重新加载完成");
        }

        // 通知变更（锁外回调）
        for (String[] change : changes) {
            fireConfigChange(change[0], change[1], change[2]);
        }
    }

    /**
     * 立即重新加载配置
     */
    public static void reload() {
        logger.info("手动触发配置重新加载");
        loadProperties();
    }

    // ==================== 业务配置方法 ====================

    /**
     * 读取存现关键字配置（自动去重、转小写）
     */
    public static Set<String> getDepositCashKeywords() {
        String keywordsStr = getProperty(
                AppConfig.CASH_DEPOSIT_KEYWORDS,
                AppConfig.CASH_DEPOSIT_KEYWORDS_DEFAULT
        );

        return Arrays.stream(keywordsStr.split("[,\uff0c\u3001]"))
                .map(String::trim)
                .map(String::toLowerCase)
                .filter(key -> !key.isEmpty())
                .collect(Collectors.toCollection(HashSet::new));
    }

    /**
     * 读取取现关键字配置（自动去重、转小写）
     */
    public static Set<String> getWithdrawCashKeywords() {
        String keywordsStr = getProperty(
                AppConfig.CASH_WITHDRAW_KEYWORDS,
                AppConfig.CASH_WITHDRAW_KEYWORDS_DEFAULT
        );

        return Arrays.stream(keywordsStr.split("[,\uff0c\u3001]"))
                .map(String::trim)
                .map(String::toLowerCase)
                .filter(key -> !key.isEmpty())
                .collect(Collectors.toCollection(HashSet::new));
    }

    /**
     * 获取关键字匹配模式（CONTAINS/EQUALS）
     */
    public static String getKeywordMatchMode() {
        String mode = getProperty(AppConfig.CASH_KEYWORD_MATCH_MODE, AppConfig.CASH_KEYWORD_MATCH_MODE_DEFAULT).toUpperCase();
        return Arrays.asList("CONTAINS", "EQUALS").contains(mode) ? mode : AppConfig.CASH_KEYWORD_MATCH_MODE_DEFAULT;
    }

    /**
     * 读取禁止科学计数法的字段列表
     */
    public static List<String> getNoScientificFields() {
        String fieldsStr = getProperty(
                AppConfig.NO_SCIENTIFIC_FIELDS,
                AppConfig.NO_SCIENTIFIC_FIELDS_DEFAULT
        );

        return Arrays.stream(fieldsStr.split(","))
                .map(String::trim)
                .filter(field -> !field.isEmpty())
                .collect(Collectors.toList());
    }

    /**
     * 读取目标表头配置
     */
    public static List<String> getTargetHeaders() {
        if (props.isEmpty()) {
            logger.debug("配置为空，使用自定义列名");
            return null;
        }

        String headersStr = getProperty(AppConfig.TARGET_HEADERS);
        if (headersStr == null) {
            logger.debug("未找到" + AppConfig.TARGET_HEADERS + "配置，使用自定义列名");
            return null;
        }

        List<String> headers = Arrays.stream(headersStr.split(","))
                .map(String::trim)
                .filter(col -> !col.isEmpty())
                .collect(Collectors.toList());

        if (headers.isEmpty()) {
            logger.debug(AppConfig.TARGET_HEADERS + "配置为空，使用自定义列名");
            return null;
        }

        logger.debug("加载目标表头：" + headers);
        return headers;
    }
    
    /**
     * 获取固定去重字段列表
     */
    public static List<String> getDeduplicationFields() {
        String fieldsStr = getProperty(AppConfig.DEDUPLICATION_FIELDS, AppConfig.DEDUPLICATION_FIELDS_DEFAULT);
        return Arrays.stream(fieldsStr.split(","))
                .map(String::trim)
                .filter(field -> !field.isEmpty())
                .distinct()
                .collect(Collectors.toList());
    }

    /**
     * 读取身份关键字列配置
     */
    public static List<String> getIdentityKeyColumns() {
        String keyColumnsStr = getProperty(
                "identity.key.columns",
                "账号,身份证号,姓名,手机号"
        );

        return Arrays.stream(keyColumnsStr.split(","))
                .map(String::trim)
                .filter(col -> !col.isEmpty())
                .distinct()
                .collect(Collectors.toList());
    }

    /**
     * 获取交易网点列名配置
     */
    public static String getTradeBranchColumnName() {
        return getProperty("column.trade.branch", "交易网点名称");
    }

    /**
     * 验证配置文件是否存在
     */
    public static boolean isConfigFileExists() {
        return new File(CONFIG_FILE_PATH).exists();
    }

    /**
     * 获取异常检测大额阈值
     */
    public static double getAnomalyLargeAmountThreshold() {
        try {
            String value = getProperty(AppConfig.ANOMALY_LARGE_AMOUNT_THRESHOLD, String.valueOf(AppConfig.ANOMALY_LARGE_AMOUNT_THRESHOLD_DEFAULT));
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            logger.warn(AppConfig.ANOMALY_LARGE_AMOUNT_THRESHOLD + "格式错误，使用默认值" + AppConfig.ANOMALY_LARGE_AMOUNT_THRESHOLD_DEFAULT);
            return AppConfig.ANOMALY_LARGE_AMOUNT_THRESHOLD_DEFAULT;
        }
    }

    /**
     * 获取资金流向追踪锚点金额阈值
     */
    public static double getFundFlowAnchorThreshold() {
        try {
            String value = getProperty(AppConfig.FUND_FLOW_ANCHOR_THRESHOLD, String.valueOf(AppConfig.FUND_FLOW_ANCHOR_THRESHOLD_DEFAULT));
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            logger.warn(AppConfig.FUND_FLOW_ANCHOR_THRESHOLD + "格式错误，使用默认值" + AppConfig.FUND_FLOW_ANCHOR_THRESHOLD_DEFAULT);
            return AppConfig.FUND_FLOW_ANCHOR_THRESHOLD_DEFAULT;
        }
    }

    /**
     * 获取拆分交易时间窗口（分钟）
     */
    public static int getSplittingWindowMinutes() {
        try {
            String value = getProperty(AppConfig.SPLITTING_WINDOW_MINUTES, String.valueOf(AppConfig.SPLITTING_WINDOW_MINUTES_DEFAULT));
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            logger.warn(AppConfig.SPLITTING_WINDOW_MINUTES + "格式错误，使用默认值" + AppConfig.SPLITTING_WINDOW_MINUTES_DEFAULT);
            return AppConfig.SPLITTING_WINDOW_MINUTES_DEFAULT;
        }
    }

    /**
     * 获取拆分交易金额阈值（元）
     */
    public static double getSplittingAmountThreshold() {
        try {
            String value = getProperty(AppConfig.SPLITTING_AMOUNT_THRESHOLD, String.valueOf(AppConfig.SPLITTING_AMOUNT_THRESHOLD_DEFAULT));
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            logger.warn(AppConfig.SPLITTING_AMOUNT_THRESHOLD + "格式错误，使用默认值" + AppConfig.SPLITTING_AMOUNT_THRESHOLD_DEFAULT);
            return AppConfig.SPLITTING_AMOUNT_THRESHOLD_DEFAULT;
        }
    }

    /**
     * 获取现金交易异常阈值（元）
     */
    public static double getCashAnomalyThreshold() {
        try {
            String value = getProperty(AppConfig.CASH_ANOMALY_THRESHOLD, String.valueOf(AppConfig.CASH_ANOMALY_THRESHOLD_DEFAULT));
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            logger.warn(AppConfig.CASH_ANOMALY_THRESHOLD + "格式错误，使用默认值" + AppConfig.CASH_ANOMALY_THRESHOLD_DEFAULT);
            return AppConfig.CASH_ANOMALY_THRESHOLD_DEFAULT;
        }
    }

    /**
     * 获取现金交易高风险阈值（元）
     */
    public static double getCashHighRiskThreshold() {
        try {
            String value = getProperty(AppConfig.CASH_HIGH_RISK_THRESHOLD, String.valueOf(AppConfig.CASH_HIGH_RISK_THRESHOLD_DEFAULT));
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            logger.warn(AppConfig.CASH_HIGH_RISK_THRESHOLD + "格式错误，使用默认值" + AppConfig.CASH_HIGH_RISK_THRESHOLD_DEFAULT);
            return AppConfig.CASH_HIGH_RISK_THRESHOLD_DEFAULT;
        }
    }

    /**
     * 获取高频交易阈值（笔数）
     */
    public static int getFrequentTransactionThreshold() {
        try {
            String value = getProperty(AppConfig.FREQUENT_TRANSACTION_THRESHOLD, String.valueOf(AppConfig.FREQUENT_TRANSACTION_THRESHOLD_DEFAULT));
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            logger.warn(AppConfig.FREQUENT_TRANSACTION_THRESHOLD + "格式错误，使用默认值" + AppConfig.FREQUENT_TRANSACTION_THRESHOLD_DEFAULT);
            return AppConfig.FREQUENT_TRANSACTION_THRESHOLD_DEFAULT;
        }
    }

    /**
     * 获取非常规时间最小金额阈值（元）
     * 小于此金额的非常规时间交易不视为异常（如结息等）
     */
    public static double getUnusualTimeMinAmount() {
        try {
            String value = getProperty(AppConfig.UNUSUAL_TIME_MIN_AMOUNT, String.valueOf(AppConfig.UNUSUAL_TIME_MIN_AMOUNT_DEFAULT));
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            logger.warn(AppConfig.UNUSUAL_TIME_MIN_AMOUNT + "格式错误，使用默认值" + AppConfig.UNUSUAL_TIME_MIN_AMOUNT_DEFAULT);
            return AppConfig.UNUSUAL_TIME_MIN_AMOUNT_DEFAULT;
        }
    }

    /**
     * 获取所有配置项（用于调试）
     */
    public static Properties getAllProperties() {
        return new Properties(props);
    }

    // ==================== 异常检测高级阈值 ====================

    /**
     * 获取转账高风险阈值（BigDecimal）
     */
    public static BigDecimal getHighRiskTransferThreshold() {
        return getBigDecimalProperty(AppConfig.HIGH_RISK_TRANSFER_THRESHOLD, AppConfig.HIGH_RISK_TRANSFER_THRESHOLD_DEFAULT);
    }

    /**
     * 获取极高风险倍数（BigDecimal）
     */
    public static BigDecimal getCriticalRiskMultiplier() {
        return getBigDecimalProperty(AppConfig.CRITICAL_RISK_MULTIPLIER, AppConfig.CRITICAL_RISK_MULTIPLIER_DEFAULT);
    }

    // ==================== 关联人分析阈值 ====================

    public static BigDecimal getRelationshipLargeNetInflow() {
        return getBigDecimalProperty(AppConfig.RELATIONSHIP_LARGE_NET_INFLOW, AppConfig.RELATIONSHIP_LARGE_NET_INFLOW_DEFAULT);
    }

    public static BigDecimal getRelationshipLargeTotalAmount() {
        return getBigDecimalProperty(AppConfig.RELATIONSHIP_LARGE_TOTAL_AMOUNT, AppConfig.RELATIONSHIP_LARGE_TOTAL_AMOUNT_DEFAULT);
    }

    public static BigDecimal getRelationshipVeryLargeTotalAmount() {
        return getBigDecimalProperty(AppConfig.RELATIONSHIP_VERY_LARGE_TOTAL_AMOUNT, AppConfig.RELATIONSHIP_VERY_LARGE_TOTAL_AMOUNT_DEFAULT);
    }

    public static BigDecimal getRelationshipAmountScoreDivisor() {
        return getBigDecimalProperty(AppConfig.RELATIONSHIP_AMOUNT_SCORE_DIVISOR, AppConfig.RELATIONSHIP_AMOUNT_SCORE_DIVISOR_DEFAULT);
    }

    public static BigDecimal getRelationshipNetFlowSuspicion() {
        return getBigDecimalProperty(AppConfig.RELATIONSHIP_NET_FLOW_SUSPICION, AppConfig.RELATIONSHIP_NET_FLOW_SUSPICION_DEFAULT);
    }

    public static BigDecimal getRelationshipLargeNetFlowRisk() {
        return getBigDecimalProperty(AppConfig.RELATIONSHIP_LARGE_NET_FLOW_RISK, AppConfig.RELATIONSHIP_LARGE_NET_FLOW_RISK_DEFAULT);
    }

    // ==================== 账户画像阈值 ====================

    public static BigDecimal getProfileLargeAmountThreshold() {
        return getBigDecimalProperty(AppConfig.PROFILE_LARGE_AMOUNT_THRESHOLD, AppConfig.PROFILE_LARGE_AMOUNT_THRESHOLD_DEFAULT);
    }

    public static BigDecimal getProfileNetFlowCritical() {
        return getBigDecimalProperty(AppConfig.PROFILE_NET_FLOW_CRITICAL, AppConfig.PROFILE_NET_FLOW_CRITICAL_DEFAULT);
    }

    public static BigDecimal getProfileNetFlowHigh() {
        return getBigDecimalProperty(AppConfig.PROFILE_NET_FLOW_HIGH, AppConfig.PROFILE_NET_FLOW_HIGH_DEFAULT);
    }

    public static BigDecimal getProfileNetFlowMedium() {
        return getBigDecimalProperty(AppConfig.PROFILE_NET_FLOW_MEDIUM, AppConfig.PROFILE_NET_FLOW_MEDIUM_DEFAULT);
    }

    public static double getProfileConcentrationHigh() {
        return getDoubleProperty(AppConfig.PROFILE_CONCENTRATION_HIGH, AppConfig.PROFILE_CONCENTRATION_HIGH_DEFAULT);
    }

    public static double getProfileConcentrationMedium() {
        return getDoubleProperty(AppConfig.PROFILE_CONCENTRATION_MEDIUM, AppConfig.PROFILE_CONCENTRATION_MEDIUM_DEFAULT);
    }

    public static double getProfileConcentrationLow() {
        return getDoubleProperty(AppConfig.PROFILE_CONCENTRATION_LOW, AppConfig.PROFILE_CONCENTRATION_LOW_DEFAULT);
    }

    public static int getProfileRelatedAccountsHigh() {
        return getIntProperty(AppConfig.PROFILE_RELATED_ACCOUNTS_HIGH, AppConfig.PROFILE_RELATED_ACCOUNTS_HIGH_DEFAULT);
    }

    public static int getProfileRelatedAccountsMedium() {
        return getIntProperty(AppConfig.PROFILE_RELATED_ACCOUNTS_MEDIUM, AppConfig.PROFILE_RELATED_ACCOUNTS_MEDIUM_DEFAULT);
    }

    public static int getProfileRelatedAccountsLow() {
        return getIntProperty(AppConfig.PROFILE_RELATED_ACCOUNTS_LOW, AppConfig.PROFILE_RELATED_ACCOUNTS_LOW_DEFAULT);
    }

    public static int getProfileRiskScoreHigh() {
        return getIntProperty(AppConfig.PROFILE_RISK_SCORE_HIGH, AppConfig.PROFILE_RISK_SCORE_HIGH_DEFAULT);
    }

    public static int getProfileRiskScoreMedium() {
        return getIntProperty(AppConfig.PROFILE_RISK_SCORE_MEDIUM, AppConfig.PROFILE_RISK_SCORE_MEDIUM_DEFAULT);
    }

    // ==================== 通用类型安全读取辅助 ====================

    private static BigDecimal getBigDecimalProperty(String key, double defaultValue) {
        try {
            String value = getProperty(key, String.valueOf(defaultValue));
            return new BigDecimal(value);
        } catch (NumberFormatException e) {
            logger.warn(key + "格式错误，使用默认值" + defaultValue);
            return BigDecimal.valueOf(defaultValue);
        }
    }

    /**
     * 读取风险评估器权重（0-100），非法值回退默认权重。
     * 9 个评估器的权重统一由 application.properties 的 risk.evaluator.* 配置，
     * 不再在评估器构造函数中散落硬编码。
     */
    public static int getRiskEvaluatorWeight(String key, int defaultWeight) {
        int weight = getIntProperty(key, defaultWeight);
        if (weight < 0 || weight > 100) {
            logger.warn(key + " 权重超出 [0,100]，使用默认值" + defaultWeight);
            return defaultWeight;
        }
        return weight;
    }

    private static double getDoubleProperty(String key, double defaultValue) {
        try {
            String value = getProperty(key, String.valueOf(defaultValue));
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            logger.warn(key + "格式错误，使用默认值" + defaultValue);
            return defaultValue;
        }
    }

    private static int getIntProperty(String key, int defaultValue) {
        try {
            String value = getProperty(key, String.valueOf(defaultValue));
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            logger.warn(key + "格式错误，使用默认值" + defaultValue);
            return defaultValue;
        }
    }

    /**
     * 配置变更监听器接口
     */
    public interface ConfigChangeListener {
        /**
         * 配置变更回调
         * @param key 配置键
         * @param oldValue 旧值
         * @param newValue 新值
         */
        void onConfigChanged(String key, String oldValue, String newValue);
    }
}