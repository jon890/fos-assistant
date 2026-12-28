package com.bifos.assistant.browser.lock.application.port;

import com.bifos.assistant.browser.lock.application.dto.BrowserHandedWork;
import com.bifos.assistant.browser.lock.application.dto.BrowserWork;
import com.bifos.assistant.browser.lock.application.dto.HumanCard;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 화면 위 띠에 보일 일의 이름을 고른다(docs/features/browser/browser-lock/design.md 의 「띠의 일 이름」, 설계 DECISION22). 이름은 대화, 하위 작업,
 * 넘기기, 승인에서 오고 {@code browser} 가 그 패키지보다 아래라 이 인터페이스를 두고 {@code connector} 가 구현한다. 그 사용자 자신의 일에서만 고른다.
 */
public interface BrowserOwnerLabels {

    /** 차례 줄을 쥔 열쇠의 일이다. 찾지 못하면 비어 있다. */
    Optional<BrowserWork> work(Long userId, String holderKey);


    /**
     * 사람 차지를 만드는 열린 부탁 카드 가운데 가장 최근 카드와 나머지 수다. 없으면 비어 있다.
     *
     * @param seatCards 이 브라우저의 사람 차지를 만든 일
     * @param since 그 브라우저가 이번에 켜진 시각
     * @param humanActiveAt 사람 차지 동안 원격 화면에 마지막으로 입력한 시각. 없으면 {@code null}
     */
    Optional<BrowserHandedWork> handed(Long userId, Set<HumanCard> seatCards, Instant since, Instant humanActiveAt);


    /** 그 사용자의 카드가 화면을 넘긴 시각이다. 없는 카드면 비어 있다. */
    Optional<Instant> handedAt(Long userId, UUID card);
}
