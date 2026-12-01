package com.bifos.assistant.browser.application.dto;

/** 카드 없는 누르기 하나의 결과다(docs/features/profile-browser-sync/design.md 의 「두 번째 PR 쓰기 판정과 승인 없는 동작」). */
public enum PageClickStatus {
    /** 눌렀다. 링크면 그 주소로 탭을 옮겼다. */
    OK,
    /** 쓰기일 수 있는 요소라 카드 없이 누르지 않았다. 화면 조작 카드로 부른다. */
    NEEDS_APPROVAL,
    /** 사람만 할 요소다. 누르지 않았다. */
    HUMAN_ONLY,
    /** 지금 화면에 그 번호의 요소가 없다. */
    UNKNOWN_ELEMENT,
    /** 읽은 뒤 누르기 전에 화면이 바뀌어 누르지 않았다. */
    PAGE_CHANGED,
    /** 브라우저가 꺼져 있다. 켜지 않는다. */
    BROWSER_STOPPED,
    /** 지금 목록에 없는 탭이다. 다른 작업이 쥐었거나 넘기기 카드가 지키는 탭도 여기 든다. */
    UNKNOWN_TAB,
    /** 막는 사이트이거나 공개 웹 주소가 아니다. */
    BLOCKED_SITE
}
