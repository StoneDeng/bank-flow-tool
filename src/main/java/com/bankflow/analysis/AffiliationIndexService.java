package com.bankflow.analysis;

import com.bankflow.analysis.result.AnalysisResultStore;
import com.bankflow.model.CompanyAffiliation;
import com.bankflow.model.CompanyRegistration;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 人企任职关系索引构建。
 * 数据来源：
 * 1. 市场监管统一社会信用代码：法定代表人
 * 2. 企业登记信息「主要人员」Sheet：高管（职务含“法定代表人”时升级为法定代表人）
 * 3. 企业登记信息「自然人出资信息」Sheet：股东
 * <p>
 * 产出两份反向索引写入 AnalysisResultStore，供人员侧「任职企业」和企业侧「关联自然人」使用。
 * 只做索引聚合，不新增解析逻辑。
 */
public final class AffiliationIndexService {

    private AffiliationIndexService() {}

    public static void build(AnalysisResultStore store) {
        if (store == null) return;
        // key: 企业清洗名|人员名|角色|详情，保证同一条关系只保留一次
        Map<String, CompanyAffiliation> dedup = new LinkedHashMap<>();

        // 1) 登记信息按行精确解析出的人员-企业关系（企业粒度准确，主数据源）
        List<CompanyAffiliation> parsed = store.getParsedAffiliations();
        if (parsed != null) {
            for (CompanyAffiliation a : parsed) {
                if (a == null || isBlank(a.getCompanyName()) || isBlank(a.getPersonName())) continue;
                put(dedup, a.getCompanyName(), a.getPersonName(), a.getRole(), a.getDetail(), a.getIdCard());
            }
        }

        // 2) 统一社会信用代码文件的法定代表人（补登记信息中缺失的法人口径）
        Map<String, CompanyRegistration> regs = store.getCompanyRegistrationMap();
        if (regs != null) {
            for (CompanyRegistration reg : regs.values()) {
                String rep = reg.getLegalRep();
                if (rep == null || rep.trim().isEmpty()) continue;
                put(dedup, reg.getName(), rep.trim(), CompanyAffiliation.ROLE_LEGAL_REP,
                        "登记机关备案", null);
            }
        }

        // 拆分为双向索引
        Map<String, List<CompanyAffiliation>> byPerson = new LinkedHashMap<>();
        Map<String, List<CompanyAffiliation>> byCompany = new LinkedHashMap<>();
        for (CompanyAffiliation a : dedup.values()) {
            byPerson.computeIfAbsent(a.getPersonName(), k -> new ArrayList<>()).add(a);
            byCompany.computeIfAbsent(CompanyRegistration.cleanName(a.getCompanyName()),
                    k -> new ArrayList<>()).add(a);
        }

        // 企业侧按 法定代表人 → 股东 → 高管 排序；人员侧按同样角色优先级再按企业名排序
        Comparator<CompanyAffiliation> personCmp = Comparator
                .comparingInt(CompanyAffiliation::getRoleRank)
                .thenComparing(CompanyAffiliation::getPersonName);
        Comparator<CompanyAffiliation> companyCmp = Comparator
                .comparingInt(CompanyAffiliation::getRoleRank)
                .thenComparing(a -> CompanyRegistration.cleanName(a.getCompanyName()));
        byPerson.values().forEach(list -> list.sort(personCmp));
        byCompany.values().forEach(list -> list.sort(companyCmp));

        store.setAffiliationByPerson(byPerson);
        store.setAffiliationByCompany(byCompany);

        // 法人股东：被投资企业 → 投资企业（企业↔企业股权关联）
        Map<String, List<CompanyAffiliation>> shareholderByCompany = new LinkedHashMap<>();
        List<CompanyAffiliation> corporate = store.getParsedCompanyShareholders();
        if (corporate != null) {
            for (CompanyAffiliation a : corporate) {
                if (a == null || isBlank(a.getCompanyName()) || isBlank(a.getPersonName())) continue;
                shareholderByCompany.computeIfAbsent(
                        CompanyRegistration.cleanName(a.getPersonName()), k -> new ArrayList<>()).add(a);
            }
            shareholderByCompany.values().forEach(list -> list.sort(
                    Comparator.comparing(a -> CompanyRegistration.cleanName(a.getCompanyName()))));
        }
        store.setShareholderByCompany(shareholderByCompany);
    }

    private static void put(Map<String, CompanyAffiliation> dedup, String company, String person,
                            String role, String detail, String idCard) {
        String key = CompanyRegistration.cleanName(company) + "|" + person.trim() + "|" + role
                + "|" + (detail == null ? "" : detail.trim());
        dedup.putIfAbsent(key, new CompanyAffiliation(company.trim(), person.trim(), role, detail, idCard));
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
