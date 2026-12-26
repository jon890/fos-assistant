package com.bifos.assistant.browser.bankaccount.application.dto;

import java.util.List;

/**
 * 저장한 계좌의 요약 목록이다.
 *
 * @param available 저장하고 고칠 수 있는가. 거짓이어도 모두 지우기는 된다
 * @param readable 저장한 값을 풀었는가. 거짓이면 모두 지우고 다시 넣어야 한다
 */
public record BankAccountsView(boolean available, boolean readable, List<BankAccountView> accounts) {

    public BankAccountsView {
        accounts = List.copyOf(accounts);
    }
}
