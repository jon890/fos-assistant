package com.bifos.assistant.chat.conversation.domain.type;

/**
 * 도는 실행에 끼워 넣은 사용자 글(steer 말풍선)과 답 중 판단을 거친 글의 상태다(ADR-20261116 / run-steer, mid-turn-message 설계 「말풍선의 한 줄」).
 * 화면 글은 화면이 정한다.
 */
public enum SteerState {
    /** Hermes 가 받아 두었다. 모델이 읽었다는 뜻은 아니다. 화면 글은 「지금 답에 반영할게요」 다. */
    DELIVERED,
    /** 넣은 글이 모델에 들어가지 못하고 돌아와 다음 turn 으로 보냈거나 보낸다. 화면 글은 「답이 끝나서 이어서 할게요」 다. */
    CARRIED_OVER,
    /** 중지나 응답 없음으로 들어갔는지 알 수 없다. 같은 글을 멈춘 대기 줄에 둔다. 화면 글은 「전달됐는지 확인 못 함」 이다. */
    UNCONFIRMED,
    /**
     * 중지로 끝났는데 Hermes 가 넣지 못한 글로 돌려줬다({@code pending_steer}). 모델이 보지 않았다. 같은 글을 멈춘 대기 줄에 두고 사람이 고른다.
     * 화면 글은 「전달 안 됨」 이다.
     */
    NOT_DELIVERED,
    /** 멈춘 줄의 {@link #UNCONFIRMED}, {@link #NOT_DELIVERED} 글을 사람이 「보내기」 로 보냈다. 화면 글은 「다음 차례로 넘어감」 이다. */
    RESENT,
    /** 순수한 중지로 그 turn 을 멈췄거나, 그 turn 이 도는 중 맡긴 일 하나를 멈췄다. 비서에게 보내지 않은 글이다. 화면 글은 「멈췄어요」 다. */
    STOPPED,
    /** 순수한 중지인데 판단하는 사이 그 turn 이 먼저 끝났다. 비서에게 보내지 않은 글이다. 화면 글은 「이미 답이 끝났어요」 다. */
    ALREADY_DONE;


    /** 비서에게 보내지 않은 글의 행이다. 다시 생성과 마무리 답이 마지막 사용자 질문으로 보지 않는다. */
    public boolean unsent() {
        return this == STOPPED || this == ALREADY_DONE;
    }
}
