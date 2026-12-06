package com.bifos.assistant.browser.application.dto;

/** 탭을 넘겨받을 대화와 하위 작업이다. 서명한 호출의 실행에서 정하고 도구 인자로 받지 않는다. */
public record BrowserTabScope(Long conversationId, Long subtaskId) {
}
