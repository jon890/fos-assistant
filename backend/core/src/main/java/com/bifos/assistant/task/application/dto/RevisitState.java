package com.bifos.assistant.task.application.dto;

/** [이어 하기] 를 누른 때 다시 본 멈춤 하나의 상태다(resume-yesterday 설계 「이어 하기 API(PR2)」). */
public enum RevisitState {
    /** 아직 멈춤이다. 승인과 넘기기는 그 줄의 지금 상태로 더 판정한다. */
    OPEN,
    /** 대화를 지웠다. */
    CONVERSATION_GONE,
    /** 그 일 카드를 그만뒀다. */
    CARD_STOPPED,
    /** 그 일의 마지막 실행이 실패했다. */
    FAILED,
    /** 그 일이 아직 돈다. 선택 카드에만 붙는다. */
    RUNNING,
    /** 만료된 승인이나 로그인 카드 뒤 같은 일에 새 판정 줄이 생겼거나, 만료된 로그인 카드를 다시 열었거나 다음 글로 이어 갔다. */
    EXPIRED_CONTINUED,
    /** 만료된 로그인 카드의 사이트가 로그인을 막았다. 같은 계정으로 다시 시도하지 않는다. */
    LOGIN_BLOCKED,
    /** 다시 시키려고 놓은 넘기기 뒤 같은 일에 새 판정 줄이 생겼다. 다른 길로 이어 갔다(맡길 일 설계 「이어 하기(PR3)」). */
    RELEASED_CONTINUED,
    /** 열린 넘기기 뒤 같은 일에서 같은 플러그인의 승인한 쓰기가 성공했다. 그 일은 넘기기를 지나 끝났다. */
    LATER_SUCCEEDED,
    /** 선택 카드나 질문에 답했거나 입력창의 답으로 이어졌다. */
    ANSWERED,
    /** 사람이 없는 트리(예약 실행 같은 것)의 멈춤이다. */
    UNATTENDED
}
