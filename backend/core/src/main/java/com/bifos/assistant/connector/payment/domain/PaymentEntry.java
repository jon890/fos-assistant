package com.bifos.assistant.connector.payment.domain;

/** 화면 판단이나 내역 읽기에 들어온 길이다. 같은 내역 결과라도 들어온 길마다 다음 일이 다르다. */
public enum PaymentEntry {
    /** 사람이 넘겨받은 화면을 열었다. */
    OPEN,
    /** 사람이 마침 단추를 눌렀다. */
    FINISH,
    /** 대화의 "다시 찾기" 보고다. */
    SEARCH_AGAIN,
    /** 할 일의 "지금 하기" 다(PR2). */
    RESUME
}
