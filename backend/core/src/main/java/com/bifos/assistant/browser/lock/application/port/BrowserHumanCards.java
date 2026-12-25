package com.bifos.assistant.browser.lock.application.port;

import com.bifos.assistant.browser.lock.application.dto.HumanCard;
import java.time.Instant;
import java.util.Set;

/**
 * 열린 브라우저 넘기기 카드가 사람 차지를 만드는지 답한다(docs/features/browser/browser-lock/design.md 의 「주인 판정」). 넘기기는 {@code connector}
 * 가 갖고 {@code browser} 가 그 패키지보다 아래라 이 인터페이스를 두고 {@code connector} 가 구현한다.
 */
public interface BrowserHumanCards {

    /**
     * 사람 차지를 만드는 카드다. 비어 있으면 사람 차지가 아니다. 어느 일이 넘겼는지 알아야 남의 카드에 밀린 일을 넘긴 일로 잘못 끝내지 않는다.
     *
     * <p>대화가 있고 {@code since} 뒤에 생긴 열린 넘기기 가운데 단계가 {@code HUMAN_BROWSER}, {@code CONNECTION} 이 아닌 것을 센다. 로그인 카드는
     * 카드를 띄운 때나 사람이 카드에서 마지막으로 요청을 보낸 때부터 10분 안만 센다.
     *
     * @param since 그 브라우저가 이번에 켜진 시각. 그 전에 생긴 카드의 탭은 이미 없다
     * @param humanActiveAt 사람 차지 동안 원격 화면에 마지막으로 입력한 시각. 없으면 {@code null}. 원격 화면으로 직접 로그인하는 사람이 10분을 넘겨
     * 차지를 잃지 않게 로그인 카드의 10분을 이 시각부터도 센다
     */
    Set<HumanCard> holding(Long userId, Instant since, Instant humanActiveAt);
}
