package com.bifos.assistant.browser.runcard.application.port;

/**
 * 루트 실행이 띄운 사람 카드(로그인, 넘기기, 승인)가 열려 있는지 본다. 브라우저 카드가 실행이 끝난 뒤에도 그림을 보일지 정할 때 읽는다.
 *
 * <p>카드는 {@code connector} 가 갖는다. {@code browser} 가 그 패키지보다 아래라 이 인터페이스를 두고 {@code connector} 가 구현한다.
 */
public interface BrowserRunCards {

    /** 그 루트 실행의 트리가 띄운 열린 사람 카드가 있는가. */
    boolean waiting(long rootExecutionId);


    /** 그 루트 실행이 아직 도는가. */
    boolean running(long rootExecutionId);
}
