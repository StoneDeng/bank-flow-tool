package com.bankflow.analysis;

import com.bankflow.util.PlateNormalizer;

import java.util.*;

/**
 * 车牌碰撞分析器。
 * <p>把车辆登记的号牌、同车违章的号牌、机动车违章信息的号牌合并到同一个车牌池，
 * 按归一化车牌分组，只保留关联到两个及以上不同人的车牌，按人数降序输出。
 * <p>与地址碰撞（{@link AddressAnalyzer}）同构：Entry → 归一化 key → 分组 → 过滤 → 排序。
 */
public class PlateCollisionAnalyzer {

    // ==================== 数据模型 ====================

    /** 一条"人—车牌"关联记录 */
    public static class PlateEntry {
        public String personName;    // 人员/主体
        public String plateNumber;   // 原始号牌（展示用）
        public String plateType;     // 号牌种类
        public String source;        // 数据来源（公安部机动车/同车违章/机动车违章信息）
        public String entryType;     // 记录类型（车辆登记/同车违章/机动车违章）
        public String eventTime;     // 违法时间（车辆登记为空）
        public String registerDate;  // 初次登记日期（车辆登记使用，其他来源为空）
        public String location;      // 违法地址/地点
        public String processOrg;    // 处理机关
        public String violationCode; // 违法行为代码（原样）
        public boolean violation;    // 是否违法记录（参与违法次数统计）

        public PlateEntry(String personName, String plateNumber, String plateType, String source,
                          String entryType, String eventTime, String location,
                          String processOrg, String violationCode, boolean violation) {
            this.personName = personName;
            this.plateNumber = plateNumber;
            this.plateType = plateType;
            this.source = source;
            this.entryType = entryType;
            this.eventTime = eventTime;
            this.location = location;
            this.processOrg = processOrg;
            this.violationCode = violationCode;
            this.violation = violation;
        }
    }

    /** 一个车牌分组的碰撞结果 */
    public static class PlateCollisionResult {
        public String normalizedPlate;                 // 归一化车牌（key）
        public String displayPlate;                    // 展示用车牌（原始写法）
        public List<PlateEntry> entries = new ArrayList<>();
        public Set<String> personNames = new LinkedHashSet<>();   // 归一化后的人名，用于人数统计
        public Set<String> plateTypes = new LinkedHashSet<>();
        public Set<String> sources = new LinkedHashSet<>();
        public int violationCount;                     // 违法次数
        public String timeSpan = "";                   // 违法时间跨度
    }

    /** 分析结果：全部条目 + 碰撞结果 */
    public static class PlateCollisionAnalysisResult {
        public List<PlateEntry> entries = new ArrayList<>();
        public List<PlateCollisionResult> collisions = new ArrayList<>();
    }

    // ==================== 分组与碰撞 ====================

    /**
     * 按归一化车牌分组（无效车牌如「无」直接丢弃）。
     */
    public Map<String, List<PlateEntry>> groupByPlate(List<PlateEntry> entries) {
        Map<String, List<PlateEntry>> index = new LinkedHashMap<>();
        if (entries == null) return index;
        for (PlateEntry entry : entries) {
            if (entry == null) continue;
            String key = PlateNormalizer.normalize(entry.plateNumber);
            if (key.isEmpty()) continue;
            index.computeIfAbsent(key, k -> new ArrayList<>()).add(entry);
        }
        return index;
    }

    /**
     * 执行车牌碰撞：按车牌分组 → 统计不同人 → 只保留 ≥2 人 → 按人数降序。
     */
    public PlateCollisionAnalysisResult analyze(List<PlateEntry> entries) {
        PlateCollisionAnalysisResult result = new PlateCollisionAnalysisResult();
        if (entries != null) {
            for (PlateEntry entry : entries) {
                if (entry != null) result.entries.add(entry);
            }
        }

        for (Map.Entry<String, List<PlateEntry>> group : groupByPlate(result.entries).entrySet()) {
            PlateCollisionResult collision = new PlateCollisionResult();
            collision.normalizedPlate = group.getKey();
            collision.entries = group.getValue();

            String display = "";
            // 违法次数按"违法事件"去重：同一条同车违章会同时产生主体与同车人两条 entry，
            // 直接数 entry 会把一次违法算成两次
            Set<String> violationEvents = new LinkedHashSet<>();
            int entrySeq = 0;
            for (PlateEntry entry : collision.entries) {
                String normName = AddressAnalyzer.normalizePersonName(entry.personName);
                if (!normName.isEmpty()) collision.personNames.add(normName);
                if (entry.plateType != null && !entry.plateType.trim().isEmpty()) {
                    collision.plateTypes.add(entry.plateType.trim());
                }
                if (entry.source != null && !entry.source.trim().isEmpty()) {
                    collision.sources.add(entry.source.trim());
                }
                if (entry.violation) {
                    String signature = nullToEmpty(entry.eventTime) + "|"
                            + nullToEmpty(entry.location) + "|"
                            + nullToEmpty(entry.violationCode);
                    violationEvents.add("||".equals(signature) ? "entry#" + (entrySeq++) : signature);
                }
                if (display.isEmpty() && entry.plateNumber != null && !entry.plateNumber.trim().isEmpty()) {
                    display = entry.plateNumber.trim();
                }
            }
            collision.violationCount = violationEvents.size();
            collision.displayPlate = display.isEmpty() ? collision.normalizedPlate : display;
            collision.timeSpan = buildTimeSpan(collision.entries);

            if (collision.personNames.size() >= 2) {
                result.collisions.add(collision);
            }
        }

        result.collisions.sort((a, b) -> {
            int byPerson = Integer.compare(b.personNames.size(), a.personNames.size());
            if (byPerson != 0) return byPerson;
            return Integer.compare(b.violationCount, a.violationCount);
        });
        return result;
    }

    /**
     * 违法时间跨度：取所有记录中日期的最大/最小值，格式 "yyyy-MM-dd ~ yyyy-MM-dd"；
     * 只有一个日期时只显示该日期，无日期时为空串。
     */
    private String buildTimeSpan(List<PlateEntry> entries) {
        String min = null;
        String max = null;
        for (PlateEntry entry : entries) {
            String date = datePart(entry.eventTime);
            if (date.isEmpty()) continue;
            if (min == null || date.compareTo(min) < 0) min = date;
            if (max == null || date.compareTo(max) > 0) max = date;
        }
        if (min == null) return "";
        return min.equals(max) ? min : min + " ~ " + max;
    }

    /** 取时间字符串的日期部分并统一为 yyyy-MM-dd；无法识别返回空串 */
    private String datePart(String time) {
        if (time == null) return "";
        String s = time.trim().replace('/', '-').replace('.', '-');
        if (s.length() < 10) return "";
        String date = s.substring(0, 10);
        return date.matches("\\d{4}-\\d{2}-\\d{2}") ? date : "";
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
