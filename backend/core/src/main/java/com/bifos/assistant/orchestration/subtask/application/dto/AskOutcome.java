package com.bifos.assistant.orchestration.subtask.application.dto;

/**
 * 맡은 실행이 {@code ask_user} 로 질문을 올리려 한 결과다(docs/features/agent/delegated-ask/design.md 의 「질문 올리기」). 모양 검사는 그 앞에서
 * 끝난다. 여기서는 부른 실행이 물을 수 있는지만 본다.
 */
public enum AskOutcome {
    /** 질문을 저장하고 알림을 만들었다 */
    OPENED,
    /** 위임 키도 하위 작업 번호도 없는 실행이다. 대화 turn, 예약 작업 turn, 살펴보기 turn 의 루트가 여기 든다 */
    NOT_DELEGATED,
    /** 일이 아닌 맡기기의 실행이다. 그 맡기기를 일로 올리는 단계(설계 PR5)가 오기 전까지는 묻지 못한다 */
    NOT_IN_WORK,
    /** 그 실행이 그만두는 중이거나 그 하위 작업이 끝났다 */
    STOPPING,
    /** 이미 질문을 올린 실행이다 */
    ALREADY_ASKED,
    /** 그 실행이 맡긴 실행이 아직 돈다 */
    CHILDREN_RUNNING
}
