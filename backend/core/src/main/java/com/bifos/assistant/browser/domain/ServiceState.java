package com.bifos.assistant.browser.domain;

/** 브라우저 서비스의 준비 확인 결과다. 서명이 확인된 응답만 앞의 셋이 된다. */
public enum ServiceState {

    /** 쓰려는 동작을 모두 갖고 Chromium 이 답한다. */
    READY,
    /** Chromium 이 답하지 않는다. 준비 응답이 그렇게 말했거나, 서비스가 서명해 준 실패가 시간 초과나 Chromium 에 닿지 못함이다. */
    CHROMIUM_DOWN,
    /** 쓰려는 동작이 모자란다. 옛 이미지로 뜬 브라우저다. */
    MISMATCH,
    /**
     * 동작과 Chromium 은 맞지만 이미지가 알린 commit 이 기대 commit 과 다르거나 없다. 기대 commit 이 설정됐을 때만 나온다
     * (docs/features/browser/browser-service/design.md 의 「버전 맞추기」).
     */
    STALE,
    /** 닿지 못했거나 응답의 서명을 확인하지 못했다. 맞지 않는 것으로 보지 않는다. */
    UNREACHABLE
}
