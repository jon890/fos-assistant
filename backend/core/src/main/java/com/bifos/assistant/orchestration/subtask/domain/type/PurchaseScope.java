package com.bifos.assistant.orchestration.subtask.domain.type;

import org.jspecify.annotations.Nullable;

/** 원래 질문에서 이 하위 작업에 허용한 범위다. 구매는 별도로 사람의 마지막 선택이 필요하다. */
public enum PurchaseScope {
    LOOKUP,
    PREPARE,
    BUY;


    public static PurchaseScope read(String value) {
        return value == null ? null : valueOf(value);
    }


    /** 주문서를 열거나 사 달라고 맡긴 일인가. 조회는 들지 않는다. */
    public static boolean orders(@Nullable PurchaseScope scope) {
        return scope == PREPARE || scope == BUY;
    }


    public PurchaseScope narrow(PurchaseScope requested) {
        if (requested == null || requested == LOOKUP) {
            return LOOKUP;
        }
        return this == BUY ? requested : this;
    }
}
