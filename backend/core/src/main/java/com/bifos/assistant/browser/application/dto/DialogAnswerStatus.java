package com.bifos.assistant.browser.application.dto;

/** 사이트가 띄운 창에 비서의 답을 전한 결과다(docs/features/browser/assistant-login/design.md 의 「확인 창」). */
public enum DialogAnswerStatus {
    /** 창이 고른 답을 받았다. */
    ANSWERED,
    /** 답을 보냈지만 전해졌는지 모른다. 다시 보내지 않고 화면을 읽어 확인한다. */
    UNKNOWN,
    /** 그 번호의 창이 지금 화면을 막고 있지 않다. 답하지 않았다. */
    CHANGED,
    /** 사람이 원격 화면으로 그 창의 탭을 보고 있다. 답하지 않았다. */
    WATCHED,
    /** 구매를 맡긴 일이나 그 일이 쓰던 탭, 결제나 인증 화면의 창이다. 사람만 답한다. */
    HUMAN_ONLY,
    /** 비서가 읽어도 되는 사이트나 탭의 창이 아니거나 그것을 확인하지 못했다. 답하지 않았다. */
    NOT_ALLOWED,
    /** 취소에 글을 붙였거나 글이 너무 길다. 답하지 않았다. */
    INVALID_TEXT,
    /** 작업 기록을 남기지 못해 답하지 않았다. */
    NOT_LOGGED,
    /** 답하기 전에 사람이 브라우저를 넘겨받았다. 답하지 않았다. */
    TAKEN,
    /** 브라우저가 꺼져 있다. 켜지 않는다. */
    BROWSER_STOPPED
}
