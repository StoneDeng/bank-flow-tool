package com.bankflow.risk;

import com.bankflow.util.BankFlowLogger;

import java.util.ArrayList;
import java.util.List;

public abstract class RiskFactorEvaluator {

    protected static final BankFlowLogger log = BankFlowLogger.getLogger(RiskFactorEvaluator.class);

    protected String name;
    protected int weight;

    public RiskFactorEvaluator(String name, int weight) {
        this.name = name;
        this.weight = weight;
    }

    public abstract RiskFactorResult evaluate(List<List<String>> data, String targetPerson);

    public String getName() { return name; }

    /** 满分唯一来源：配置权重（maxScore ≡ weight），不再单独保存满分常量 */
    public int getMaxScore() { return weight; }

    public int getWeight() { return weight; }
}
