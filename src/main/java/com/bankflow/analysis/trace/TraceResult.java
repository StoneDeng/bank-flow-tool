package com.bankflow.analysis.trace;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 一次资金追踪的计算结果。
 * <p>
 * 行号均为原始数据行号对应的模型行号（第 0 行是表头，模型行号 = 原始行号 - 1），
 * 界面据此排序、筛选与高亮。
 */
public class TraceResult {

    private final Set<Integer> pathRows;
    private final boolean loop;
    private final int lastStepCandidateCount;
    private final Set<Integer> previousAccountMatchedRows;

    public TraceResult(Set<Integer> pathRows, boolean loop, int lastStepCandidateCount,
                       Set<Integer> previousAccountMatchedRows) {
        this.pathRows = pathRows != null ? pathRows : new LinkedHashSet<>();
        this.loop = loop;
        this.lastStepCandidateCount = lastStepCandidateCount;
        this.previousAccountMatchedRows = previousAccountMatchedRows != null
                ? previousAccountMatchedRows : Collections.<Integer>emptySet();
    }

    /** 追踪路径中的全部行（含起始行，按发现顺序） */
    public Set<Integer> getPathRows() {
        return pathRows;
    }

    /** 是否疑似循环（资金回流到起点账号） */
    public boolean hasLoop() {
        return loop;
    }

    /** 最后一步的候选数（界面提示"本步 N 个候选"） */
    public int getLastStepCandidateCount() {
        return lastStepCandidateCount;
    }

    /** 通过曾用账号匹配到的行（界面显示账号变更提示） */
    public Set<Integer> getPreviousAccountMatchedRows() {
        return previousAccountMatchedRows;
    }
}
