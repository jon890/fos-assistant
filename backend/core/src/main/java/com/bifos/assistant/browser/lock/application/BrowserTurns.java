package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.application.dto.BrowserRoomWait;
import com.bifos.assistant.browser.application.service.BrowserSeats;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.domain.BrowserSeatMap;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnGranted;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.lock.application.BrowserTurnLine.BrowserTurnHolder;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.lock.application.dto.BrowserTurnHold;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Comparator;
import java.util.function.Predicate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 브라우저 자리마다 한 건씩 쓰게 하는 차례 줄이다(docs/features/browser/browser-lock/design.md 의 「차례 줄의 바뀜」, ADR-20261208 /
 * browser-owner). 자리마다 줄이 하나이고, 자리가 하나인 사용자는 모든 실행이 같은 줄에 선다. 어느 줄에 설지는 {@link BrowserSeatLines} 가 정한다.
 *
 * <p>차례를 쥔 쪽 하나, 맡아 둔 자리, 기다리는 줄을 JVM 메모리에 둔다. 열쇠는 뜻을 모르는 글이다. 놓으면 맡아 둔 자리, 기다리는 줄 순서로 차례를 넘기고
 * {@link BrowserTurnGranted} 를 낸다. 열쇠의 일이 끝났는지는 {@link BrowserTurnHolders} 에 묻는다. 서버가 다시 뜨면 줄이 사라지고, 하위 작업 쪽은
 * {@code orchestration} 이 브라우저 대기 줄로 다시 세운다.
 *
 * <p>사람 차지 동안은 차례를 주지 않는다. 쥔 쪽은 맡아 둔 자리로 옮긴다. 그 일이 띄운 카드({@code HANDED})나 같은 대화의 앞 카드({@code EARLIER_CARD})면 짧게 끝내고, 남의 카드면
 * {@code HUMAN} 으로 기다렸다가 자리를 돌려받는다. 청한 다른 일은 {@code HUMAN} 으로 줄에 선다. 사람 차지를 읽지 못하면 사람 차지로 본다. 잠금 순서는 사용자 잠금이 먼저이고 이 줄의 잠금은 그 안에서만 잡는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserTurns implements BrowserSeatMap, SmartInitializingSingleton {

    /** 옛 사람 차지를 버리고 다시 훑는 횟수의 상한이다 */
    private static final int MAX_REFRESHES = 3;

    private final BrowserHumanCharge charge;
    private final BrowserTurnHolders holders;
    private final ApplicationEventPublisher events;
    private final LiveProperties<BrowserTurnProperties> properties;
    private final Clock clock;
    private final BrowserScreenLifecycle screens;
    private final BrowserSeats allocator;
    private final Map<Long, BrowserSeatLines> lines = new ConcurrentHashMap<>();


    /**
     * 브라우저를 쓰기 직전에 차례를 청한다. 차례이면 쓴 것으로 적고, 아니면 줄에 세운다. 도구 판정의 제한 시간 안에 답하도록 메모리만 본다.
     *
     * @param conversationId 그 일의 대화. 맡아 둔 자리를 같은 대화의 새 turn 이 받는다. 없으면 {@code null}
     * @param parks 차례가 아니면 실행을 멈췄다가 차례가 오면 다시 실행하는 쪽(하위 작업)인가. 그렇다면 막혔다고 적는다
     */
    public BrowserTurnAnswer request(Long userId, String key, Long conversationId, boolean parks) {
        BrowserTurnAnswer answer = requestOnce(userId, key, conversationId, parks);
        // 새 자리는 가장 오래 기다린 일이 먼저 받는다. 이 일이 받지 못했으면 자리가 더 있는지 다시 본다
        while (!answer.granted() && widen(userId)) {
            answer = requestOnce(userId, key, conversationId, parks);
        }
        return answer;
    }


    private BrowserTurnAnswer requestOnce(Long userId, String key, Long conversationId, boolean parks) {
        Optional<HumanCharge> read = charge.known(userId);
        BrowserSeatLines seats = lines(userId);
        Optional<String> granted;
        BrowserTurnAnswer answer;
        BrowserTurnHolder received = null;
        synchronized (seats) {
            BrowserTurnLine line = seats.place(key, conversationId, parks, humanLines(userId, read));
            Optional<HumanCharge> human = seatCharge(line, BrowserTurnRefresh.current(read, charge.lastKnown(userId)));
            line.touch(key);
            line.remember(key, conversationId);
            if (parks) {
                line.parking.add(key);
            }
            granted = Optional.empty();
            if (BrowserTurnRefresh.humanHolds(human)) {
                BrowserTurnRefresh.holdForHuman(line, human);
                answer = line.whileHuman(key, clock.instant());
            } else {
                granted = line.promote(clock.instant());
                answer = line.peek(key, conversationId, clock.instant());
            }
            answer = countHeld(line, key, answer);
            wakeOther(line, granted, answer);
            if (answer.granted()) {
                received = line.holder;
                line.holder.used = true;
                line.blocked.remove(key);
                line.clearOnGrant(key);
            } else if (parks && (answer.reason() == BrowserTurnReason.OTHER || answer.reason() == BrowserTurnReason.FULL || answer.reason() == BrowserTurnReason.HELD || answer.reason() == BrowserTurnReason.HUMAN)) {
                line.blocked.add(key);
            }
        }
        try {
            noteScreenGrant(userId, received);
        } finally {
            flush(userId, granted);
        }
        return answer;
    }


    void approvalGranted(Long userId, String key) {
        BrowserTurnHolder held = read(userId, key, null, line -> line.holds(key) ? line.holder : null);
        if (held == null) {
            throw new ApiException(ErrorCode.BROWSER_START_FAILED, "browser approval turn changed");
        }
        noteScreenGrant(userId, held);
    }


    private void noteScreenGrant(Long userId, BrowserTurnHolder received) {
        if (received != null) {
            BrowserSeat seat = lines(userId, new BrowserSeat(userId, BrowserSeatLines.FIRST_SEAT), seats -> new BrowserSeat(userId, seats.of(received.key).seatNo));
            screens.awaitInputs(seat);
            if (!read(userId, received.key, false, line -> line.holder == received) || humanNow(userId, received.key)) {
                throw new ApiException(ErrorCode.BROWSER_START_FAILED, "browser turn changed");
            }
            synchronized (received) {
                if (!received.inherited) {
                    try {
                        screens.pass(seat, received.grantedAt);
                        screens.trim(seat, false);
                    } catch (RuntimeException ex) {
                        log.warn("browser screen grant bookkeeping failed kind={}", ex.getClass().getSimpleName());
                    }
                    received.inherited = true;
                }
            }
            recordOwner(seat, received);
        }
    }


    /** 자리의 주인이 바뀌었으면 DB 에 적는다. 이어 가는 답이 앞 답의 자리를 이름만 바꿔 물려받은 때도 적는다. 적지 못하면 다음 청하기에 다시 적는다. */
    private void recordOwner(BrowserSeat seat, BrowserTurnHolder received) {
        read(seat.userId(), received.key, Optional.<String>empty(), BrowserTurnLine::takeUnrecordedOwner).ifPresent(owner -> {
            try {
                allocator.received(seat, owner, received.grantedAt);
            } catch (RuntimeException ex) {
                log.warn("browser seat owner not recorded userId={} kind={}", seat.userId(), ex.getClass().getSimpleName());
                read(seat.userId(), received.key, null, line -> {
                    line.forgetRecorded();
                    return null;
                });
            }
        });
    }


    /** 차례가 오거나 {@code max} 가 지날 때까지 기다린다. 쓴 것으로 적지 않으므로 받은 차례는 다음 브라우저 호출이 쓴다. 맡아 둔 열쇠면 바로 그 까닭을 답한다. 기다린 시간은 벽시계가 아니라 흐른 시간으로 센다. 시계를 멈춘 테스트에서도 상한에 끝난다. 사람 차지를 읽기 전부터 기다리기 직전까지 깨우는 신호가 왔으면 기다리지 않고 다시 확인한다. */
    public BrowserTurnAnswer await(Long userId, String key, Long conversationId, Duration max) {
        long deadline = System.nanoTime() + max.toNanos();
        BrowserSeatLines seats = lines(userId);
        long seen = signals(seats);
        BrowserTurnAnswer answer = peekWaiting(userId, seats, key, conversationId);
        while (!answer.granted() && answer.reason() != BrowserTurnReason.HANDED && answer.reason() != BrowserTurnReason.EARLIER_CARD) {
            long left = (deadline - System.nanoTime()) / 1_000_000;
            if (left <= 0) {
                return answer;
            }
            synchronized (seats) {
                try {
                    if (seats.signals == seen) {
                        seats.wait(left);
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return answer;
                }
                seen = seats.signals;
            }
            answer = peekWaiting(userId, seats, key, conversationId);
        }
        return answer;
    }


    /** 차례를 쥔 열쇠다. 받을 열쇠를 기다리는 맡아 둔 자리도 쥔 쪽이다. 여러 자리를 쓰고 있으면 번호가 앞선 자리의 것이고, 아무도 쥐지 않았으면 비어 있다. 주인 판정이 원격 입력마다 읽는다. */
    public Optional<String> holder(Long userId) {
        BrowserSeatLines seats = lines(userId);
        synchronized (seats) {
            return seats.all().stream().filter(line -> line.holder != null).findFirst().map(line -> line.holder.key);
        }
    }


    /** 그 자리의 차례를 쥔 열쇠다. 아무도 쥐지 않았으면 비어 있다. */
    Optional<String> holder(BrowserSeat seat) {
        return lines(seat.userId(), Optional.<String>empty(), seats -> seats.line(seat.no()).filter(line -> line.holder != null).map(line -> line.holder.key));
    }


    /** 지금 청하면 설 줄의 자리를 다른 일이 쥐었는가. 그 열쇠가 쥐었거나 빈 자리가 있으면 거짓이다. 줄에 세우지 않는다. */
    public boolean heldByOther(Long userId, String key) {
        Optional<HumanCharge> read = charge.known(userId);
        return lines(userId, false, seats -> {
            BrowserTurnLine line = seats.place(key, null, false, humanLines(userId, read));
            return line.holder != null && !line.holds(key);
        });
    }


    /** 앞 화면에서 준비한 일을 다시 시작해야 하면 이어 갈 실행에 그 까닭을 알려준다. */
    public Optional<String> resumeNote(BrowserKey browserKey, Instant observedAt) {
        Long userId = browserKey.userId();
        BrowserSeat first = new BrowserSeat(userId, BrowserSeatLines.FIRST_SEAT);
        return screens.resumeNote(userId, lines(userId, Optional.of(first), seats -> seats.seatOf(browserKey.work()).map(no -> new BrowserSeat(userId, no))), observedAt);
    }


    /** 그 일이 쓰는 자리다. 자리를 받지 않은 일이면 첫 자리다. */
    @Override
    public BrowserSeat seat(BrowserKey browserKey) {
        return new BrowserSeat(browserKey.userId(), lines(browserKey.userId(), BrowserSeatLines.FIRST_SEAT, seats -> seats.of(browserKey.work()).seatNo));
    }


    /** 자리가 여럿인데 그 일의 자리를 모르는가. 다른 일이 그 자리를 받았거나, 서버가 다시 뜨기 전에 자리를 물려준 일이다. */
    public boolean lostSeat(BrowserKey browserKey) {
        return lines(browserKey.userId(), false, seats -> seats.seatOf(browserKey.work()).isEmpty());
    }


    /** 그 열쇠가 차례를 쥐었는가. 쥔 것으로 적지 않는다. */
    public boolean usable(Long userId, String key) {
        return read(userId, key, false, line -> line.holds(key));
    }


    /** 그 열쇠가 차례를 쥐었거나 줄에 섰거나 맡아 둔 자리에 있는가. */
    public boolean known(Long userId, String key) {
        return read(userId, key, false, line -> line.holds(key) || line.waiting.contains(key) || line.reserved.containsKey(key)
            || line.approvals.contains(key));
    }


    /** 그 열쇠가 막힌 뒤 브라우저 호출이 통과한 적이 없는가. 하위 작업을 브라우저 대기로 옮길지와 이어 갈 글을 정한다. */
    public boolean blocked(Long userId, String key) {
        return read(userId, key, false, line -> line.blocked.contains(key));
    }


    /** 막혔다는 표시를 지우고 막혔었는지 답한다. 브라우저 대기에서 이어 가는 실행이 시작할 때 부른다. */
    public boolean takeBlocked(Long userId, String key) {
        return read(userId, key, false, line -> line.blocked.remove(key));
    }


    /** 앞에 선 수다. 차례를 쥐었거나 맡아 둔 자리면 0, 줄에 없으면 비어 있다. */
    public Optional<Integer> ahead(Long userId, String key) {
        return read(userId, key, Optional.empty(), line -> {
            if (line.holds(key) || line.reserved.containsKey(key)) {
                return Optional.of(0);
            }
            int before = line.holder == null ? 0 : 1;
            int index = new ArrayList<>(line.approvals).indexOf(key);
            if (index >= 0) {
                return Optional.of(index + before);
            }
            index = new ArrayList<>(line.waiting).indexOf(key);
            return index < 0 ? Optional.empty() : Optional.of(index + before + line.approvals.size());
        });
    }


    /** 그 열쇠의 자리가 사람 차지 동안인가. 읽지 못하면 참이다. 같은 패키지의 줄 도우미가 줄을 손대기 전에 본다. */
    boolean humanNow(Long userId, String key) {
        Optional<HumanCharge> read = charge.known(userId);
        BrowserTurnLine line = lines(userId, null, seats -> seats.of(key));
        return BrowserTurnRefresh.humanHolds(line == null ? read : seatCharge(line, read));
    }


    /** 그 줄의 자리가 사람 차지 동안인가. 읽지 못하면 참이다. */
    boolean humanNow(Long userId, BrowserTurnLine line) {
        return BrowserTurnRefresh.humanHolds(seatCharge(line, charge.known(userId)));
    }


    /** 그 일이 그 자리를 쓰는가. 카드가 어느 자리를 붙잡는지 정할 때 묻는다. */
    boolean usesSeat(Long userId, String key, int seatNo) {
        return lines(userId, seatNo == BrowserSeatLines.FIRST_SEAT, seats -> seats.usesSeat(key, seatNo));
    }


    /** 그 일의 자리에서 본 사람 차지다. */
    HumanCharge seatCharge(Long userId, String key, HumanCharge read) {
        return lines(userId, read, seats -> read.seat(seats.of(key).seatNo));
    }


    private static Optional<HumanCharge> seatCharge(BrowserTurnLine line, Optional<HumanCharge> read) {
        return read.map(charge -> charge.seat(line.seatNo));
    }


    /** 같은 패키지의 줄 도우미가 그 열쇠의 줄을 잠그고 손댄다. 그 뒤 사람 차지가 아니면 다음에 차례를 주고 사건을 낸다. */
    <T> T change(Long userId, String key, Function<BrowserTurnLine, T> work) {
        return change(userId, seats -> seats.of(key), work);
    }


    /** {@link #change(Long, String, Function)} 와 같되 손댈 줄을 잠금 안에서 고른다. */
    <T> T change(Long userId, Function<BrowserSeatLines, BrowserTurnLine> pick, Function<BrowserTurnLine, T> work) {
        Optional<HumanCharge> read = charge.known(userId);
        BrowserSeatLines seats = lines(userId);
        T result;
        Optional<String> granted = Optional.empty();
        synchronized (seats) {
            BrowserTurnLine line = pick.apply(seats);
            result = work.apply(line);
            if (!BrowserTurnRefresh.humanHolds(seatCharge(line, BrowserTurnRefresh.current(read, charge.lastKnown(userId))))) {
                granted = line.promote(clock.instant());
            }
            line.wake();
        }
        flush(userId, granted);
        return result;
    }


    BrowserTurnAnswer countHeld(BrowserTurnLine line, String key, BrowserTurnAnswer answer) {
        return line.countHeld(key, answer, clock.instant(), properties.current().heldGiveUpAfter());
    }


    Optional<String> approvalOrigin(Long userId, String key) {
        return holders.approvalOrigin(userId, key);
    }


    void humanInput(BrowserSeat seat) {
        BrowserSeatLines seats = lines(seat.userId());
        synchronized (seats) {
            seats.line(seat.no()).ifPresent(line -> line.lastHumanInput = clock.instant());
        }
    }


    /** 사람이 그 자리의 원격 화면에 마지막으로 입력한 시각이다. 없으면 빈 값이다. */
    Optional<Instant> lastHumanInput(BrowserSeat seat) {
        return lines(seat.userId(), Optional.<Instant>empty(), seats -> seats.line(seat.no()).map(line -> line.lastHumanInput));
    }


    Instant now() {
        return clock.instant();
    }


    /** 같은 패키지의 줄 도우미가 그 열쇠의 줄을 잠그고 읽는다. 줄이 없으면 {@code absent} 다. */
    <T> T read(Long userId, String key, T absent, Function<BrowserTurnLine, T> reader) {
        return lines(userId, absent, seats -> reader.apply(seats.of(key)));
    }


    /** 그 사용자의 줄을 모두 잠그고 읽는다. 줄이 없으면 {@code absent} 다. */
    <T> T lines(Long userId, T absent, Function<BrowserSeatLines, T> reader) {
        BrowserSeatLines seats = lines.get(userId);
        if (seats == null) {
            return absent;
        }
        synchronized (seats) {
            return reader.apply(seats);
        }
    }


    /** 서버가 다시 뜨기 전에 자리를 받은 일을 되살린다. 웹 요청을 받기 전에 돌아, 열린 카드가 다른 일의 브라우저로 이어지지 않는다. */
    @Override
    public void afterSingletonsInstantiated() {
        allocator.lastReceived().forEach((seat, work) -> {
            BrowserSeatLines seats = lines(seat.userId());
            synchronized (seats) {
                seats.open(seat.no()).restore(work);
            }
        });
    }


    /** 그 사용자에게 연 자리의 수다. */
    int seatCount(Long userId) {
        return lines(userId, 1, BrowserSeatLines::count);
    }


    /** 자리마다 사람이 쥐었는지 답한다. 줄을 잠근 채 부른다. 읽지 못했으면 사람이 쥔 것으로 본다. */
    Predicate<BrowserTurnLine> humanLines(Long userId, Optional<HumanCharge> read) {
        Optional<HumanCharge> current = BrowserTurnRefresh.current(read, charge.lastKnown(userId));
        return line -> BrowserTurnRefresh.humanHolds(seatCharge(line, current));
    }


    /**
     * 새 일이 기다리는데 빈 자리가 없으면 배정기에 물어 자리를 하나 더 열고 가장 오래 기다린 일에 준다. 배정기가 DB 를 읽으므로 줄을 잠그지 않고 묻는다. 둘이 함께 물어 같은
     * 번호를 받아도 줄은 하나만 생긴다.
     *
     * @return 자리를 열었으면 참
     */
    private boolean widen(Long userId) {
        Optional<HumanCharge> read = charge.known(userId);
        Optional<Integer> next;
        try {
            next = lines(userId, Optional.<Set<Integer>>empty(), seats -> seats.crowded(humanLines(userId, read)))
                .flatMap(opened -> allocator.next(userId, opened));
        } catch (RuntimeException ex) {
            log.warn("browser seat count failed userId={} kind={}", userId, ex.getClass().getSimpleName());
            return false;
        }
        next.ifPresent(seatNo -> {
            open(userId, seatNo);
            // 자리가 하나일 때 읽은 판정은 모든 자리의 것으로 읽힌다. 사람이 쥔 첫 자리 때문에 새 자리까지 막지 않게 다시 읽는다
            charge.refresh(userId);
            change(userId, seats -> seats.open(seatNo), line -> null);
        });
        return next.isPresent();
    }


    private static Instant earlier(Instant one, Instant other) {
        return one == null || other != null && other.isBefore(one) ? other : one;
    }


    /** 배정기가 그 사용자에게 준 자리의 줄을 연다. 첫 자리는 처음부터 열려 있다. */
    void open(Long userId, int seatNo) {
        BrowserSeatLines seats = lines(userId);
        synchronized (seats) {
            seats.open(seatNo);
        }
    }


    /** 막힌 채 서버가 다시 떴거나 줄에서 빠진 브라우저 대기 하위 작업을 줄 끝에 다시 세운다. 이미 쥐었거나 섰으면 그대로다. 멈춘 순서로 부른다. */
    public void enqueueBlocked(Long userId, String key) {
        Optional<HumanCharge> read = charge.known(userId);
        change(userId, seats -> seats.place(key, null, true, humanLines(userId, read)), line -> {
            line.touch(key);
            line.parking.add(key);
            line.blocked.add(key);
            if (!line.holds(key) && !line.reserved.containsKey(key)) {
                line.waiting.add(key);
            }
            return null;
        });
    }


    /**
     * 차례를 받은 일이 브라우저를 켤 자리가 없다는 답을 받았다. 처음 줄에 선 때를 지킨 채 자기 줄의 맨 앞으로 돌려보낸다. 서버가 그 브라우저를 켜면 차례를 준다.
     *
     * @return 줄로 돌아간 답. 그 일이 차례를 쥐고 있지 않았으면 비어 있다
     */
    public Optional<BrowserTurnAnswer> awaitRoom(BrowserKey browserKey) {
        boolean returned = change(browserKey.userId(), browserKey.work(), line -> line.awaitRoom(browserKey.work(), clock.instant()));
        return returned ? Optional.of(BrowserTurnAnswer.refused(BrowserTurnReason.FULL, 0)) : Optional.empty();
    }


    /** 모든 사용자의 줄에서 켤 자리를 가장 오래 기다린 일이다. */
    public Optional<BrowserRoomWait> oldestRoomWait() {
        return List.copyOf(lines.keySet()).stream()
            .flatMap(userId -> lines(userId, List.<BrowserRoomWait>of(), seats -> seats.all().stream().flatMap(line -> line.roomWait().stream())
                .map(wait -> new BrowserRoomWait(new BrowserKey(userId, wait.getKey()), wait.getValue())).toList()).stream())
            .min(Comparator.comparing(BrowserRoomWait::since));
    }


    /** 켤 자리를 기다리던 일에 차례를 준다. 브라우저를 켰거나, 자리가 아닌 까닭으로 켜지 못했을 때 부른다. */
    public void roomFound(BrowserKey browserKey) {
        change(browserKey.userId(), browserKey.work(), line -> {
            line.roomFound(browserKey.work());
            return null;
        });
    }


    /** 브라우저 대기 하위 작업을 줄에 남긴다. 줄에 없으면(서버가 다시 떴다) 다시 세우고, 브라우저 대기가 된 때부터 {@code give-up-after} 가 지났으면 포기한다 (browser-lock 스펙 REQ10, 설계 DECISION14). 포기한 열쇠는 다시 세우지 않는다. */
    public void keepBlocked(Long userId, String key, Instant blockedAt) {
        // 켤 자리가 없어 줄로 돌아간 일은 대기가 새로 시작돼도 처음 줄에 선 때부터 센다
        Instant from = read(userId, key, blockedAt, line -> earlier(blockedAt, line.since.get(key)));
        if (from != null && !from.plus(properties.current().giveUpAfter()).isAfter(clock.instant())) {
            change(userId, key, line -> {
                line.giveUp(key, clock.instant());
                return null;
            });
            return;
        }
        if (!known(userId, key) && !read(userId, key, false, line -> line.gaveUp.contains(key))) {
            enqueueBlocked(userId, key);
        }
    }


    /**
     * 앞 열쇠의 자리를 새 열쇠가 물려받는다. 로그인을 마치고 같은 답을 이어 가는 turn 이 카드를 띄운 turn 의 자리를 잇게 한다. 쥔 쪽, 기다리는 줄, 맡아 둔
     * 자리 어디에 있든 그 자리를 그대로 받는다. 앞 열쇠가 줄에 없으면 자리를 바꾸지 않는다. 카드 뒤에 이어 가는 답은 앞 일과 같은 열쇠를 쓰므로 두 열쇠가 같을 수 있다.
     * 그때도 붙잡은 표와 앞 실행이 기다리거나 포기한 기억을 지운다.
     */
    public void handOver(Long userId, String from, String to) {
        BrowserSeatLines seats = lines.get(userId);
        if (seats == null) {
            return;
        }
        synchronized (seats) {
            BrowserTurnLine line = seats.of(from);
            line.touch(from);
            line.touch(to);
            if (line.replace(from, to, clock.instant())) {
                seats.leaveOthers(to, line);
                line.wake();
            }
        }
        flush(userId, Optional.empty());
    }


    /**
     * 카드를 닫기 전에 그 일의 자리를 이어 가기를 기다리는 자리로 표시하고 붙잡은 표를 준다. 표시한 자리는 카드가 닫혀도 {@link #refresh} 가 빼지 않는다. 이어 가는 turn 이
     * {@link #handOver} 나 같은 대화로 받으면 풀리고, 여러 길이 함께 붙잡았으면 모두 {@link #release} 로 놓아야 풀린다. 처리가 죽어도 {@code resume-hold} 가 지나면
     * 풀린다. 그 일이 아직 도는 동안은 이 시간을 세지 않고, 그 일이 브라우저를 다시 받아도 표는 남는다(설계의 「카드를 닫기 전의 표시」).
     *
     * @return 붙잡은 표. 그 열쇠가 줄에 없으면 비었다
     */
    public Optional<BrowserTurnHold> hold(Long userId, String key) {
        return hold(userId, key, BrowserTurnHold.Kind.RESUMING);
    }


    /**
     * {@link #hold} 와 같이 붙잡되, 그 열쇠가 브라우저를 다시 받으면 저절로 풀린다. 하위 작업과 카드 글로 이어 가는 답처럼 {@link #handOver} 를 거치지 않고 표를 놓아 줄 쪽도
     * 없을 때 쓴다. 남겨 두면 일이 끝난 뒤에도 다음 일이 {@code resume-hold} 만큼 기다린다.
     */
    public Optional<BrowserTurnHold> holdUntilUsed(Long userId, String key) {
        return hold(userId, key, BrowserTurnHold.Kind.UNTIL_USED);
    }


    /**
     * 같은 대화의 도는 답이 끝난 뒤 이어 갈 자리를 붙잡는다. 답이 {@code resume-hold} 보다 길어도 풀리지 않으므로 답이 끝나면 꼭 {@link #release} 로 놓는다. 그 답이 자리를
     * 받아 쓰면 끝날 때 돌려받는다.
     */
    public Optional<BrowserTurnHold> holdDeferred(Long userId, String key) {
        return hold(userId, key, BrowserTurnHold.Kind.DEFERRED);
    }


    private Optional<BrowserTurnHold> hold(Long userId, String key, BrowserTurnHold.Kind kind) {
        BrowserSeatLines seats = lines(userId);
        synchronized (seats) {
            BrowserTurnLine line = seats.of(key);
            return line.passing || !line.inLine(key) ? Optional.empty() : Optional.of(line.holdForResume(key, kind, clock.instant()));
        }
    }


    /** {@link #hold} 로 받은 자기 표만 놓는다. 다른 쪽이 붙잡은 표는 남고, 표시가 이미 풀렸으면 아무것도 하지 않는다. */
    public void release(Long userId, BrowserTurnHold hold) {
        read(userId, hold.key(), null, line -> {
            line.releaseResume(hold);
            return null;
        });
    }


    /**
     * 그 사용자의 줄을 다시 본다. 사람 차지와 열쇠의 상태를 읽고, 끝난 것을 빼고, 사람 차지가 끝났으면 맡아 둔 자리부터 차례를 준다. turn 이 닫히거나 하위
     * 작업이 멈춘 뒤, 주인이 바뀐 뒤와 주기마다 부른다. 상태를 묻는 동안은 줄을 잠그지 않는다. 그 사이 사람 차지가 끝나 다른 훑기가 차례를 줬으면 옛 사람 차지로
     * 그 차례를 거두지 않도록, 읽은 것을 버리고 처음부터 다시 읽는다.
     */
    public void refresh(Long userId) {
        lines(userId, List.<BrowserTurnLine>of(), BrowserSeatLines::all).forEach(line -> refresh(userId, line));
        while (widen(userId)) {
            log.debug("browser seat opened userId={}", userId);
        }
    }


    private void refresh(Long userId, BrowserTurnLine line) {
        for (int round = 0; round < MAX_REFRESHES; round++) {
            if (refreshOnce(userId, line)) {
                return;
            }
        }
        log.info("browser turn refresh left to next sweep userId={}", userId);
    }


    /** 줄을 한 번 다시 본다. 읽는 사이 사람 차지가 끝나 읽은 것이 옛 판정이면 거짓이고, 그 판정으로는 줄을 바꾸지 않는다. */
    private boolean refreshOnce(Long userId, BrowserTurnLine line) {
        BrowserSeat seat = new BrowserSeat(userId, line.seatNo);
        Optional<HumanCharge> human = seatCharge(line, readCharge(userId));
        if (human.isEmpty()) {
            return true;
        }
        Set<String> keys;
        long since;
        synchronized (line.seats) {
            since = line.changes;
            keys = line.keysToRefresh();
        }
        Map<String, HolderState> states = new HashMap<>();
        HumanCharge known = human.orElseThrow();
        keys.forEach(key -> states.put(key, stateOf(userId, key, known)));
        var handoff = known.human() ? holders.handoffSeat(userId, known) : Optional.<BrowserTurnHolders.HandoffSeat>empty();
        boolean remoteOpen = screens.remoteOpen(seat);
        String expired;
        Optional<String> granted = Optional.empty();
        boolean cleanup;
        boolean enforceLimit;
        boolean outdated = false;
        synchronized (line.seats) {
            if (BrowserTurnRefresh.outdated(human, seatCharge(line, charge.lastKnown(userId)))) {
                return false;
            }
            var result = BrowserTurnRefresh.apply(line, states, since, clock.instant(), properties.current(), BrowserTurnRefresh.latest(human, seatCharge(line, charge.lastKnown(userId))),
                handoff, remoteOpen, keys);
            granted = result.granted();
            cleanup = result.cleanup();
            expired = result.expired();
            enforceLimit = line.holder != null && line.holder.used && line.reserved.isEmpty() && !line.passing;
        }
        if (enforceLimit) {
            screens.enforceLimit(seat);
        }
        while (cleanup) {
            boolean passed = false;
            boolean completed = false;
            try {
                if (expired != null) {
                    passed = screens.passHeld(seat, clock.instant());
                }
                if (expired == null || passed) {
                    screens.trim(seat, true);
                }
                completed = true;
            } catch (RuntimeException ex) {
                // 던지면 아래에서 준 차례의 사건이 사라져 받은 일이 시작하지 않는다. 남은 창은 다음 차례가 시작할 때 다시 상한에 맞춘다
                log.warn("browser turn cleanup failed userId={} kind={}", userId, ex.getClass().getSimpleName());
            } finally {
                Optional<HumanCharge> current = seatCharge(line, readCharge(userId));
                synchronized (line.seats) {
                    if (passed) {
                        line.reserved.remove(expired);
                        line.reservedSince.remove(expired);
                        line.resuming.remove(expired);
                        line.forget(expired);
                    }
                    outdated = BrowserTurnRefresh.outdated(current, seatCharge(line, charge.lastKnown(userId)));
                    boolean available = !BrowserTurnRefresh.humanHolds(current);
                    cleanup = completed && available && line.cleanupPending && line.reserved.isEmpty() && line.holder == null;
                    line.passing = cleanup;
                    if (cleanup) {
                        line.cleanupPending = false;
                        expired = null;
                    } else if (available) {
                        granted = line.promote(clock.instant());
                    }
                    line.wake();
                }
            }
        }
        flush(userId, granted);
        return !outdated;
    }


    /** 주기마다 모든 사용자의 줄을 다시 본다. 한 사용자가 실패해도 다른 사용자는 본다. */
    @Scheduled(fixedDelayString = "${assistant.browser-turn.sweep-delay:15s}", initialDelayString = "${assistant.browser-turn.sweep-delay:15s}")
    public void sweep() {
        for (Long userId : List.copyOf(lines.keySet())) {
            try {
                refresh(userId);
            } catch (RuntimeException ex) {
                log.warn("browser turn refresh failed userId={} kind={}", userId, ex.getClass().getSimpleName());
            }
        }
    }


    /** 브라우저 끄기, 넘기기 카드의 열고 닫힘 뒤에 줄을 다시 본다. 사람 차지가 끝났으면 맡아 둔 자리부터 차례를 준다. */
    @EventListener
    public void onOwnerChanged(BrowserOwnerChanged event) {
        if (lines.containsKey(event.userId())) {
            refresh(event.userId());
        }
    }


    private static long signals(BrowserSeatLines seats) {
        synchronized (seats) {
            return seats.signals;
        }
    }


    /** 기다리는 열쇠의 차례를 다시 확인한다. */
    private BrowserTurnAnswer peekWaiting(Long userId, BrowserSeatLines seats, String key, Long conversationId) {
        Optional<HumanCharge> read = charge.known(userId);
        Optional<String> granted = Optional.empty();
        BrowserTurnAnswer answer;
        synchronized (seats) {
            BrowserTurnLine line = seats.place(key, conversationId, false, humanLines(userId, read));
            Optional<HumanCharge> human = seatCharge(line, BrowserTurnRefresh.current(read, charge.lastKnown(userId)));
            line.touch(key);
            line.remember(key, conversationId);
            if (BrowserTurnRefresh.humanHolds(human)) {
                BrowserTurnRefresh.holdForHuman(line, human);
                answer = line.whileHuman(key, clock.instant());
            } else {
                granted = line.promote(clock.instant());
                answer = line.peek(key, conversationId, clock.instant());
                if (answer.granted()) {
                    line.clearOnGrant(key);
                }
            }
            answer = countHeld(line, key, answer);
            wakeOther(line, granted, answer);
        }
        flush(userId, granted);
        return answer;
    }


    /** 청하거나 기다리는 쪽의 확인이 줄 앞의 다른 일에 차례를 줬으면 그 일이 기다리는 중일 수 있어 깨운다. 차례가 넘어가지 않았거나 스스로 받았으면 깨우지 않는다. */
    private static void wakeOther(BrowserTurnLine line, Optional<String> granted, BrowserTurnAnswer answer) {
        if (granted.isPresent() && !answer.granted()) {
            line.wake();
        }
    }


    /** 훑기가 쓰는 지금 사람 차지다. 읽지 못하면 비어 있다. */
    private Optional<HumanCharge> readCharge(Long userId) {
        try {
            return Optional.of(charge.read(userId));
        } catch (RuntimeException ex) {
            log.warn("browser turn human charge read failed userId={} kind={}", userId, ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    private HolderState stateOf(Long userId, String key, HumanCharge human) {
        try {
            return holders.state(userId, key, human);
        } catch (RuntimeException ex) {
            log.warn("browser turn holder state failed userId={} kind={}", userId, ex.getClass().getSimpleName());
            return HolderState.ACTIVE;
        }
    }


    /** 잠금 밖에서 차례를 받은 사건을 낸다. */
    private void flush(Long userId, Optional<String> granted) {
        granted.ifPresent(next -> {
            try {
                events.publishEvent(new BrowserTurnGranted(userId, next));
            } catch (RuntimeException ex) {
                log.warn("browser turn event failed userId={} kind={}", userId, ex.getClass().getSimpleName());
            }
        });
    }


    /**
     * 그 사용자의 줄들이다. 비어도 맵에서 지우지 않는다. 지우면 줄을 받아 잠그기 전의 실행과 새 줄을 받은 실행이 서로 다른 줄에서 함께 차례를 쥔다. 줄은 받은
     * 자리만큼이라 메모리가 늘지 않는다.
     */
    private BrowserSeatLines lines(Long userId) {
        return lines.computeIfAbsent(userId, id -> new BrowserSeatLines(allocator::limit));
    }
}
