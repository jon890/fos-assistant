package com.bifos.assistant.browser.application.dto;

/** 탭 하나를 읽은 결과의 종류다(docs/features/agent-browser/design.md 의 「PR2 페이지 읽기」). */
public enum PageReadStatus {
    /** 읽었다. */
    OK,
    /** 브라우저가 꺼져 있다. 켜지 않는다. */
    BROWSER_STOPPED,
    /** 지금 목록에 없는 탭이다. 다른 작업이 쥐었거나 넘기기 카드가 지키는 탭도 여기 든다. */
    UNKNOWN_TAB,
    /** 막는 사이트이거나 공개 웹 주소가 아니다. 붙지 않는다. */
    BLOCKED_SITE,
    /** 읽는 사이 다른 페이지로 갔다. 읽은 것을 버린다. */
    PAGE_CHANGED
}
