package com.bankflow.risk.concern;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class ConcernRuleEngine {
    private final List<ConcernRule> rules;

    public ConcernRuleEngine(List<ConcernRule> rules) {
        this.rules = new ArrayList<>(rules);
    }

    public ConcernResult evaluate(ConcernMetrics metrics, ConcernContext context) {
        if (metrics == null || context == null) {
            throw new IllegalArgumentException("关注点指标和上下文不能为空");
        }
        ConcernResult result = new ConcernResult(context.getSubject(),
                context.getDataSourceStatuses(), context.getAnalysisRunId(),
                context.getRulesetVersion(), context.getMetricSchemaVersion(), LocalDateTime.now());

        List<ConcernItem> items = new ArrayList<>();
        for (ConcernRule rule : rules) {
            try {
                ConcernItem item = rule.evaluate(metrics, context);
                if (item == null) {
                    item = unknown(rule, "规则未返回结果");
                }
                items.add(item);
            } catch (Exception ex) {
                items.add(unknown(rule, "规则执行失败：" + ex.getMessage()));
            }
        }

        items.sort(ConcernRuleEngine::compare);
        result.addAll(items);
        result.recalculateLevel();
        return result;
    }

    private static ConcernItem unknown(ConcernRule rule, String reason) {
        return new ConcernItem(rule.getId(), rule.getName(), rule.getLevel(), rule.getDisplayOrder())
                .status(ConcernStatus.UNKNOWN)
                .dataStatus(ConcernDataStatus.MISSING)
                .unknownReason(reason);
    }

    private static int compare(ConcernItem left, ConcernItem right) {
        int status = Integer.compare(statusRank(left.getStatus()), statusRank(right.getStatus()));
        if (status != 0) return status;
        int level = Integer.compare(left.getLevel().ordinal(), right.getLevel().ordinal());
        if (level != 0) return level;
        return Integer.compare(left.getDisplayOrder(), right.getDisplayOrder());
    }

    private static int statusRank(ConcernStatus status) {
        switch (status) {
            case HIT:
                return 0;
            case UNKNOWN:
                return 1;
            case NOT_HIT:
            default:
                return 2;
        }
    }
}
