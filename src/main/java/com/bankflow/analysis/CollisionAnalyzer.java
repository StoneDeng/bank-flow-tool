package com.bankflow.analysis;

import com.bankflow.model.CounterpartyRelation;
import com.bankflow.util.DateTimeParser;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 跨主体碰撞分析引擎
 * 发现多个分析主体之间的隐藏关联：共同关联人（碰撞点）和传递链条
 */
public class CollisionAnalyzer {

    /** 日期解析器（复用，避免重复创建） */
    private final DateTimeParser parser = new DateTimeParser(s -> {});

    /** 时间衰减最小值：避免远古数据完全被忽略 */
    private static final double MIN_TIME_DECAY = 0.1;

    /** 碰撞点：某个关联人出现在多个主体的列表中 */
    public static class CollisionPoint {
        private final String personName;
        private final List<CollisionEntry> entries = new ArrayList<>();
        private final Set<String> subjectSet = new HashSet<>(); // 增量维护，避免重复计算
        private int subjectCount;
        private double collisionScore;
        // 缓存计算结果
        private Integer cachedRelationTypeCount;
        private Double cachedTotalAmount;
        /** 交集人本人流水的往来金额（多源关系金额常为0时以此兜底） */
        private Double totalAmountOverride;

        public CollisionPoint(String personName) {
            this.personName = personName;
        }

        public void addEntry(String subjectName, CounterpartyRelation relation) {
            entries.add(new CollisionEntry(subjectName, relation));
            subjectSet.add(subjectName);
            subjectCount = subjectSet.size();
            // 清除缓存
            cachedRelationTypeCount = null;
            cachedTotalAmount = null;
        }

        public String getPersonName() { return personName; }
        public List<CollisionEntry> getEntries() { return entries; }
        public int getSubjectCount() { return subjectCount; }
        public double getCollisionScore() { return collisionScore; }
        public void setCollisionScore(double score) { this.collisionScore = score; }

        /** 涉及的关系类型数（缓存） */
        public int getRelationTypeCount() {
            if (cachedRelationTypeCount == null) {
                cachedRelationTypeCount = (int) entries.stream()
                    .map(e -> e.relation.getRelationshipType())
                    .filter(Objects::nonNull)
                    .distinct().count();
            }
            return cachedRelationTypeCount;
        }

        /** 涉及的总交易金额（缓存） */
        public double getTotalAmount() {
            if (totalAmountOverride != null) return totalAmountOverride;
            if (cachedTotalAmount == null) {
                double sum = 0;
                for (CollisionEntry e : entries) {
                    if (e.relation == null) continue;
                    double amount = Math.abs(e.relation.getTotalAmount());
                    if (!Double.isFinite(amount) || amount == 0) {
                        // 金额带负号或 totalAmount 未累加时，用转入+转出兜底
                        double in = Math.abs(e.relation.getInAmount());
                        double out = Math.abs(e.relation.getOutAmount());
                        amount = Double.isFinite(in) && Double.isFinite(out) ? in + out : 0;
                    }
                    if (Double.isFinite(amount) && amount > 0) sum += amount;
                }
                cachedTotalAmount = sum;
            }
            return cachedTotalAmount;
        }

        /** 碰撞星级（1-5） */
        public int getStarLevel() {
            double score = Double.isFinite(collisionScore) ? collisionScore : 0;
            if (score >= 100) return 5;
            if (score >= 50) return 4;
            if (score >= 20) return 3;
            if (score >= 5) return 2;
            return 1;
        }

        /** 交集人本人流水的往来金额兜底（大于 entry 汇总时生效） */
        public void setTotalAmountOverride(double amount) { this.totalAmountOverride = amount; }

        /** 重置缓存（评分更新后调用） */
        public void resetCache() {
            cachedRelationTypeCount = null;
            cachedTotalAmount = null;
        }
    }

    /** 碰撞条目：某主体与碰撞人的关系 */
    public static class CollisionEntry {
        public final String subjectName;
        public final CounterpartyRelation relation;

        public CollisionEntry(String subjectName, CounterpartyRelation relation) {
            this.subjectName = subjectName;
            this.relation = relation;
        }

        public String getSubjectName() { return subjectName; }
        public CounterpartyRelation getRelation() { return relation; }
    }

    /** 链条：A→X→B 形式的传递路径 */
    public static class CollisionChain {
        private final String from;      // 起点主体
        private final String via;       // 中间人（碰撞点）
        private final String to;        // 终点主体
        private final String viaRelation; // 中间人与终点的关系类型

        public CollisionChain(String from, String via, String to, String viaRelation) {
            this.from = from;
            this.via = via;
            this.to = to;
            this.viaRelation = viaRelation;
        }

