package com.bankflow.analysis.query;

import com.bankflow.analysis.FundFlowAnalyzer;
import com.bankflow.analysis.FundFlowAnalyzer.FundPath;
import com.bankflow.model.BurstPeriod;
import com.bankflow.model.TransactionRecord;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 企业资金链路查询服务。
 * <p>
 * 把原 {@code FundBurstPanel} 后台任务里的「剔除空对手方 → 全链追踪 → 剔除孤立/超长链 → 按分排序」
 * 与「锚点是否落在爆发期区间」两段计算收到分析层；口径参数（深度、锚点金额、窗口天数、最大步数）
 * 仍由页签常量传入，页签只保留后台任务与展示。
 */
public class FundFlowQueryService {

    /**
     * 全链追踪：剔除无对手方记录（无法定位，只会产生伪断链），
     * 只保留 2 步以上且不超过 maxSteps 的链路（1 步是孤立锚点，超长链多为资金池反复堆叠），
     * 最后按路径分降序。
     */
    public List<FundPath> trackFullChain(List<TransactionRecord> source, String subject,
                                         int depth, BigDecimal anchor, int windowDays, int maxSteps) {
        List<TransactionRecord> usable = new ArrayList<>(source.size());
        for (TransactionRecord r : source) {
            if (r == null) continue;
            String cp = r.getCounterparty();
            if (cp == null || cp.trim().isEmpty()) continue;
            usable.add(r);
        }
        FundFlowAnalyzer analyzer = new FundFlowAnalyzer();
        analyzer.setTrackWindowDays(windowDays);
        List<FundPath> raw = analyzer.analyzeFullChainFromRecords(usable, subject, depth, anchor);
        List<FundPath> kept = new ArrayList<>();
        if (raw != null) {
            for (FundPath p : raw) {
                int steps = p.getSteps() == null ? 0 : p.getSteps().size();
                if (steps < 2 || steps > maxSteps) continue;
                kept.add(p);
            }
        }
        kept.sort((a, b) -> Double.compare(b.getPathScore(), a.getPathScore()));
        return kept;
    }

    /** 判断链路锚点（目标主体的进账步）是否落在爆发期区间内 */
    public boolean anchoredIn(FundPath path, BurstPeriod period, String subject) {
        if (path == null || path.getSteps() == null || period == null) return false;
        if (subject == null) return false;
        LocalDateTime start = period.getStart().atStartOfDay();
        LocalDateTime end = period.getEnd().atTime(23, 59, 59);
        for (FundFlowAnalyzer.Transaction t : path.getSteps()) {
            if (t == null || t.time == null) continue;
            boolean inflow = t.debitCredit != null && t.debitCredit.contains("进");
            if (inflow && sameName(t.name, subject)
                    && !t.time.isBefore(start) && !t.time.isAfter(end)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sameName(String a, String b) {
        if (a == null || b == null) return false;
        return normalizeName(a).equals(normalizeName(b));
    }

    private static String normalizeName(String s) {
        return s.replace('\u3000', ' ').replaceAll("\\s+", "").trim();
    }
}
