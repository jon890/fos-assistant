package com.bifos.assistant.browser.lock.application.dto;

/**
 * 차례 줄이 그 열쇠의 일을 끝난 것으로 보고 줄에서 뺐다. 비서 일의 탭을 닫는다(docs/features/browser/browser-lock/design.md 의 「탭을 닫는 때」).
 */
public record BrowserWorkEnded(Long userId, String key) {
}
