package com.bankflow.model;

/**
 * 多源数据源标识。
 *
 * 收敛此前散落在 CaseScanner、MultiSourceIntegrationService、FamilyAssetTab、
 * ConcernMetricsAssembler 中的 snake_case 字符串与中文标签：
 * 解析器通过 {@code DataSourceParser.getKey()} 声明自己属于哪个数据源，
 * 采集状态、界面取数、规则判断统一用本枚举，不再各自硬编码字符串。
 *
 * code 为原有 source_type 值，保持不变以保证日志可 grep、口径不漂移；
 * label 为界面/报告展示名，与改造前 CaseScanner 的 sourceLabel 完全一致。
 */
public enum DataSourceKey {

    SAME_CAR("same_car", "同车违章"),
    TRAFFIC_VIOLATION("traffic_violation", "机动车违章信息"),
    RAILWAY("railway", "铁路同行"),
    FLIGHT("flight", "航空同行"),
    TAX("tax", "国税申报"),
    PROPERTY("property", "房产登记"),
    VEHICLE("vehicle", "车辆登记"),
    CREDIT("credit", "征信报告"),
    ENTRY_EXIT("entry_exit", "出入境"),
    BUSINESS("business", "企业登记"),
    EXPRESS("express", "快递"),
    HOUSEHOLD("household", "户籍"),
    BANK_ACCOUNT("bank_account", "银行账户信息"),
    /** 银行流水不是多源目录解析器产出，仅用于界面按同一套状态口径取数 */
    BANK_FLOW("bank_flow", "银行流水");

    private final String code;
    private final String label;

    DataSourceKey(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String getCode() {
        return code;
    }

    public String getLabel() {
        return label;
    }

    /** 按原 source_type 字符串反查；未知值返回 null（调用方自行决定兜底） */
    public static DataSourceKey fromCode(String code) {
        if (code == null) return null;
        for (DataSourceKey key : values()) {
            if (key.code.equals(code)) return key;
        }
        return null;
    }
}
