package com.bankflow.analysis.query;

import com.bankflow.analysis.AccountIdentityResolver;
import com.bankflow.analysis.AnomalyDetector.AnomalyTransaction;
import com.bankflow.analysis.TenureAnalyzer;
import com.bankflow.model.BankAccountInfo;
import com.bankflow.model.PersonnelRecord;
import com.bankflow.model.PersonnelRecord.ResumeEntry;
import com.bankflow.model.TenureProfile;
import com.bankflow.model.TenureProfile.OverlayMode;
import com.bankflow.model.TenureProfile.OverlayResult;
import com.bankflow.model.TenureProfile.SegmentRisk;
import com.bankflow.model.TenureProfile.WatchlistHit;
import com.bankflow.model.TransactionRecord;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 履历时间轴查询服务。
 * <p>
 * 把原 {@code ResumeTimelineTab} 里的分析器字段、账户身份解析与四类分析调用收到分析层；
 * 页签只保留后台渲染任务、版本校验与界面展示。分析器无跨调用状态，按 final 字段常驻。
 */
public class TenureQueryService {

    private final TenureAnalyzer tenureAnalyzer = new TenureAnalyzer();

    /**
     * 任期画像：先按身份证号把同名账户拆成本人账户与同名他人账户，再交给分析器统计。
     * 账户归属解析逻辑原先散在页签的 computeProfile 里，这里原样搬入。
     */
    public TenureProfile analyze(PersonnelRecord record, List<TransactionRecord> records, String person,
                                 BigDecimal threshold, List<BankAccountInfo> accounts) {
        Set<String> ownAccounts = Collections.emptySet();
        Set<String> otherAccounts = Collections.emptySet();
        if (accounts != null && !accounts.isEmpty()) {
            AccountIdentityResolver.Result identity =
                    AccountIdentityResolver.resolve(accounts, record.getIdCard());
            ownAccounts = identity.ownAccounts;
            otherAccounts = identity.otherSameNameAccounts;
        }
        return tenureAnalyzer.analyze(record, records, person, threshold, ownAccounts, otherAccounts);
    }

    /** 各任期异常密度与风险等级 */
    public Map<ResumeEntry, SegmentRisk> assessSegmentRisks(TenureProfile profile,
                                                            List<AnomalyTransaction> anomalies) {
        return tenureAnalyzer.assessSegmentRisks(profile, anomalies);
    }

    /** 各任期关注名单命中 */
    public Map<ResumeEntry, WatchlistHit> summarizeWatchlist(TenureProfile profile, List<String> watchlist) {
        return tenureAnalyzer.summarizeWatchlist(profile, watchlist);
    }

    /** 叠加层明细（异常 / 全部大额 / 指定对手方 / 指定交易类型） */
    public OverlayResult overlay(TenureProfile profile, OverlayMode mode, String keyword,
                                 List<AnomalyTransaction> anomalies, boolean highRiskOnly) {
        return tenureAnalyzer.overlay(profile, mode, keyword, anomalies, highRiskOnly);
    }
}
