package com.bifos.assistant.quality.browserguide.domain.type;

/** 실행 하나가 화면 도구를 쓰기 전에 브라우저 공통 요령을 읽었는지의 판정이다. */
public enum BrowserGuideVerdict {
    /** 그 실행이나 같은 대화의 앞 turn 이 첫 화면 도구 호출 전에 읽었다. */
    READ_FIRST,
    /** 화면 도구를 썼는데 먼저 읽지 않았다. */
    SKIPPED,
    /** 실제 이름을 모르는 중계 호출이 첫 화면 도구 호출 앞에 있어 판정하지 못했다. 비율의 분모와 분자에서 뺀다. */
    UNDECIDED,
    /** 이름을 아는 화면 도구 호출이 없어 세지 않는다. */
    NOT_COUNTED
}
