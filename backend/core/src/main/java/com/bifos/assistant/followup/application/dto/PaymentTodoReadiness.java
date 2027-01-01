package com.bifos.assistant.followup.application.dto;

/** 할 일로 내려간 결제를 "지금 하기" 로 이어 갈 수 있는가. */
public enum PaymentTodoReadiness {
    /** 누르면 시작한다 */
    READY,
    /** 맡긴 일이 끝났거나 그만둬 이어 갈 일이 없다 */
    WORK_ENDED,
    /** 맡긴 일이 다른 확인을 기다려 바로 시작하지 못한다 */
    WORK_WAITING,
    /** 결제 할 일이지만 이어 갈 수 있는지는 읽지 못했다. */
    UNKNOWN
}
