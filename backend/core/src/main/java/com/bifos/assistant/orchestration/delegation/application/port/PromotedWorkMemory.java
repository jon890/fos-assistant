package com.bifos.assistant.orchestration.delegation.application.port;

/** 맡긴 실행이 별도로 올라온 일의 것인지 실행기에 알린다. 하위 작업을 읽는 쪽이 구현해, 실행기가 하위 작업을 모르게 한다. */
public interface PromotedWorkMemory {

    /** 별도로 올라온 일과 그 결과 답의 실행이라 기억을 읽기만 하는가. */
    boolean memoryReadOnly(Long executionId, Long rootId);
}
