package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.application.BrowserHumanStops;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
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

    /** 사람이 없다는 답이 겹친 읽기 때문에 버려질 때 읽는 횟수의 상한이다 */
    private static final int MAX_READS = 3;

    private final UserBrowserRepository browsers;
    private final BrowserHumanCards cards;
    private final BrowserHumanStops stops;
    private final Clock clock;
    private final Map<BrowserKey, Judged> last = new ConcurrentHashMap<>();
    /** 사람이 원격 화면을 열었거나 사람 차지 동안 마지막으로 입력한 시각이다. 로그인 카드의 10분을 이 시각부터도 센다. */
    private final Map<BrowserKey, Instant> humanInputs = new ConcurrentHashMap<>();


    /** 지금 사람이 브라우저를 넘겨받았는가. DB 를 읽는다. 읽지 못하면 런타임 예외다. 중계와 Control Plane 브라우저 도구의 거절이 쓴다. */
    public boolean human(BrowserKey browserKey) {
        return read(browserKey).human();
    }


    /** 마지막 판정이다. 없으면 읽는다. 읽지 못하면 아무도 쥐지 않은 것으로 본다. 실제 조작 직전에는 {@link #human} 으로 다시 본다. */
    public HumanCharge cached(BrowserKey browserKey) {
        Judged known = last.get(browserKey);
        if (known != null) {
            return known.charge();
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


    /** 사람이 원격 화면을 열었거나 사람 차지 동안 입력했다. */
    public void humanInput(BrowserKey browserKey) {
        humanInputs.put(browserKey, clock.instant());
    }


    /** 자리를 돌려줬다. 그 일의 판정을 지운다. */
    void forget(BrowserKey browserKey) {
        last.remove(browserKey);
        humanInputs.remove(browserKey);
    }


    /**
     * 지금 판정이다. DB 를 읽어 답하고 마지막 판정을 바꾼다. 읽지 못하면 런타임 예외다. 읽는 사이 다른 읽기가 사람 차지를 적었으면 사람이 없다는 답은 카드가
     * 열리기 전의 상태인지 끝난 뒤의 상태인지 알 수 없다. 버리고 다시 읽는다. 다시 읽어도 되풀이되면 사람 차지로 남기고 다음 읽기가 바로잡는다. 트랜잭션이 묶여
     * 있으면(커밋 뒤 사건도 든다) 다시 읽어도 같은 옛 줄을 받으므로 다시 읽지 않고 사람 차지로 남긴다.
     */
    public HumanCharge read(BrowserKey browserKey) {
        int reads = TransactionSynchronizationManager.isSynchronizationActive() ? 1 : MAX_READS;
        Reading judged = readOnce(browserKey);
        for (int read = 1; judged.stale() && read < reads; read++) {
            judged = readOnce(browserKey);
        }
        return judged.charge();
    }


    /** 한 번 읽어 마지막 판정으로 둔다. 읽는 사이 사람 차지가 적혔으면 사람이 없다는 답을 버리고 적힌 사람 차지를 준다. */
    private Reading readOnce(BrowserKey browserKey) {
        long seen = humanCount(last.get(browserKey));
        Instant activeAt = humanInputs.get(browserKey);
        UserBrowser browser = browsers.find(browserKey).filter(row -> row.status() == UserBrowserStatus.RUNNING).orElse(null);
        HumanCharge now = browser == null || browser.startedAt() == null ? HumanCharge.NOBODY : chargeOf(browserKey, browser.startedAt(), activeAt);
        AtomicBoolean started = new AtomicBoolean();
        AtomicBoolean stale = new AtomicBoolean();
        Judged kept = last.compute(browserKey, (id, before) -> {
            long count = humanCount(before);
            if (now.human()) {
                started.set(before == null || !before.charge().human());
                return new Judged(now, count + 1);
            }
            if (before != null && count != seen) {
                stale.set(true);
                return before;
            }
            if (activeAt != null) {
                // 읽는 사이 화면을 열거나 입력해 새로 적은 시각은 지우지 않는다
                humanInputs.remove(id, activeAt);
            }
            return new Judged(now, count);
        });
        if (started.get()) {
            // 사람 차지가 시작됐다. 열린 중계와 도는 조작을 멈춰 사람이 넘겨받은 화면에 비서 입력이 끼지 않게 한다
            stops.stopAll(browser.id());
        }
        return new Reading(kept.charge(), stale.get());
    }


    private static long humanCount(Judged judged) {
        return judged == null ? 0 : judged.humanCount();
    }


    private HumanCharge chargeOf(BrowserKey browserKey, Instant since, Instant activeAt) {
        return new HumanCharge(cards.holding(browserKey, since, activeAt), since, activeAt);
    }


    /**
     * 마지막 판정이다.
     *
     * @param humanCount 지금까지 사람 차지로 적은 횟수. 읽기를 시작할 때와 다르면 그 사이 사람 차지가 적혔다
     */
    private record Judged(HumanCharge charge, long humanCount) {
    }

    /** @param stale 읽은 답을 버려 다시 읽어야 하는가 */
    private record Reading(HumanCharge charge, boolean stale) {
    }
}
