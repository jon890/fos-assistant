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
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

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

    /** 읽은 답이 겹친 읽기 때문에 버려질 때 읽는 횟수의 상한이다 */
    private static final int MAX_READS = 3;

    private final UserBrowserRepository browsers;
    private final BrowserHumanCards cards;
    private final BrowserApprovedRuns approvedRuns;
    private final BrowserHumanHold holds;
    private final Clock clock;
    private final Map<Long, Judged> last = new ConcurrentHashMap<>();
    /** 사람 차지 동안 원격 화면에 마지막으로 입력한 시각이다. 로그인 카드의 10분을 이 시각부터도 센다. */
    private final Map<Long, Instant> humanInputs = new ConcurrentHashMap<>();
    /** 돌려주기 전에 원격 화면에 마지막으로 입력한 시각이다. 사람 차지는 만들지 않고 열어 둔 로그인 카드의 기한만 센다. */
    private final Map<Long, Instant> givenBackInputs = new ConcurrentHashMap<>();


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
        Optional<HumanCharge> known = lastKnown(userId);
        if (known.isPresent()) {
            return known;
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
        return Optional.ofNullable(last.get(userId)).map(Judged::charge);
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


    /**
     * 사람이 돌려줬다. 돌려줄 때 본 마지막 입력({@code seen})을 잊고 다시 판정한다. 가져온 동안 화면을 만진 것이 오래된 로그인 카드를 다시 10분 동안 사람 차지로
     * 만들지 않게 한다. 그 뒤에 들어온 입력과 카드 자체의 10분은 그대로 남는다.
     */
    public void forgetInput(Long userId, Instant seen) {
        if (seen != null) {
            givenBackInputs.put(userId, seen);
            humanInputs.remove(userId, seen);
            refresh(userId);
        }
    }


    /** 돌려주기 전의 마지막 입력 시각이다. 없으면 null 이다. 돌려줬다고 열어 둔 로그인 카드가 바로 만료되지 않게 카드의 기한이 쓴다. */
    public Instant givenBackInputAt(Long userId) {
        return givenBackInputs.get(userId);
    }


    /**
     * DB 를 읽어 답하고 마지막 판정을 바꾼다. 읽는 사이 다른 읽기가 사람 차지를 적었으면 사람이 없다는 답은 가져오기 전의 상태인지 돌려준 뒤의 상태인지 알 수
     * 없다. 반대로 사람 없음이 적혔으면 사람 차지라는 답이 끝나기 전의 상태일 수 있다. 어느 쪽이든 버리고 다시 읽는다. 다시 읽어도 되풀이되면 사람 차지로 남기고
     * 다음 읽기가 바로잡는다.
     * 트랜잭션이 묶여 있으면(커밋 뒤 사건도 든다) 다시 읽어도 같은 옛 줄을 받으므로 다시 읽지 않고 사람 차지로 남긴다.
     */
    private HumanCharge load(Long userId) {
        int reads = TransactionSynchronizationManager.isSynchronizationActive() ? 1 : MAX_READS;
        Optional<HumanCharge> judged = readOnce(userId, reads == 1);
        for (int read = 2; judged.isEmpty() && read <= reads; read++) {
            judged = readOnce(userId, read == reads);
        }
        return judged.orElseGet(() -> last.get(userId).charge());
    }


    /**
     * 한 번 읽어 마지막 판정으로 둔다. 읽는 사이 반대 판정이 적혀 읽은 답을 버렸으면 비어 있다.
     *
     * @param lastRead 다시 읽지 않는다. 사람 차지라는 답은 버리지 않고 남긴다
     */
    private Optional<HumanCharge> readOnce(Long userId, boolean lastRead) {
        Judged seen = last.get(userId);
        UserBrowser browser = browsers.findByUserId(userId).orElse(null);
        HumanCharge now = browser == null || browser.status() != UserBrowserStatus.RUNNING ? HumanCharge.NOBODY : chargeOf(userId, browser);
        AtomicBoolean started = new AtomicBoolean();
        AtomicBoolean stale = new AtomicBoolean();
        last.compute(userId, (id, before) -> {
            long count = humanCount(before);
            long nobody = nobodyCount(before);
            if (now.human()) {
                if (!lastRead && nobody != nobodyCount(seen)) {
                    stale.set(true);
                    return before;
                }
                started.set(before == null || !before.charge().human());
                return new Judged(now, count + 1, nobody);
            }
            if (count != humanCount(seen)) {
                stale.set(true);
                return before;
            }
            // 가져오기가 끝났다. 화면이 다른 일로 넘어가 로그인 카드를 세지 않으면 돌려주기의 첫 재판정이 여기로 온다. 버리지 않고 카드의 기한에 남긴다
            Instant input = humanInputs.remove(id);
            if (input != null && before != null && before.charge().taken()) {
                givenBackInputs.put(id, input);
            }
            return new Judged(now, count, nobody + 1);
        });
        if (started.get()) {
            // 사람 차지가 시작됐다. 넘기기 카드가 열린 때도 열린 중계를 닫아 사람이 넘겨받은 화면에 비서 입력이 끼지 않게 한다
            holds.closeRelays(browser.id());
        }
        return stale.get() ? Optional.empty() : Optional.of(now);
    }


    private static long humanCount(Judged judged) {
        return judged == null ? 0 : judged.humanCount();
    }


    private static long nobodyCount(Judged judged) {
        return judged == null ? 0 : judged.nobodyCount();
    }


    private HumanCharge chargeOf(Long userId, UserBrowser browser) {
        Instant activeAt = humanInputs.get(userId);
        Instant takenAt = browser.heldByHuman() ? browser.humanHeldAt() : null;
        boolean human = takenAt != null || browser.screenSince() != null && cards.holding(userId, browser.screenSince(), activeAt);
        return new HumanCharge(human, !human && approvedRuns.running(userId), browser.screenSince(), takenAt, activeAt);
    }


    /**
     * 마지막 판정이다.
     *
     * @param humanCount 지금까지 사람 차지로 적은 횟수. 읽기를 시작할 때와 다르면 그 사이 사람 차지가 적혔다
     * @param nobodyCount 지금까지 사람 없음으로 적은 횟수. 읽기를 시작할 때와 다르면 그 사이 사람 없음이 적혔다
     */
    private record Judged(HumanCharge charge, long humanCount, long nobodyCount) {
    }
}
