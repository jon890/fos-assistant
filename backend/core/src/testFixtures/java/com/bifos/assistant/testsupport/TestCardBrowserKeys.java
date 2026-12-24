package com.bifos.assistant.testsupport;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import java.util.Optional;
import java.util.UUID;

/** 카드를 어느 일이 만들었는지는 상관없는 테스트가 쓴다. 같은 사용자의 카드는 모두 {@link BrowserKeys#browser} 의 브라우저를 가리킨다. */
public final class TestCardBrowserKeys extends CardBrowserKeys {

    private TestCardBrowserKeys() {
        super(null);
    }


    public static CardBrowserKeys cardKeys() {
        return new TestCardBrowserKeys();
    }


    @Override
    public BrowserKey of(Long userId, Long originExecutionId, UUID cardId) {
        return BrowserKeys.browser(userId);
    }


    @Override
    public Optional<BrowserKey> ofExecution(Long userId, Long executionId) {
        return Optional.of(BrowserKeys.browser(userId));
    }
}
