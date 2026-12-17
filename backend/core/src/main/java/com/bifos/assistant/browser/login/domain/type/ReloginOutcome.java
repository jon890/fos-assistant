package com.bifos.assistant.browser.login.domain.type;

/** 다시 로그인 한 번의 끝이다. 부르는 쪽이 사람에게 무엇을 보일지는 docs/features/browser/in-chat-login/design.md 의 「PR3 꺼내기 전 확인」 이 갖는다. */
public enum ReloginOutcome {
    /** 저장한 값으로 로그인을 마쳤다. 로그인 탭은 닫았다. */
    DONE,
    /** 시도했지만 끝나지 않았다. 카드가 남은 로그인 탭을 이어받는다. */
    FAILED,
    /** 꺼내려는 것을 막았다. 값을 풀지 않았다. */
    BLOCKED,
    /** 시도할 조건이 아니다(저장한 값 없음, 사람이 쥠, 진행 중인 카드). 카드를 보인다. */
    SKIPPED,
    /** 자동 시도할 방식은 없고 화면에 간편 로그인 단추가 있다. 판단 전 기본 칸 카드 대신 로그인 선택지를 보인다. */
    PROVIDER_CHOICE,
    /**
     * 새로 연 로그인 탭에 제출 전부터 로그인 칸이 없었다. 값을 풀지 않았다. 멈춘 탭이 옛 화면일 수 있어, 에이전트 도구는 로그인 탭을 닫고 멈춘 탭을
     * 새로 고쳐 다시 읽으며 로그인됐는지는 모델이 화면으로 정한다. 그 밖의 부르는 쪽은 {@link #FAILED} 처럼 카드가 로그인 탭을 이어받는다.
     */
    NO_LOGIN_SCREEN
}