        public String getFrom() { return from; }
        public String getVia() { return via; }
        public String getTo() { return to; }
        public String getViaRelation() { return viaRelation; }

        @Override
        public String toString() {
            return from + " → " + via + " → " + to + " (" + viaRelation + ")";
        }
    }

    /** 碰撞分析结果 */
    public static class CollisionResult {
        private final List<CollisionPoint> collisionPoints = new ArrayList<>();
        private final List<CollisionChain> chains = new ArrayList<>();
        private final List<String> subjectNames = new ArrayList<>();
        /** 碰撞矩阵：subjectNames[i] vs subjectNames[j] 的共同关联人数 */
        private int[][] matrix;

        public List<CollisionPoint> getCollisionPoints() { return collisionPoints; }
        public List<CollisionChain> getChains() { return chains; }
        public List<String> getSubjectNames() { return subjectNames; }
        public int[][] getMatrix() { return matrix; }

        /** 获取指定碰撞人在某对主体间的碰撞详情 */
        public List<CollisionPoint> getCollisionsBetween(String subjectA, String subjectB) {
            return collisionPoints.stream()
                .filter(cp -> cp.getEntries().stream().anyMatch(e -> e.subjectName.equals(subjectA))
                           && cp.getEntries().stream().anyMatch(e -> e.subjectName.equals(subjectB)))
                .collect(Collectors.toList());
        }
    }

