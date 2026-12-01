package com.bankflow.risk.concern;

public interface ConcernRule {
    String getId();

    String getName();

    ConcernLevel getLevel();

    int getDisplayOrder();

    ConcernItem evaluate(ConcernMetrics metrics, ConcernContext context);
}
