package com.bifos.assistant.mcp.tool.account.application.dto;

import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountView;
import com.bifos.assistant.browser.bankaccount.domain.type.AccountOwner;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 비서가 받는 계좌 하나다. 번호는 뒤 네 자리뿐이다.
 *
 * @param holder 예금주. 적지 않았으면 빈 글이다
 */
public record AccountItem(@JsonProperty("account_id") String accountId, AccountOwner owner, String holder, String bank, String nickname, String last4) {

    public static AccountItem of(BankAccountView account) {
        return new AccountItem(account.id(), account.owner(), account.holder(), account.bank(), account.nickname(), account.last4());
    }


    /** 이름표와 뒤 네 자리를 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "AccountItem[accountId=" + accountId + "]";
    }
}
