package com.bifos.assistant.browser.loginguide.application.port;

/**
 * 일반 대화의 구매가 마지막 선택 접수로 바뀌었는지 읽는다. 연결 화면의 결제 안전 줄이 지금 동작과 같은 글을 고르게 하려는 것이다
 * (docs/features/connectors/connection-guide/design.md 의 「결제 줄을 바꾸는 때」). 전환 값은 {@code browser} 보다 위 패키지가 가지므로
 * {@code connector.offer.application} 이 구현한다.
 */
public interface PurchaseHandoffMode {

    /** 참이면 마지막 선택에서 맡긴 주문만 비서가 결제 단추까지 누른다. 거짓이면 주문서에서 탭을 넘긴다. */
    boolean lastChoice();
}
