package com.bifos.assistant.browser.domain;

/** 브라우저 서비스의 준비 확인 결과다. 서명이 확인된 응답만 앞의 셋이 된다. */
public enum ServiceState {

    /** 쓰려는 동작을 모두 갖고 Chromium 이 답한다. */
    READY,
    /** 쓰려는 동작은 모두 갖지만 Chromium 이 답하지 않는다. */
    CHROMIUM_DOWN,
    /** 쓰려는 동작이 모자란다. 옛 이미지로 뜬 브라우저다. */
    MISMATCH,
    /** 닿지 못했거나 응답의 서명을 확인하지 못했다. 맞지 않는 것으로 보지 않는다. */
    UNREACHABLE
}
