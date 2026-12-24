package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.browser.lock.application.port.BrowserHumanCards;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 사람이 카드로 그 브라우저를 넘겨받았는지 판정하고 브라우저마다 마지막 판정을 메모리에 둔다(docs/features/browser/browser-lock/design.md 의 「주인
 * 판정」).
 *
 * <p>사람 차지는 그 일이 띄운 열린 카드({@link BrowserHumanCards})가 만든다. DB 를 읽으므로 원격 화면의 입력마다 읽지 않고 {@link #cached} 를 쓴다. 다시 읽는
 * 때는 카드가 낸 사건, 열린 화면의 탭 확인, 차례 줄 훑기다. 사람 차지가 새로 생기면 열린 중계 연결을 닫는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserHumanCharge {

    private final UserBrowserRepository browsers;
    private final BrowserHumanCards cards;
    private final BrowserLoginHold relays;
    private final Clock clock;
    private final Map<BrowserKey, HumanCharge> last = new ConcurrentHashMap<>();
    /** 사람 차지 동안 원격 화면에 마지막으로 입력한 시각이다. 로그인 카드의 10분을 이 시각부터도 센다. */
    private final Map<BrowserKey, Instant> humanInputs = new ConcurrentHashMap<>();


    /** 지금 사람이 브라우저를 넘겨받았는가. DB 를 읽는다. 읽지 못하면 런타임 예외다. 중계와 Control Plane 브라우저 도구의 거절이 쓴다. */
    public boolean human(BrowserKey browserKey) {
        return read(browserKey).human();
    }


    /** 마지막 판정이다. 없으면 읽는다. 읽지 못하면 아무도 쥐지 않은 것으로 본다. 실제 조작 직전에는 {@link #human} 으로 다시 본다. */
    public HumanCharge cached(BrowserKey browserKey) {
        HumanCharge known = last.get(browserKey);
        if (known != null) {
            return known;
        }
        try {
            return read(browserKey);
        } catch (RuntimeException ex) {
            log.debug("browser human charge read failed userId={} kind={}", browserKey.userId(), ex.getClass().getSimpleName());
            return HumanCharge.NOBODY;
        }
    }


    /** 다시 읽어 마지막 판정을 바꾼다. 실패하면 앞 판정을 그대로 둔다. */
    public void refresh(BrowserKey browserKey) {
        try {
            read(browserKey);
        } catch (RuntimeException ex) {
            log.debug("browser human charge refresh failed userId={} kind={}", browserKey.userId(), ex.getClass().getSimpleName());
        }
    }


    /** 사람 차지 동안 원격 화면에 입력했다. */
    public void humanInput(BrowserKey browserKey) {
        humanInputs.put(browserKey, clock.instant());
    }


    /** 자리를 돌려줬다. 그 일의 판정을 지운다. */
    void forget(BrowserKey browserKey) {
        last.remove(browserKey);
        humanInputs.remove(browserKey);
    }


    /** 지금 판정이다. DB 를 읽는다. 읽지 못하면 런타임 예외다. */
    public HumanCharge read(BrowserKey browserKey) {
        UserBrowser browser = browsers.find(browserKey).filter(row -> row.status() == UserBrowserStatus.RUNNING).orElse(null);
        HumanCharge now = browser == null || browser.screenSince() == null ? HumanCharge.NOBODY : chargeOf(browserKey, browser.screenSince());
        if (!now.human()) {
            humanInputs.remove(browserKey);
        }
        HumanCharge before = last.put(browserKey, now);
        if (now.human() && (before == null || !before.human())) {
            // 사람 차지가 시작됐다. 열린 중계를 닫아 사람이 넘겨받은 화면에 비서 입력이 끼지 않게 한다
            relays.closeRelays(browser.id());
        }
        return now;
    }


    private HumanCharge chargeOf(BrowserKey browserKey, Instant since) {
        Instant activeAt = humanInputs.get(browserKey);
        return new HumanCharge(cards.holding(browserKey, since, activeAt), since, activeAt);
    }
}
