package com.bifos.assistant.browser.login.domain.type;

/** 사용 기록 한 항목의 종류다(docs/features/browser/in-chat-login/design.md 의 「PR2 사용 기록」). JSON 에 이름으로 남으므로 이름을 바꾸지 않는다. */
public enum SavedLoginEvent {
    /** 새로 저장했다. 지운 줄에 다시 저장해도 이것이다. */
    SAVED,
    /** 값이 있는 줄을 새 값으로 바꿨다. */
    REPLACED,
    /** 사용자가 값을 지웠다. */
    DELETED,
    /** 저장한 값으로 다시 로그인했다. */
    USED,
    /** 저장한 값으로 다시 로그인하려다 실패했다. */
    FAILED,
    /** 꺼내려는 것을 막았다. 값을 풀지 않았다. */
    BLOCKED
}
