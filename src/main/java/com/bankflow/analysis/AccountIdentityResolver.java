package com.bankflow.analysis;

import com.bankflow.model.BankAccountInfo;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 同名账户身份绑定解析：
 * 把"银行业金融机构账户信息"中同一姓名的账户，按身份证号拆分为
 * 目标人员本人账户 与 同名他人账户，供履历时间轴过滤流水时使用。
 * <p>
 * 目标人员无身份证号且同名账户存在多个不同证件号时，无法安全区分，
 * 返回空集合（调用方退化为仅按姓名匹配）。
 */
public class AccountIdentityResolver {

    private static final Pattern WS_PATTERN = Pattern.compile("[\\s\\u3000\\u200B\\u200C\\u200D\\uFEFF]+");

    /** 解析结果：账号均已去空白 */
    public static class Result {
        public final Set<String> ownAccounts;
        public final Set<String> otherSameNameAccounts;
        /** 目标身份证号缺失且同名存在多个证件号，无法判定归属 */
        public final boolean ambiguous;

        public Result(Set<String> ownAccounts, Set<String> otherSameNameAccounts, boolean ambiguous) {
            this.ownAccounts = ownAccounts;
            this.otherSameNameAccounts = otherSameNameAccounts;
            this.ambiguous = ambiguous;
        }
    }

    private AccountIdentityResolver() {
    }

    public static Result resolve(List<BankAccountInfo> accounts, String targetIdCard) {
        if (accounts == null || accounts.isEmpty()) {
            return new Result(Collections.emptySet(), Collections.emptySet(), false);
        }

        String targetId = normalizeIdCard(targetIdCard);
        Set<String> ids = new TreeSet<>();
        for (BankAccountInfo info : accounts) {
            String id = normalizeIdCard(info != null ? info.getIdCard() : null);
            if (!id.isEmpty()) ids.add(id);
        }

        Set<String> own = new LinkedHashSet<>();
        Set<String> other = new LinkedHashSet<>();

        if (!targetId.isEmpty()) {
            for (BankAccountInfo info : accounts) {
                if (info == null) continue;
                String card = normalizeAccount(info.getCardNo());
                if (card.isEmpty()) continue;
                String id = normalizeIdCard(info.getIdCard());
                if (id.equals(targetId)) {
                    own.add(card);
                } else if (!id.isEmpty()) {
                    other.add(card);
                }
                // 无证件号的账户无法归属，交给调用方按姓名安全包含
            }
            return new Result(own, other, false);
        }

        // 目标身份证号缺失：同名账户只有一个证件号（或都没有）时全部视为本人
        if (ids.size() > 1) {
            return new Result(Collections.emptySet(), Collections.emptySet(), true);
        }
        for (BankAccountInfo info : accounts) {
            if (info == null) continue;
            String card = normalizeAccount(info.getCardNo());
            if (!card.isEmpty()) own.add(card);
        }
        return new Result(own, other, false);
    }

    public static String normalizeAccount(String raw) {
        if (raw == null) return "";
        return WS_PATTERN.matcher(raw).replaceAll("");
    }

    public static String normalizeIdCard(String raw) {
        if (raw == null) return "";
        return WS_PATTERN.matcher(raw).replaceAll("").toUpperCase(java.util.Locale.ROOT);
    }
}
