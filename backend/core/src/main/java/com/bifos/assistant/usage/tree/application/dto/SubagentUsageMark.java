package com.bifos.assistant.usage.tree.application.dto;

/** 실행 트리의 하위 에이전트 사건에 보이는 사용량 상태다. 상수 이름이 API 응답의 글자다. 저장하지 않는다. */
public enum SubagentUsageMark {
    /** 사용량을 조회하는 중이다. */
    WAITING,
    /** 사용량을 확정하지 못했다. */
    UNCONFIRMED,
    /** 완료 사건에 사용량이 있다. */
    RECORDED
}
