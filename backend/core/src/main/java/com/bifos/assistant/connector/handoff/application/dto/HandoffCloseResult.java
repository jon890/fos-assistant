package com.bifos.assistant.connector.handoff.application.dto;

/**
 * 단추로 넘기기를 닫은 답이다. 웹은 {@link #CONTINUE} 에서만 이어 가는 글을 다음 메시지로 보낸다. 뜻은
 * {@code docs/features/chat/mobile-default-chat/design.md} 의 「단추 닫기 API」 가 갖는다.
 */
public enum HandoffCloseResult {
    /** 이 요청이 닫았고 이어 갈 수 있다. */
    CONTINUE,
    /** 이 요청이 닫았고 서버가 같은 대화에서 이어 간다. */
    RESUMED,
    /** 이 요청이 닫았고 연결은 끝났지만 플러그인을 쓸 준비가 남았다. 대화에 알림 줄을 남겼고, 준비가 끝나면 서버가 이어 간다. 웹은 글을 보내지 않는다. */
    CONNECTED,
    /** 이 요청이 닫았고 사람이 그만뒀다. 대화에 그 사이트의 일만 그만뒀다는 알림 줄을 남겼고 웹은 글을 보내지 않는다. */
    STOPPED,
    /** 이 요청이 닫았지만 남긴 탭이나 연결이 없어 이어 가지 않는다. 대화에 알림 줄을 남겼다. */
    UNAVAILABLE,
    /** 이 요청이 결제 넘기기를 닫았고 서버가 결제 화면을 확인한다. 웹은 글을 보내지 않는다(docs/features/connectors/payment-handoff/design.md 의 「화면 판단(REQ1)」). */
    CHECKING,
    /**
     * 다른 요청이나 플러그인의 다음 호출이 먼저 닫았다. 탭이 없는 로그인 카드를 사람이 이미 대화로 넘어간 뒤 「다 했어요」 로 닫았을 때도 이 답이다. 그때는
     * 이어 가지 않고 알림 줄도 남기지 않는다.
     */
    ALREADY_CLOSED
}
