package com.bifos.assistant.orchestration.subtask.application.dto;

/** 하위 작업에서 비서가 보냈고 결과가 정해지지 않은 결제의 상태다. 여럿이면 뒤에 적은 값이 앞선다. */
public enum SentPayment {
    /** 그런 결제가 없다. */
    NONE,
    /** 결과를 확인하지 않은 채 할 일로 옮겼다. 사람이 할 일을 닫거나 이어 가야 정해진다. */
    DEFERRED,
    /** 비서나 사람이 결과를 확인하는 중이다. */
    CHECKING
}
