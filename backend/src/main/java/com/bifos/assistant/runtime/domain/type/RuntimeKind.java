package com.bifos.assistant.runtime.domain.type;

/**
 * 실행을 맡는 Agent Runtime 의 종류다.
 *
 * <p>종류마다 실행 port 의 구현이 하나 있다. 근거는 ADR-20261121 / acp-runtime 에 있다.
 */
public enum RuntimeKind {
    HERMES(true),

    /** ACP 구현으로 붙이는 첫 런타임이다. 2026-11-28 실측으로 경계를 정했다. 모델은 런타임 설정 파일에만 있다. */
    ZEROCLAW(false);


    private final boolean takesModelChoice;


    RuntimeKind(boolean takesModelChoice) {
        this.takesModelChoice = takesModelChoice;
    }


    /**
     * 대화가 고른 모델을 실행에 받는가. 받지 않는 런타임은 런타임 설정이 모델을 정하고, 화면이 대화의 모델 고르기를 감춘다(스펙
     * DECISION12).
     */
    public boolean takesModelChoice() {
        return takesModelChoice;
    }
}
