package com.bifos.assistant.usage.responsetime.domain.type;

/** 응답 시간을 잰 실행의 갈래다. 상수 이름이 {@code agent_execution.response_scope} 에 저장된다. 재지 않은 실행은 그 칸이 비어 있다. */
public enum ResponseScope {
    /** 사람이 보낸 turn 이다. 순번을 받아 묶음에 든다. */
    CHAT,
    /** 평가 문항이다. 끝난 시각과 결과만 적는다. */
    EVAL
}
