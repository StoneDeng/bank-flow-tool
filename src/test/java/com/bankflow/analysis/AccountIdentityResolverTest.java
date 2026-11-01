package com.bankflow.analysis;

import com.bankflow.model.BankAccountInfo;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccountIdentityResolverTest {

    @Test
    void splitsOwnAndOtherAccountsByTargetIdCard() {
        List<BankAccountInfo> accounts = new ArrayList<>();
        accounts.add(account("110101199001011234", "6222 001"));
        accounts.add(account("110101199001011234", "6222002"));
        accounts.add(account("110101198801015678", "6222003"));

        AccountIdentityResolver.Result result =
                AccountIdentityResolver.resolve(accounts, " 110101199001011234 ");

        assertFalse(result.ambiguous);
        assertEquals(2, result.ownAccounts.size());
        assertTrue(result.ownAccounts.contains("6222001"));
        assertTrue(result.ownAccounts.contains("6222002"));
        assertEquals(1, result.otherSameNameAccounts.size());
        assertTrue(result.otherSameNameAccounts.contains("6222003"));
    }

    @Test
    void blankTargetWithMultipleIdsIsAmbiguous() {
        List<BankAccountInfo> accounts = new ArrayList<>();
        accounts.add(account("110101199001011234", "6222001"));
        accounts.add(account("110101198801015678", "6222002"));

        AccountIdentityResolver.Result result = AccountIdentityResolver.resolve(accounts, "");

        assertTrue(result.ambiguous);
        assertTrue(result.ownAccounts.isEmpty());
        assertTrue(result.otherSameNameAccounts.isEmpty());
    }

    @Test
    void blankTargetWithSingleIdTreatsAllAccountsAsOwn() {
        List<BankAccountInfo> accounts = new ArrayList<>();
        accounts.add(account("110101199001011234", "6222001"));
        accounts.add(account("110101199001011234", "6222002"));

        AccountIdentityResolver.Result result = AccountIdentityResolver.resolve(accounts, "");

        assertFalse(result.ambiguous);
        assertEquals(2, result.ownAccounts.size());
        assertTrue(result.otherSameNameAccounts.isEmpty());
    }

    @Test
    void idCardComparisonIgnoresCaseAndWhitespace() {
        List<BankAccountInfo> accounts = new ArrayList<>();
        accounts.add(account("11010119900101123x", "6222001"));

        AccountIdentityResolver.Result result =
                AccountIdentityResolver.resolve(accounts, "11010119900101123X");

        assertEquals(1, result.ownAccounts.size());
        assertTrue(result.otherSameNameAccounts.isEmpty());
    }

    @Test
    void emptyAccountsReturnEmptyResult() {
        AccountIdentityResolver.Result result = AccountIdentityResolver.resolve(null, "110");
        assertTrue(result.ownAccounts.isEmpty());
        assertTrue(result.otherSameNameAccounts.isEmpty());
        assertFalse(result.ambiguous);
    }

    private static BankAccountInfo account(String idCard, String cardNo) {
        BankAccountInfo info = new BankAccountInfo("张三", idCard);
        info.setCardNo(cardNo);
        return info;
    }
}
