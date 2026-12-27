package com.bifos.assistant.connector.handoff.application.dto;

/**
 * 넘기기 카드의 단추가 고른 것이다. 「다 했어요」 와 「결제했어요」 는 {@link #DONE}, 「그만할래요」 와 「사지 않을래요」 는 {@link #STOP}, 하위 작업의 막힌 주문서
 * 준비 넘기기의 「다시 하기」 는 {@link #RETRY} 다(docs/features/connectors/purchase-flow/design.md 의 「막힌 넘기기의 다시 하기」).
 * {@link #DONE_UNCONFIRMED} 는 로그인됐는지 확인하지 못한 로그인 카드({@code BROWSER_LOGIN_UNCONFIRMED})의 「이대로 이어서 할게요」 다. 로그인 넘기기만 받는다.
 * {@link #DONE_AUTO} 는 로그인이 끝난 카드를 사람이 누르지 않아도 웹이 닫는 마침이다. 로그인 넘기기만 받는다.
 */
public enum HandoffCloseOutcome {
    DONE,
    STOP,
    RETRY,
    DONE_UNCONFIRMED,
    DONE_AUTO
}
