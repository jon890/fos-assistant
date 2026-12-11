package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.port.BrowserApprovedRuns;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.browser.lock.application.port.BrowserHumanCards;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 사람 차지와 가져오기를 막는 승인한 실행을 판정하고 사용자마다 마지막 판정을 메모리에 둔다(docs/features/browser/browser-lock/design.md 의 「주인
 * 판정」).
 *
 * <p>사람 차지는 둘이다. 가져오기({@code user_browser.human_held_at})와 열린 브라우저 넘기기 카드({@link BrowserHumanCards})다. 둘 다 DB 를
 * 읽으므로 원격 화면의 입력마다 읽지 않고 {@link #cached} 를 쓴다. 다시 읽는 때는 주인이 바뀌는 자리가 낸 사건, 열린 화면의 탭 확인, 차례 줄 훑기다.
 * 사람 차지가 새로 생기면 열린 중계 연결을 닫는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserHumanCharge {

    private final UserBrowserRepository browsers;
    private final BrowserHumanCards cards;
    private final BrowserApprovedRuns approvedRuns;
    private final BrowserHumanHold holds;
    private final Clock clock;
    private final Map<Long, HumanCharge> last = new ConcurrentHashMap<>();
    /** 사람 차지 동안 원격 화면에 마지막으로 입력한 시각이다. 로그인 카드의 10분을 이 시각부터도 센다. */
    private final Map<Long, Instant> humanInputs = new ConcurrentHashMap<>();


    /** 지금 사람이 브라우저를 쥐었는가. DB 를 읽는다. 읽지 못하면 런타임 예외다. 중계와 Control Plane 브라우저 도구의 거절이 쓴다. */
    public boolean human(Long userId) {
        return load(userId).human();
    }


    /** 지금 판정이다. DB 를 읽는다. 읽지 못하면 런타임 예외다. 차례 줄의 훑기가 쓴다. */
    public HumanCharge read(Long userId) {
        return load(userId);
    }


    /** 마지막 판정이다. 없으면 읽는다. 읽지 못하면 비어 있다. 차례 줄은 비어 있으면 사람 차지로 보고 차례를 주지 않는다(설계의 「실패와 일관성」). */
    public Optional<HumanCharge> known(Long userId) {
        HumanCharge known = last.get(userId);
        if (known != null) {
            return Optional.of(known);
        }
        try {
            return Optional.of(load(userId));
        } catch (RuntimeException ex) {
            log.debug("browser human charge read failed userId={} kind={}", userId, ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /** 마지막 판정이다. 없으면 읽는다. 읽지 못하면 아무도 쥐지 않은 것으로 본다(PR1 은 차례 줄만으로 비서의 쓰는 중을 안다). */
    public HumanCharge cached(Long userId) {
        return known(userId).orElse(HumanCharge.NOBODY);
    }


    /** 마지막 판정만 읽는다. DB 를 읽지 않으므로 차례 줄의 잠금 안에서 부른다. 판정이 없으면 비어 있다. */
    Optional<HumanCharge> lastKnown(Long userId) {
        return Optional.ofNullable(last.get(userId));
    }


    /** 다시 읽어 마지막 판정을 바꾼다. 실패하면 앞 판정을 그대로 둔다. */
    public void refresh(Long userId) {
        try {
            load(userId);
        } catch (RuntimeException ex) {
            log.debug("browser human charge refresh failed userId={} kind={}", userId, ex.getClass().getSimpleName());
        }
    }


    /** 사람 차지 동안 원격 화면에 입력했다. */
    public void humanInput(Long userId) {
        humanInputs.put(userId, clock.instant());
    }


    private HumanCharge load(Long userId) {
        UserBrowser browser = browsers.findByUserId(userId).orElse(null);
        HumanCharge now = browser == null || browser.status() != UserBrowserStatus.RUNNING ? HumanCharge.NOBODY : chargeOf(userId, browser);
        if (!now.human()) {
            humanInputs.remove(userId);
        }
        HumanCharge before = last.put(userId, now);
        if (now.human() && (before == null || !before.human())) {
            // 사람 차지가 시작됐다. 넘기기 카드가 열린 때도 열린 중계를 닫아 사람이 넘겨받은 화면에 비서 입력이 끼지 않게 한다
            holds.closeRelays(browser.id());
        }
        return now;
    }


    private HumanCharge chargeOf(Long userId, UserBrowser browser) {
        Instant activeAt = humanInputs.get(userId);
        Instant takenAt = browser.heldByHuman() ? browser.humanHeldAt() : null;
        boolean human = takenAt != null || browser.screenSince() != null && cards.holding(userId, browser.screenSince(), activeAt);
        return new HumanCharge(human, !human && approvedRuns.running(userId), browser.screenSince(), takenAt, activeAt);
    }

}
