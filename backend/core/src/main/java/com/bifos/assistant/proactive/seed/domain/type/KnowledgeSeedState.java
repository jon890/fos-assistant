package com.bifos.assistant.proactive.seed.domain.type;

/** 처음 채우기 한 사용자의 상태다. {@code knowledge_seed.state} 가 이 이름을 저장한다(ADR-20261203 / personal-knowledge). */
public enum KnowledgeSeedState {
    /** 돌기를 기다린다. 실패한 시도 뒤에도 상한 전이면 이 상태로 돌아온다. */
    PENDING,
    /** 살펴보기를 열었다. 다음 차례가 그 살펴보기가 끝났는지 본다. */
    RUNNING,
    /** 끝났다. 다시 돌지 않는다. */
    DONE,
    /** 기본 비서가 없거나 꺼져 돌리지 않았다. */
    SKIPPED,
    /** 시도 상한을 넘겼다. */
    FAILED
}
