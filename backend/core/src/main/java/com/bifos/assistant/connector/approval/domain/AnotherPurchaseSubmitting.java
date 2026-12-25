package com.bifos.assistant.connector.approval.domain;

/** 같은 사용자의 다른 구매가 제출 중이라 이 결정을 적지 않았다. 받는 쪽이 그 제출이 끝난 뒤 다시 한다. */
public class AnotherPurchaseSubmitting extends RuntimeException {

    public AnotherPurchaseSubmitting() {
        super("another purchase is being submitted");
    }
}
