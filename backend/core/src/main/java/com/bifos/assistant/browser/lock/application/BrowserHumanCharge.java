package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.browser.lock.application.dto.HumanCard;
import com.bifos.assistant.browser.application.BrowserHumanStops;
import com.bifos.assistant.browser.application.port.BrowserApprovedRuns;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.browser.lock.application.port.BrowserHumanCards;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 사람 차지와 승인한 실행을 판정하고 사용자마다 마지막 판정을 메모리에 둔다(docs/features/browser/browser-lock/design.md 의 「주인
 * 판정」).
 *
 * <p>사람 차지는 열린 브라우저 넘기기 카드({@link BrowserHumanCards})로만 생긴다. DB 를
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
    private final BrowserHumanStops stops;
    private final Clock clock;
    /** 카드의 일이 어느 자리를 쓰는지 묻는다. 줄이 이 판정에 기대므로 늦게 받는다. */
    private final ObjectProvider<BrowserTurns> turns;
    private final Map<Long, Judged> last = new ConcurrentHashMap<>();
    /** 사람이 원격 화면을 열었거나 사람 차지 동안 마지막으로 입력한 시각이다. 로그인 카드의 10분을 이 시각부터도 센다. */
    private final Map<BrowserSeat, Instant> humanInputs = new ConcurrentHashMap<>();
    /** 사람이 카드에서 원격 화면을 연 횟수다. 비서의 다시 로그인이 시작한 뒤 사람이 화면을 열었는지 견준다. */
    private final Map<BrowserSeat, Long> screenOpens = new ConcurrentHashMap<>();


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


    /** 사람이 원격 화면을 열었거나 사람 차지 동안 입력했다. */
    public void humanInput(BrowserSeat seat) {
        humanInputs.put(seat, clock.instant());
    }


    /** 사람이 카드에서 원격 화면을 열었다. 승인한 실행이 도는 동안은 시각을 남기지 않는다. 오래된 카드의 화면을 열었다고 그 실행이 끊기면 결과를 모르게 된다(browser-cowork 스펙 REQ6). */
    void screenOpened(BrowserSeat seat) {
        if (!approvedOn(seat, browsers.findByUserIdOrderBySeatNoAsc(seat.userId()).size() <= 1 && !manySeats(seat.userId()))) {
            screenOpens.merge(seat, 1L, Long::sum);
            humanInput(seat);
        }
        refresh(seat.userId());
    }


    /** 사람이 카드에서 원격 화면을 연 횟수다. 승인한 실행이 도는 동안 보기 전용으로 연 것은 세지 않는다. 서버가 켜진 뒤만 센다. */
    long screenOpens(BrowserSeat seat) {
        return screenOpens.getOrDefault(seat, 0L);
    }


    /** 승인한 실행이 그 자리의 화면을 쓰는 중인가. 어느 자리인지 모르면 참이다. */
    private boolean approvedOn(BrowserSeat seat, boolean onlySeat) {
        if (!approvedRuns.running(seat.userId())) {
            return false;
        }
        Set<String> works = onlySeat ? Set.of() : approvedRuns.works(seat.userId());
        return works.isEmpty() || works.stream().anyMatch(work -> turns.getObject().usesSeat(seat.userId(), work, seat.no()));
    }


    /**
     * DB 를 읽어 답하고 마지막 판정을 바꾼다. 읽는 사이 다른 읽기가 사람 차지를 적었으면 사람이 없다는 답은 카드가 열리기 전의 상태인지 끝난 뒤의 상태인지 알 수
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
        Map<BrowserSeat, Instant> inputs = humanInputs.entrySet().stream().filter(entry -> entry.getKey().userId().equals(userId))
            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        List<UserBrowser> owned = browsers.findByUserIdOrderBySeatNoAsc(userId);
        HumanCharge now = chargeOf(userId, owned, inputs);
        // 사람 차지가 시작된 브라우저다
        List<UserBrowser> started = new ArrayList<>();
        AtomicBoolean stale = new AtomicBoolean();
        last.compute(userId, (id, before) -> {
            long count = humanCount(before);
            long nobody = nobodyCount(before);
            if (now.human()) {
                if (!lastRead && nobody != nobodyCount(seen)) {
                    stale.set(true);
                    return before;
                }
                forget(inputs, now);
                started.clear();
                owned.stream().filter(browser -> now.seat(browser.seatNo()).human())
                    .filter(browser -> before == null || !before.charge().seat(browser.seatNo()).human()).forEach(started::add);
                return new Judged(now, count + 1, nobody);
            }
            if (count != humanCount(seen)) {
                stale.set(true);
                return before;
            }
            forget(inputs, now);
            return new Judged(now, count, nobody + 1);
        });
        // 넘기기 카드가 열린 때도 열린 중계를 닫아 사람이 넘겨받은 화면에 비서 입력이 끼지 않게 한다. 다른 자리의 중계는 그대로 둔다
        started.forEach(browser -> stops.stopAll(browser.id()));
        return stale.get() ? Optional.empty() : Optional.of(now);
    }


    /** 사람이 쥐지 않은 자리의 입력 시각을 지운다. 읽는 사이 화면을 열거나 입력해 새로 적은 시각은 지우지 않는다. */
    private void forget(Map<BrowserSeat, Instant> inputs, HumanCharge now) {
        inputs.forEach((seat, at) -> {
            if (!now.seat(seat.no()).human()) {
                humanInputs.remove(seat, at);
            }
        });
    }


    private static long humanCount(Judged judged) {
        return judged == null ? 0 : judged.humanCount();
    }


    private static long nobodyCount(Judged judged) {
        return judged == null ? 0 : judged.nobodyCount();
    }


    /** 자리를 둘 이상 열었는가. 방금 연 자리는 아직 켜지 않아 브라우저의 줄이 없을 수 있다. */
    private boolean manySeats(Long userId) {
        BrowserTurns opened = turns.getIfAvailable();
        return opened != null && opened.seatCount(userId) > 1;
    }


    /** 켜진 자리마다 판정하고 합친다. 자리가 하나면 그 자리의 판정이다. */
    private HumanCharge chargeOf(Long userId, List<UserBrowser> owned, Map<BrowserSeat, Instant> inputs) {
        if (owned.size() == 1 && !manySeats(userId)) {
            UserBrowser browser = owned.getFirst();
            return browser.status() != UserBrowserStatus.RUNNING ? HumanCharge.NOBODY : chargeOf(userId, browser, inputs.get(browser.seat()), true);
        }
        Map<Integer, HumanCharge> seats = new HashMap<>();
        for (UserBrowser browser : owned) {
            if (browser.status() == UserBrowserStatus.RUNNING) {
                HumanCharge read = chargeOf(userId, browser, inputs.get(browser.seat()), false);
                // 카드는 그 카드를 띄운 일의 자리만 붙잡는다
                Set<HumanCard> cards = read.cards().stream().filter(card -> turns.getObject().usesSeat(userId, card.work(), browser.seatNo()))
                    .collect(Collectors.toUnmodifiableSet());
                boolean human = !cards.isEmpty();
                boolean approved = !human && approvedOn(browser.seat(), false);
                seats.put(browser.seatNo(), new HumanCharge(human, approved, read.startedAt(), read.activeAt(), cards));
            }
        }
        if (seats.isEmpty()) {
            return HumanCharge.NOBODY;
        }
        Set<HumanCard> cards = seats.values().stream().flatMap(seat -> seat.cards().stream()).collect(Collectors.toUnmodifiableSet());
        Instant startedAt = seats.values().stream().map(HumanCharge::startedAt).filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
        Instant activeAt = seats.values().stream().map(HumanCharge::activeAt).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
        return new HumanCharge(!cards.isEmpty(), seats.values().stream().anyMatch(HumanCharge::approved), startedAt, activeAt, cards, Map.copyOf(seats));
    }


    private HumanCharge chargeOf(Long userId, UserBrowser browser, Instant activeAt, boolean onlySeat) {
        Set<HumanCard> works = browser.screenSince() == null ? Set.of() : cards.holding(userId, browser.screenSince(), activeAt);
        boolean human = !works.isEmpty();
        return new HumanCharge(human, !human && onlySeat && approvedRuns.running(userId), browser.screenSince(), activeAt, works);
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
