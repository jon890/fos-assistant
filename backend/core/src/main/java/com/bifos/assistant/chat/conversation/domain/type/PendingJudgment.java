package com.bifos.assistant.chat.conversation.domain.type;

/**
 * 답 중 보낸 대기 글의 판단 상태다(docs/features/chat/mid-turn-message/design.md 의 「대기 글의 판단 상태」). 비면 판단하지 않은 보통 대기 글이다.
 *
 * <p>{@link #JUDGING}, {@link #STOPPING}, {@link #STOPPING_THEN_SEND} 가 있는 줄은 대기 글의 차례를 붙잡고 그 글의 취소를 막는다.
 */
public enum PendingJudgment {
    /** 판단을 기다리거나 판단하는 중이다. 화면 글은 「확인하는 중」 이다. */
    JUDGING,
    /** 새 요청으로 판단했거나, 넣으려다 Hermes 가 거절했다. 답이 끝나면 다음 차례로 간다. 「지금 반영」 으로 넣을 수 있다. */
    LATER,
    /** 판단하는 사이 답이 끝나 다음 차례로 넘기는 글이다. 질문 행의 그 조각에 「답이 끝나서 이어서 할게요」 를 단다. */
    CARRY,
    /** 순수한 중지로 판단해 그 turn 을 멈추는 중이다. 비서에게 보내지 않는다. */
    STOPPING,
    /** 멈춘 뒤 할 요청이 있는 중지로 판단해 그 turn 을 멈추는 중이다. 멈춘 뒤 이 글만 먼저 보낸다. */
    STOPPING_THEN_SEND,
    /** 위 글의 멈춤이 끝났다. 줄이 멈춰 있어도 이 글만 먼저 간다. 질문 행의 그 조각에 「멈췄어요」 를 단다. */
    SEND_FIRST;


    /** 대기 글의 차례를 붙잡고 취소를 막는 상태다. */
    public boolean holdsTurn() {
        return this == JUDGING || this == STOPPING || this == STOPPING_THEN_SEND;
    }


    /** 앞 이미지가 읽으면 안 되는 상태다. 이 값이 있는 줄은 저장 버전 3 으로 쓴다. */
    public boolean needsVersion3() {
        return this == STOPPING || this == STOPPING_THEN_SEND || this == SEND_FIRST;
    }
}