    /**
     * 执行碰撞分析
     * @param counterpartyRelations 每个主体的关联人列表
     * @return 碰撞分析结果
     */
    public CollisionResult analyze(Map<String, List<CounterpartyRelation>> counterpartyRelations) {
        CollisionResult result = new CollisionResult();
        if (counterpartyRelations == null || counterpartyRelations.size() < 2) {
            return result;
        }

        // 主体列表（保持顺序）
        List<String> subjects = new ArrayList<>(counterpartyRelations.keySet());
        result.subjectNames.addAll(subjects);

        // Step 1: 构建 关联人姓名 → [(主体, 关系)] 索引
        Map<String, List<CollisionEntry>> index = new LinkedHashMap<>();
        for (String subject : subjects) {
            List<CounterpartyRelation> relations = counterpartyRelations.get(subject);
            if (relations == null) continue;
            for (CounterpartyRelation rel : relations) {
                String counterName = rel.getToPerson();
                if (counterName == null || counterName.isEmpty()) continue;
                // 仅排除主体本人（本人不应作为自己的碰撞点），
                // 其他目标人员允许作为碰撞点：如A同时与B、C有往来，则A是B、C的碰撞点
                if (counterName.equals(subject)) continue;
                index.computeIfAbsent(counterName, k -> new ArrayList<>())
                     .add(new CollisionEntry(subject, rel));
            }
        }

        // Step 2: 筛选碰撞点（出现≥2个不同主体）
        LocalDate today = LocalDate.now();
        for (Map.Entry<String, List<CollisionEntry>> entry : index.entrySet()) {
            List<CollisionEntry> entries = entry.getValue();
            long distinctSubjects = entries.stream()
                .map(e -> e.subjectName).distinct().count();
            if (distinctSubjects >= 2) {
                CollisionPoint point = new CollisionPoint(entry.getKey());
                for (CollisionEntry ce : entries) {
                    point.addEntry(ce.subjectName, ce.relation);
                }
                // 碰撞强度 = 主体数 × 关系类型数 × sqrt(总金额) × 时间衰减
                // sqrt 保留金额差异但不过度放大；时间衰减让近期碰撞权重更高
                // 金额以交集人本人流水为准（与"涉及主体表"口径一致）：
                // 多源关系（同住/同车等）金额为 0，会让星级和列表金额同时失真
                double amount = point.getTotalAmount();
                List<CounterpartyRelation> viaRels = counterpartyRelations.get(point.getPersonName());
                if (viaRels != null) {
                    Set<String> involved = point.getEntries().stream()
                        .map(e -> e.subjectName).collect(Collectors.toSet());
                    double viaAmount = 0;
                    for (CounterpartyRelation rel : viaRels) {
                        if (rel.getToPerson() == null || !involved.contains(rel.getToPerson())) continue;
                        double amt = Math.abs(rel.getTotalAmount());
                        if (!Double.isFinite(amt) || amt == 0) {
                            amt = Math.abs(rel.getInAmount()) + Math.abs(rel.getOutAmount());
                        }
                        if (Double.isFinite(amt)) viaAmount += amt;
                    }
                    if (viaAmount > amount) {
                        point.setTotalAmountOverride(viaAmount);
                        amount = viaAmount;
                    }
                }
                double amountFactor = Math.sqrt(Math.max(0, amount));
                double timeDecay = calculateTimeDecay(point, today);
                double score = point.getSubjectCount() * point.getRelationTypeCount()
                    * amountFactor * timeDecay;
                point.setCollisionScore(Double.isFinite(score) ? score : 0);
                point.resetCache(); // 评分后清除缓存，后续UI读取重新计算
                result.collisionPoints.add(point);
            }
        }

        // 按碰撞强度降序排列
        result.collisionPoints.sort((a, b) -> Double.compare(b.getCollisionScore(), a.getCollisionScore()));

        // Step 3: 构建碰撞矩阵（预建索引避免 O(n) 查找）
        int n = subjects.size();
        Map<String, Integer> subjectIndex = new HashMap<>();
        for (int i = 0; i < n; i++) subjectIndex.put(subjects.get(i), i);

        int[][] matrix = new int[n][n];
        for (CollisionPoint cp : result.collisionPoints) {
            Set<String> involvedSubjects = cp.getEntries().stream()
                .map(e -> e.subjectName).collect(Collectors.toSet());
            List<String> subjectList = new ArrayList<>(involvedSubjects);
            for (int i = 0; i < subjectList.size(); i++) {
                Integer idxA = subjectIndex.get(subjectList.get(i));
                if (idxA == null) continue;
                for (int j = i + 1; j < subjectList.size(); j++) {
                    Integer idxB = subjectIndex.get(subjectList.get(j));
                    if (idxB != null) {
                        matrix[idxA][idxB]++;
                        matrix[idxB][idxA]++;
                    }
                }
            }
        }
        result.matrix = matrix;

        // Step 4: 链条检测（深度2）：A→X→B
        // X是碰撞点，且X本身也是某个主体（即counterpartyRelations中有X的关联人列表）
        // 或者：A的关联人X，X的关联人列表中包含B（B也是主体）
        Set<String> subjectSet = new HashSet<>(subjects);
        for (CollisionPoint cp : result.collisionPoints) {
            String via = cp.getPersonName();
            // 检查 via 是否也有自己的关联人列表（via 本身也是一个被分析的主体）
            List<CounterpartyRelation> viaRelations = counterpartyRelations.get(via);
            if (viaRelations != null) {
                // via 是主体之一，检查 via 的关联人中是否包含其他主体
                for (CounterpartyRelation viaRel : viaRelations) {
                    String target = viaRel.getToPerson();
                    if (target != null && subjectSet.contains(target) && !target.equals(via)) {
                        // 找到链条：某主体 → via → target
                        for (CollisionEntry ce : cp.getEntries()) {
                            if (!ce.subjectName.equals(target)) {
                                result.chains.add(new CollisionChain(
                                    ce.subjectName, via, target, viaRel.getRelationshipType()));
                            }
                        }
                    }
                }
            } else {
                // via 不是被分析主体，深度2链条要求中间人必须有已知关联人列表，跳过
            }
        }

        // 去重链条
        Set<String> chainKeys = new HashSet<>();
        result.chains.removeIf(chain -> {
            String key = chain.getFrom() + "|" + chain.getVia() + "|" + chain.getTo();
            return !chainKeys.add(key);
        });

        return result;
    }

    /**
     * 计算时间衰减因子：最近交易距今越近，碰撞强度越高。
     * 取碰撞点所有关系中最近的 lastTime，按距今天数指数衰减（半衰期约253天）。
     * 如果 lastTime 缺失或解析失败，返回 1.0（不衰减）。
     * 最小衰减值为 {@link #MIN_TIME_DECAY}，避免远古数据完全被忽略。
     */
    private double calculateTimeDecay(CollisionPoint point, LocalDate today) {
        String latestTime = null;
        for (CollisionEntry entry : point.getEntries()) {
            String lt = entry.relation.getLastTime();
            if (lt != null && !lt.isEmpty()) {
                if (latestTime == null || lt.compareTo(latestTime) > 0) {
                    latestTime = lt;
                }
            }
        }
        if (latestTime == null || latestTime.isEmpty()) return 1.0;

        LocalDate lastDate = null;
        try {
            java.time.LocalDateTime dt = parser.parse(latestTime);
            if (dt != null) lastDate = dt.toLocalDate();
        } catch (Exception ignored) {}
        if (lastDate == null) return 1.0;

        long days = ChronoUnit.DAYS.between(lastDate, today);
        if (days < 0) days = 0; // 未来日期按0天算
        return Math.max(MIN_TIME_DECAY, Math.exp(-days / 365.0));
    }
}
