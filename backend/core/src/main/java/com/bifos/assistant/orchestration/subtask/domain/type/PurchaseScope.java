package com.bifos.assistant.orchestration.subtask.domain.type;

/** 원래 질문에서 이 하위 작업에 허용한 범위다. 구매는 별도로 사람의 마지막 선택이 필요하다. */
public enum PurchaseScope {
    LOOKUP,
    PREPARE,
    BUY;


    public static PurchaseScope read(String value) {
        return value == null ? null : valueOf(value);
    }


    public PurchaseScope narrow(PurchaseScope requested) {
        if (requested == null || requested == LOOKUP) {
            return LOOKUP;
        }
        return this == BUY ? requested : this;
    }
}
