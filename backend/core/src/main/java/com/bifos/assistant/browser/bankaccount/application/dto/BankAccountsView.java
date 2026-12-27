package com.bifos.assistant.browser.bankaccount.application.dto;

import java.util.List;

/**
 * 저장한 계좌의 요약 목록이다.
 *
 * @param available 저장하고 고칠 수 있는가. 저장한 값을 풀지 못했으면 그 사용자의 데이터 key 까지 확인한 결과다. 거짓이어도 모두 지우기는 된다
 * @param readable 저장한 값을 풀었는가. {@code available} 이 참이고 이 값이 거짓일 때만 모두 지우고 다시 넣으라고 안내한다. 둘 다 거짓이면 암호화 key 를 잠시 쓸 수 없는 것일 수 있어, 지우면
 * 되살아날 계좌를 잃는다
 */
public record BankAccountsView(boolean available, boolean readable, List<BankAccountView> accounts) {

    public BankAccountsView {
        accounts = List.copyOf(accounts);
    }
}
