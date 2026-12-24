package com.bifos.assistant.browser.application.port;

import com.bifos.assistant.browser.domain.BrowserKey;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * 원격 화면을 여는 카드를 찾는다(docs/features/browser/browser-per-subtask/design.md 의 「로그인과 화면」). 카드는 {@code connector} 가 갖고 {@code browser} 가
 * 그 패키지보다 아래라 이 인터페이스를 두고 {@code connector} 가 구현한다.
 */
public interface BrowserScreenCards {

    /**
     * 그 카드로 열 수 있는 화면이다.
     *
     * @param browserKey 카드를 띄운 일의 브라우저
     * @param openedAt 카드가 화면을 넘긴 시각. 그 뒤에 켠 브라우저에는 카드가 가리키는 화면이 없다
     */
    record ScreenCard(BrowserKey browserKey, Instant openedAt) {
    }


    /** 그 사용자의 열린 카드이고 사람이 브라우저 화면에서 할 일이 남았을 때만 준다. 남의 카드, 닫힌 카드, 없는 카드는 모두 비어 있다. */
    Optional<ScreenCard> find(Long userId, UUID handoffId);
}
