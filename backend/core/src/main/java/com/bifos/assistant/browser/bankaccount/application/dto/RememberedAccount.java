package com.bifos.assistant.browser.bankaccount.application.dto;

/**
 * 대화에서 기억한 계좌다.
 *
 * @param added 새로 더했는가. 같은 번호가 이미 있었으면 거짓이고 그 계좌를 그대로 준다
 */
public record RememberedAccount(BankAccountView account, boolean added) {
}
