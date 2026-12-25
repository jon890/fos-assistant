package com.bifos.assistant.browser.lock.application.dto;

import com.bifos.assistant.browser.domain.BrowserKey;

/** 그 브라우저를 조작하는 쪽이 바뀌었을 수 있다. 카드가 열리거나 닫힐 때 낸다. 받은 쪽은 사람 차지를 다시 읽는다. */
public record BrowserOwnerChanged(BrowserKey browserKey) {
}
