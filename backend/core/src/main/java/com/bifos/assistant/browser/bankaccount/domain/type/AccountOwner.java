package com.bifos.assistant.browser.bankaccount.domain.type;

/** 저장한 계좌의 주인 구분이다. 암호문 안의 JSON 에 이름으로 남으므로 이름을 바꾸지 않는다. */
public enum AccountOwner {
    /** 내 계좌다. */
    SELF,
    /** 가족 계좌다. */
    FAMILY,
    /** 자주 보내는 곳이다. */
    OTHER
}
