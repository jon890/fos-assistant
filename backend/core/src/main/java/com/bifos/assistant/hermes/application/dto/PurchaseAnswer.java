package com.bifos.assistant.hermes.application.dto;

import java.util.Arrays;

/** 구매 도구가 사이트에 접속해 답을 읽었다는 뜻의 {@code status} 다. 이름이 받는 글자와 같다. 여기 없는 상태는 끝났는지 알 수 없는 것으로 본다. */
public enum PurchaseAnswer {
    READY,
    NAVIGATE,
    NOT_SHEET,
    CHANGED,
    SHEET_MISMATCH,
    ORDER_SHEET_READY,
    CONFIRMED;


    public static boolean known(String status) {
        return Arrays.stream(values()).anyMatch(value -> value.name().equals(status));
    }
}
