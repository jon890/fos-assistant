package com.bifos.assistant.connector.connection.domain.type;

/**
 * 플러그인의 도구를 어떤 방식으로 실행하는지 한 값으로 줄인 것이다(docs/features/connectors/connection-explain/spec.md 의 「실행 방식 문장」).
 * 문장은 화면이 갖는다.
 */
public enum ConnectionActionSummary {
    /** 보기만 한다. */
    READ_ONLY,
    /** 쓰기가 있고 모두 부탁하면 바로 한다. */
    DIRECT,
    /** 돈이 나가는 일을 한 건씩 승인받아 하고 다른 쓰기는 없다. */
    APPROVED_ONLY,
    /** 돈이 나가는 일은 승인받고 다른 쓰기는 바로 한다. */
    MIXED,
    /** 도구를 선언하지 않아 무엇을 하는지 미리 알 수 없다. 부탁하면 바로 한다. */
    UNDECLARED
}
