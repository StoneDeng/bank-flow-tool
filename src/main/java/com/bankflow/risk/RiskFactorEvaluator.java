package com.bankflow.risk;

import com.bankflow.util.BankFlowLogger;

import java.util.ArrayList;
import java.util.List;

public abstract class RiskFactorEvaluator {

    protected static final BankFlowLogger log = BankFlowLogger.getLogger(RiskFactorEvaluator.class);

    protected String name;
    protected int maxScore;
    protected int weight;

    public RiskFactorEvaluator(String name, int maxScore, int weight) {
        this.name = name;
        this.maxScore = maxScore;
        this.weight = weight;
    }

    public abstract RiskFactorResult evaluate(List<List<String>> data, String targetPerson);

    public String getName() { return name; }
    public int getMaxScore() { return maxScore; }
    public int getWeight() { return weight; }
}