package com.bankflow.util;

/**
 * 交易主体分型器
 * <p>
 * 银行流水里的对方名称既可能是自然人，也可能是企业/机构。以企业为圆心做流水分析前，
 * 需要先把「人」和「企业」分开。这里采用启发式判定：不追求 100% 准确，
 * 只保证常见企业形态能被稳定识别出来。
 * <p>
 * 判定顺序：强特征词 → 括号 → 长度≥4 且以机构尾字结尾。
 */
public final class EntityClassifier {

    private EntityClassifier() {}

    /** 强特征词：出现即判定为机构（多为企业/机构名称的完整词根） */
    private static final String[] ORGANIZATION_KEYWORDS = {
            "公司", "集团", "企业", "控股", "银行", "支行", "分行", "信用社", "合作社",
            "事务所", "工作室", "经营部", "服务部", "门市部", "研究院", "研究所",
            "学院", "学校", "小学", "中学", "大学", "幼儿园", "医院", "卫生院", "药房",
            "协会", "学会", "基金会", "委员会", "商会", "总会", "商行", "超市", "商场",
            "宾馆", "酒店", "饭店", "旅馆", "工厂", "农场", "林场", "养殖场", "收费站",
            "个体户", "工商户", "合伙", "集团有限", "股份有限公司", "有限责任公司"
    };

    /** 机构尾字：仅当名称长度≥4 时生效，避免与 2~3 字自然人姓名冲突 */
    private static final String ORGANIZATION_TAILS = "厂店馆站场社所部局处署院行";

    /**
     * 判断名称是否为机构（企业、个体工商户、机关事业单位、社会组织等）
     */
    public static boolean isOrganization(String name) {
        if (name == null) return false;
        String n = name.replaceAll("\\s+", "");
        if (n.isEmpty()) return false;

        for (String kw : ORGANIZATION_KEYWORDS) {
            if (n.contains(kw)) return true;
        }
        // 带括号的名称基本是机构（如「XX（有限合伙）」「XX(普通合伙)」）
        if (n.indexOf('（') >= 0 || n.indexOf('(') >= 0) return true;
        // 4 字以上且以机构尾字结束
        if (n.length() >= 4) {
            return ORGANIZATION_TAILS.indexOf(n.charAt(n.length() - 1)) >= 0;
        }
        return false;
    }

    /** 判断名称是否为自然人 */
    public static boolean isPerson(String name) {
        return name != null && !name.trim().isEmpty() && !isOrganization(name);
    }

    /** 分型标签（用于列表徽标展示） */
    public static String label(String name) {
        return isOrganization(name) ? "企业" : "个人";
    }
}
