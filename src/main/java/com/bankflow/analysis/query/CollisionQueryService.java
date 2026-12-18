package com.bankflow.analysis.query;

import com.bankflow.analysis.CollisionAnalyzer;
import com.bankflow.model.CounterpartyRelation;

import java.util.List;
import java.util.Map;

/**
 * 交集（跨主体碰撞）分析查询服务。
 * <p>
 * 把原来散落在 {@code CollisionAnalysisTab} 里的「新建分析器 + 执行全量碰撞分析」收到分析层，
 * 页签只保留后台任务、取消与数据版本校验。分析器本身无状态（仅复用一个日期解析器），
 * 因此以 final 字段常驻，与小数据量下反复新建等价。
 */
public class CollisionQueryService {

    private final CollisionAnalyzer analyzer = new CollisionAnalyzer();

    /** 全量碰撞分析：主体关系表 → 碰撞点列表 + 碰撞矩阵 */
    public CollisionAnalyzer.CollisionResult analyze(Map<String, List<CounterpartyRelation>> relations) {
        return analyzer.analyze(relations);
    }
}
