package com.bifos.assistant.runtime.domain.type;

/**
 * 실행을 맡는 Agent Runtime 의 종류다.
 *
 * <p>종류마다 실행 port 의 구현이 하나 있다. 근거는 ADR-20261121 / acp-runtime 에 있다.
 */
public enum RuntimeKind {
    HERMES,

    /**
     * Agent Client Protocol(ACP)로 말하는 런타임 하나다. 서버 설정의 명령이 띄우고, 어느 제품인지는 이 값이 정하지 않는다.
     *
     * <p>다른 agent runtime 으로 갈아탈 때 쓰는 자리다. 기본은 꺼짐이고 운영 에이전트는 모두 {@link #HERMES} 다(스펙 DECISION25).
     */
    ACP
}
