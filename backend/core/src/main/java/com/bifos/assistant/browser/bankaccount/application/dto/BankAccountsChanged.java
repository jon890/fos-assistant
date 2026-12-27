package com.bifos.assistant.browser.bankaccount.application.dto;

/** 그 사용자가 저장한 계좌가 바뀌었다. 커밋한 뒤에 낸다. 번호와 이름표는 담지 않는다. */
public record BankAccountsChanged(Long userId) {
}
