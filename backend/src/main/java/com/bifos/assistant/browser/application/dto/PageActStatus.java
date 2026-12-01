package com.bifos.assistant.browser.application.dto;

/** 화면 묶음 조작의 결과다(docs/features/agent-browser/design.md 의 「PR3 화면 묶음 조작」). */
public enum PageActStatus {
    /** 모든 단계를 했다. */
    DONE,
    /** 모든 단계를 하고 사람만 할 단추 앞에서 멈췄다. 넘기기 카드를 띄운다. */
    HANDED_OFF,
    /** 실행 직전 화면이 승인 때와 달라 아무것도 하지 않았다. */
    SCREEN_CHANGED,
    /** 몇 단계를 한 뒤 화면이 바뀌어 남은 단계를 멈췄다. */
    STOPPED,
    /** 사람이 「직접 할게요」 로 브라우저를 넘겨받아 멈췄다. */
    TAKEN_OVER,
    /** 브라우저가 꺼져 있다. 켜지 않는다. */
    BROWSER_STOPPED,
    /** 지금 목록에 없는 탭이다. 다른 작업이 쥐었거나 넘기기 카드가 지키는 탭도 여기 든다. */
    UNKNOWN_TAB,
    /** 막는 사이트이거나 공개 웹 주소가 아니다. 붙지 않는다. */
    BLOCKED_SITE,
    /** 편집기에 문단을 나누는 사이 그 편집기의 글이 비었거나 편집기가 사라져 남은 글을 넣지 않았다. 편집기가 문단 나눔을 보내기로 다뤘을 수 있다. */
    EDITOR_CLEARED
}
