package com.bifos.assistant.browser.runcard.application.port;

import java.util.Optional;

/**
 * 플러그인이 중계로 쥔 탭이 어느 루트 실행의 것인지 찾는다(docs/features/connectors/chat-service-connection/design.md 의 「PR5 브라우저 카드」).
 *
 * <p>실행과 플러그인 카탈로그는 {@code browser} 보다 위 층이 갖는다. {@code connector} 가 구현한다.
 */
public interface BrowserRunOrigins {

    /** 그 사용자의 「내 브라우저」 를 쓰는 플러그인 도구가 도는 루트 실행이 정확히 하나면 그 번호다. 없거나 둘 이상이면 비어 있다. */
    Optional<Long> root(long userId);
}
