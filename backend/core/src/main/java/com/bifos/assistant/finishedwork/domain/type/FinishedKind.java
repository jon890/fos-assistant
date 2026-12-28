package com.bifos.assistant.finishedwork.domain.type;

/** 완료한 일 줄의 종류다. 화면의 종류 표시가 된다(todo-screen 스펙 REQ3). */
public enum FinishedKind {
    /** 맡긴 일 카드나 일 카드 */
    TASK,
    /** 끝났거나 하지 않기로 닫은 할 일 */
    FOLLOW_UP,
    /** 사람이 승인해 실행한 일. 승인 묶음도 이 종류다 */
    APPROVAL,
    /** 비서가 승인 카드 없이 바로 실행한 쓰기 */
    AGENT
}
