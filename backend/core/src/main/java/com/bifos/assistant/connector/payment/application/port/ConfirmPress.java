package com.bifos.assistant.connector.payment.application.port;

/** 확정 단추를 누르려 한 결과다. */
public enum ConfirmPress {
    PRESSED,
    /** claim 을 얻지 못했거나 화면이 바뀌어 누르지 않았다. */
    NOT_PRESSED,
    /** 같은 사용자의 다른 구매가 제출 중이라 누르지 않았다. 차례가 나면 화면 판단부터 다시 한다. */
    BUSY
}
