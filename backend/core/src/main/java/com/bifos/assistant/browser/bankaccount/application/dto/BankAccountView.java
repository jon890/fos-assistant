package com.bifos.assistant.browser.bankaccount.application.dto;

import com.bifos.assistant.browser.bankaccount.domain.BankAccount;
import com.bifos.assistant.browser.bankaccount.domain.type.AccountOwner;

/** 저장한 계좌 하나의 요약이다. 번호는 뒤 네 자리만 있다. 이 모양의 목록을 암호화해 요약으로도 둔다. */
public record BankAccountView(String id, AccountOwner owner, String holder, String bank, String nickname, String last4) {

    public static BankAccountView of(BankAccount account) {
        return new BankAccountView(account.id(), account.owner(), account.holder(), account.bank(), account.nickname(), account.last4());
    }


    @Override
    public String toString() {
        return "BankAccountView[값 숨김]";
    }
}
