package com.bifos.assistant.browser.application.port;

/**
 * 사용자의 결제가 브라우저에서 진행 중인지 답한다. 결제는 {@code connector} 가 갖고 {@code browser} 가 그 패키지보다 아래라 이 인터페이스를 두고
 * {@code connector} 가 구현한다.
 */
public interface BrowserPayments {

    /** 구매를 제출하는 중이거나 결제 인증을 기다리는 주문이 있는가. 사용자 줄을 잠그고 읽어, 막 제출하려던 구매가 끝난 뒤의 값을 준다. */
    boolean paying(Long userId);
}
