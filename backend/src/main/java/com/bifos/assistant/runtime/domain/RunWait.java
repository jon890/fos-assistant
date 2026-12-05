package com.bifos.assistant.runtime.domain;

/**
 * 끝나기를 기다리는 실행이 어느 쪽 한도를 쓰는지다.
 *
 * <p>사람이 답을 기다리는 실행은 짧은 한도를, 사람이 화면 앞에서 기다리지 않는 실행은 긴 한도를 쓴다. 값은 구현이 설정에서 읽는다.
 * Hermes 는 {@code hermes.run-timeout} 과 {@code hermes.background-run-timeout} 이다. 어느 실행이 어느 쪽인지는
 * {@code docs/features/agent/execution/README.md} 의 「실행 한도」 가 갖는다.
 */
public enum RunWait {
    /** 사람이 보낸 대화 turn 처럼 답을 기다리는 사람이 있는 실행이다. */
    CONVERSATION,

    /** 맡긴 자식 실행과 예약 작업이 연 turn 처럼 사람이 그 자리에서 기다리지 않는 실행이다. */
    BACKGROUND,

    /**
     * 로그인 화면 판단 실행이다. 설정이 아니라 20초로 정해 둔다. 넘으면 부르는 쪽이 중지를 보내고 판단 실패로 본다(docs/features/browser/in-chat-login/
     * design.md 의 「PR8 판단 호출」).
     */
    LOGIN_JUDGMENT
}
