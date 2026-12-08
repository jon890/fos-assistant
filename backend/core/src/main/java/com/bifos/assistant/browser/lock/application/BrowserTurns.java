package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnGranted;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.lock.application.BrowserTurnLine.BrowserTurnHolder;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.lock.application.dto.BrowserWorkEnded;
import com.bifos.assistant.browser.lock.application.dto.BrowserWorkHandedOver;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.shared.config.LiveProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 사용자마다 브라우저를 한 건씩 쓰게 하는 차례 줄이다(docs/features/browser/browser-lock/design.md 의 「차례 줄의 바뀜」, ADR-20261208 /
 * browser-owner). 사용자마다 브라우저가 하나라 모든 실행이 같은 줄에 선다.
 *
 * <p>차례를 쥔 쪽 하나, 맡아 둔 자리, 기다리는 줄을 JVM 메모리에 둔다. 열쇠는 뜻을 모르는 글이다. 놓으면 맡아 둔 자리, 기다리는 줄 순서로 차례를 넘기고
 * {@link BrowserTurnGranted} 를 낸다. 열쇠의 일이 끝났는지는 {@link BrowserTurnHolders} 에 묻는다. 서버가 다시 뜨면 줄이 사라지고, 하위 작업 쪽은
 * {@code orchestration} 이 브라우저 대기 줄로 다시 세운다.
 *
 * <p>사람 차지 동안은 차례를 주지 않는다. 쥔 쪽은 맡아 둔 자리로 옮기고(가져오기면 {@code TAKEN}, 넘기기 카드면 {@code HANDED}), 청한 다른 일은
 * {@code HUMAN} 으로 줄에 선다. 사람 차지를 읽지 못하면 사람 차지로 본다. 잠금 순서는 사용자 잠금이 먼저이고 이 줄의 잠금은 그 안에서만 잡는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserTurns {

    private final BrowserHumanCharge charge;
    private final BrowserTurnHolders holders;
    private final ApplicationEventPublisher events;
    private final LiveProperties<BrowserTurnProperties> properties;
    private final Clock clock;
    private final Map<Long, BrowserTurnLine> lines = new ConcurrentHashMap<>();


    /**
     * 브라우저를 쓰기 직전에 차례를 청한다. 차례이면 쓴 것으로 적고, 아니면 줄에 세운다. 도구 판정의 제한 시간 안에 답하도록 메모리만 본다.
     *
     * @param conversationId 그 일의 대화. 맡아 둔 자리를 같은 대화의 새 turn 이 받는다. 없으면 {@code null}
     * @param parks 차례가 아니면 실행을 멈췄다가 차례가 오면 다시 실행하는 쪽(하위 작업)인가. 그렇다면 막혔다고 적는다
     */
    public BrowserTurnAnswer request(Long userId, String key, Long conversationId, boolean parks) {
        Optional<HumanCharge> human = charge.known(userId);
        BrowserTurnLine line = line(userId);
        Optional<String> granted;
        BrowserTurnAnswer answer;
        synchronized (line) {
            line.touch(key);
            line.remember(key, conversationId);
            if (parks) {
                line.parking.add(key);
            }
            granted = Optional.empty();
            if (humanHolds(human)) {
                line.reserveHolder(reasonOf(human));
                answer = line.whileHuman(key, clock.instant());
            } else {
                granted = line.promote(clock.instant());
                answer = line.peek(key, conversationId, clock.instant());
            }
            if (answer.granted()) {
                line.holder.used = true;
                line.blocked.remove(key);
                line.resuming.remove(key);
            } else if (parks && (answer.reason() == BrowserTurnReason.OTHER || answer.reason() == BrowserTurnReason.HUMAN)) {
                line.blocked.add(key);
            }
        }
        flush(userId, line, granted);
        return answer;
    }


    /**
     * 차례가 오거나 {@code max} 가 지날 때까지 기다린다. 쓴 것으로 적지 않으므로 받은 차례는 다음 브라우저 호출이 쓴다. 맡아 둔 열쇠면 바로 그 까닭을 답한다.
     * 기다린 시간은 벽시계가 아니라 흐른 시간으로 센다. 시계를 멈춘 테스트에서도 상한에 끝난다.
     */
    public BrowserTurnAnswer await(Long userId, String key, Long conversationId, Duration max) {
        long deadline = System.nanoTime() + max.toNanos();
        BrowserTurnLine line = line(userId);
        BrowserTurnAnswer answer = peekWaiting(userId, line, key, conversationId);
        while (!answer.granted() && answer.reason() != BrowserTurnReason.TAKEN && answer.reason() != BrowserTurnReason.HANDED) {
            long left = (deadline - System.nanoTime()) / 1_000_000;
            if (left <= 0) {
                return answer;
            }
            synchronized (line) {
                try {
                    line.wait(left);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return answer;
                }
            }
            answer = peekWaiting(userId, line, key, conversationId);
        }
        return answer;
    }


    /** 차례를 쥔 열쇠다. 받을 열쇠를 기다리는 맡아 둔 자리도 쥔 쪽이다. 아무도 쥐지 않았으면 비어 있다. 주인 판정이 원격 입력마다 읽는다. */
    public Optional<String> holder(Long userId) {
        BrowserTurnLine line = line(userId);
        synchronized (line) {
            return Optional.ofNullable(line.holder).map(held -> held.key);
        }
    }


    /** 그 열쇠가 차례를 쥐었는가. 쥔 것으로 적지 않는다. */
    public boolean usable(Long userId, String key) {
        return read(userId, false, line -> line.holds(key));
    }


    /** 그 열쇠가 차례를 쥐었거나 줄에 섰거나 맡아 둔 자리에 있는가. */
    public boolean known(Long userId, String key) {
        return read(userId, false, line -> line.holds(key) || line.waiting.contains(key) || line.reserved.containsKey(key)
            || line.approvals.contains(key));
    }


    /** 그 열쇠가 막힌 뒤 브라우저 호출이 통과한 적이 없는가. 하위 작업을 브라우저 대기로 옮길지와 이어 갈 글을 정한다. */
    public boolean blocked(Long userId, String key) {
        return read(userId, false, line -> line.blocked.contains(key));
    }


    /** 막혔다는 표시를 지우고 막혔었는지 답한다. 브라우저 대기에서 이어 가는 실행이 시작할 때 부른다. */
    public boolean takeBlocked(Long userId, String key) {
        return read(userId, false, line -> line.blocked.remove(key));
    }


    /** 앞에 선 수다. 차례를 쥐었거나 맡아 둔 자리면 0, 줄에 없으면 비어 있다. */
    public Optional<Integer> ahead(Long userId, String key) {
        return read(userId, Optional.empty(), line -> {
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


    /** 사람 차지 동안인가. 읽지 못하면 참이다. 같은 패키지의 줄 도우미가 줄을 손대기 전에 본다. */
    boolean humanNow(Long userId) {
        return humanHolds(charge.known(userId));
    }


    /** 같은 패키지의 줄 도우미가 줄을 잠그고 손댄다. 그 뒤 사람 차지가 아니면 다음에 차례를 주고 사건을 낸다. */
    <T> T change(Long userId, Function<BrowserTurnLine, T> work) {
        boolean human = humanNow(userId);
        BrowserTurnLine line = line(userId);
        T result;
        Optional<String> granted = Optional.empty();
        synchronized (line) {
            result = work.apply(line);
            if (!human) {
                granted = line.promote(clock.instant());
            }
            line.notifyAll();
        }
        flush(userId, line, granted);
        return result;
    }


    Instant now() {
        return clock.instant();
    }


    /** 같은 패키지의 줄 도우미가 줄을 잠그고 읽는다. 줄이 없으면 {@code absent} 다. */
    <T> T read(Long userId, T absent, Function<BrowserTurnLine, T> reader) {
        BrowserTurnLine line = lines.get(userId);
        if (line == null) {
            return absent;
        }
        synchronized (line) {
            return reader.apply(line);
        }
    }


    /** 막힌 채 서버가 다시 떴거나 줄에서 빠진 브라우저 대기 하위 작업을 줄 끝에 다시 세운다. 이미 쥐었거나 섰으면 그대로다. 멈춘 순서로 부른다. */
    public void enqueueBlocked(Long userId, String key) {
        BrowserTurnLine line = line(userId);
        Optional<String> granted = Optional.empty();
        synchronized (line) {
            line.touch(key);
            line.parking.add(key);
            line.blocked.add(key);
            if (!line.holds(key) && !line.reserved.containsKey(key)) {
                line.waiting.add(key);
            }
            if (!humanHolds(charge.known(userId))) {
                granted = line.promote(clock.instant());
            }
            line.notifyAll();
        }
        flush(userId, line, granted);
    }


    /**
     * 브라우저 대기 하위 작업을 줄에 남긴다. 줄에 없으면(서버가 다시 떴다) 다시 세우고, 브라우저 대기가 된 때부터 {@code give-up-after} 가 지났으면 포기한다
     * (browser-lock 스펙 REQ10, 설계 DECISION14). 포기한 열쇠는 다시 세우지 않는다.
     */
    public void keepBlocked(Long userId, String key, Instant blockedAt) {
        if (blockedAt != null && !blockedAt.plus(properties.current().giveUpAfter()).isAfter(clock.instant())) {
            change(userId, line -> {
                line.giveUp(key);
                return null;
            });
            return;
        }
        if (!known(userId, key) && !read(userId, false, line -> line.gaveUp.contains(key))) {
            enqueueBlocked(userId, key);
        }
    }


    /**
     * 앞 열쇠의 자리를 새 열쇠가 물려받는다. 로그인을 마치고 같은 답을 이어 가는 turn 이 카드를 띄운 turn 의 자리를 잇게 한다. 쥔 쪽, 기다리는 줄, 맡아 둔
     * 자리 어디에 있든 그 자리를 그대로 받는다. 앞 열쇠가 줄에 없으면 아무것도 하지 않는다.
     */
    public void handOver(Long userId, String from, String to) {
        BrowserTurnLine line = lines.get(userId);
        if (line == null || from.equals(to)) {
            return;
        }
        synchronized (line) {
            line.touch(from);
            line.touch(to);
            if (line.replace(from, to, clock.instant())) {
                line.notifyAll();
            }
        }
        flush(userId, line, Optional.empty());
    }


    /**
     * 카드를 닫기 전에 그 일의 자리를 "돌려주는 중" 으로 표시하거나 푼다. 표시한 자리는 카드가 닫혀도 {@link #refresh} 가 빼지 않는다. 이어 가는 turn 이
     * {@link #handOver} 나 같은 대화로 받으면 풀리고, 처리가 죽어도 {@code resume-hold} 가 지나면 풀린다(설계의 「카드를 닫기 전의 표시」).
     */
    public void holdForHandOver(Long userId, String key, boolean held) {
        BrowserTurnLine line = line(userId);
        synchronized (line) {
            if (!held) {
                line.resuming.remove(key);
            } else if (line.inLine(key)) {
                line.resuming.put(key, clock.instant());
            }
        }
    }


    /**
     * 그 사용자의 줄을 다시 본다. 사람 차지와 열쇠의 상태를 읽고, 끝난 것을 빼고, 사람 차지가 끝났으면 맡아 둔 자리부터 차례를 준다. turn 이 닫히거나 하위
     * 작업이 멈춘 뒤, 주인이 바뀐 뒤와 주기마다 부른다. 상태를 묻는 동안은 줄을 잠그지 않는다.
     */
    public void refresh(Long userId) {
        BrowserTurnLine line = lines.get(userId);
        if (line == null) {
            return;
        }
        Optional<HumanCharge> human = readCharge(userId);
        Set<String> keys = new LinkedHashSet<>();
        long since;
        synchronized (line) {
            since = line.changes;
            if (line.holder != null && !line.holder.seat) {
                keys.add(line.holder.key);
            }
            keys.addAll(line.waiting);
            keys.addAll(line.parking);
            keys.addAll(line.reserved.keySet());
            keys.addAll(line.approvals);
            keys.addAll(line.gaveUp);
        }
        Map<String, HolderState> states = new HashMap<>();
        HumanCharge known = human.orElse(HumanCharge.NOBODY);
        keys.forEach(key -> states.put(key, stateOf(userId, key, known)));
        Optional<String> granted = Optional.empty();
        synchronized (line) {
            // 묻는 동안 다시 청하거나 손댄 열쇠의 답은 그 전 상태라 버린다. 이어 가 브라우저를 쓰는 열쇠를 옛 상태로 놓지 않는다
            states.keySet().removeIf(key -> line.touched.getOrDefault(key, 0L) > since);
            Instant now = clock.instant();
            Duration resumeHold = properties.current().resumeHold();
            line.resuming.values().removeIf(at -> !at.plus(resumeHold).isAfter(now));
            states.keySet().removeIf(line.resuming::containsKey);
            line.waiting.removeIf(key -> BrowserTurnLine.leaves(states.get(key)));
            line.parking.removeIf(key -> states.get(key) == HolderState.GONE);
            line.approvals.removeIf(key -> states.get(key) == HolderState.GONE);
            line.gaveUp.removeIf(key -> states.get(key) == HolderState.GONE);
            line.blocked.removeIf(key -> states.get(key) == HolderState.GONE);
            line.reserved.keySet().removeIf(key -> states.containsKey(key) && states.get(key) != HolderState.HANDED
                && states.get(key) != HolderState.ACTIVE);
            if (line.holder != null) {
                settleHolder(line, states.get(line.holder.key), now);
            }
            if (humanHolds(human)) {
                line.reserveHolder(reasonOf(human));
            } else {
                granted = line.promote(now);
            }
            line.notifyAll();
            line.touched.keySet().removeIf(key -> line.touched.get(key) <= since && !line.inLine(key));
            states.forEach((key, state) -> {
                if (state == HolderState.GONE && !line.inLine(key)) {
                    line.ended.add(key);
                }
            });
            keys.forEach(line::forget);
        }
        flush(userId, line, granted);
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


    /** 가져오기, 돌려주기, 넘기기 카드의 열고 닫힘 뒤에 줄을 다시 본다. 사람 차지가 끝났으면 맡아 둔 자리부터 차례를 준다. */
    @EventListener
    public void onOwnerChanged(BrowserOwnerChanged event) {
        if (lines.containsKey(event.userId())) {
            refresh(event.userId());
        }
    }


    /** 줄을 잠근 채 부른다. 쥔 쪽의 상태로 놓을지, 맡아 둔 자리로 옮길지 정한다. 받을 열쇠를 기다리는 자리는 시간만 본다. */
    private void settleHolder(BrowserTurnLine line, HolderState state, Instant now) {
        BrowserTurnHolder holder = line.holder;
        BrowserTurnProperties current = properties.current();
        if (holder.seat) {
            if (!holder.grantedAt.plus(current.resumeHold()).isAfter(now)) {
                log.info("browser turn resume seat lapsed");
                line.holder = null;
                line.ended.add(holder.key);
            }
            return;
        }
        if (state == null) {
            return;
        }
        switch (state) {
            case GONE, PARKED, IDLE -> line.holder = null;
            case HANDED -> line.reserveHolder(BrowserTurnReason.HANDED);
            case ACTIVE -> {
                if (holder.used) {
                    return;
                }
                boolean parks = line.parking.contains(holder.key);
                Duration hold = parks ? current.subtaskStartHold() : current.grantHold();
                if (holder.grantedAt.plus(hold).isAfter(now)) {
                    return;
                }
                if (!parks) {
                    line.holder = null;
                } else if (!line.waiting.isEmpty()) {
                    // 받은 차례를 자리가 없어 쓰지 못한 하위 작업이다. 놓고 줄의 맨 앞 다음에 다시 선다
                    String key = holder.key;
                    line.holder = null;
                    String first = line.waiting.removeFirst();
                    line.toFront(key);
                    line.toFront(first);
                } else {
                    holder.grantedAt = now;
                }
            }
        }
    }


    /** 사람 차지 동안이 아니면 차례를 주고 그 열쇠의 답을 본다. {@link #await} 가 되풀이해 부른다. */
    private BrowserTurnAnswer peekWaiting(Long userId, BrowserTurnLine line, String key, Long conversationId) {
        Optional<HumanCharge> human = charge.known(userId);
        Optional<String> granted = Optional.empty();
        BrowserTurnAnswer answer;
        synchronized (line) {
            line.touch(key);
            line.remember(key, conversationId);
            if (humanHolds(human)) {
                line.reserveHolder(reasonOf(human));
                answer = line.whileHuman(key, clock.instant());
            } else {
                granted = line.promote(clock.instant());
                answer = line.peek(key, conversationId, clock.instant());
                if (answer.granted()) {
                    line.resuming.remove(key);
                }
            }
        }
        flush(userId, line, granted);
        return answer;
    }


    /** 사람 차지인가. 읽지 못했으면 사람 차지로 보고 차례를 주지 않는다. */
    private static boolean humanHolds(Optional<HumanCharge> human) {
        return human.map(HumanCharge::human).orElse(true);
    }


    private static BrowserTurnReason reasonOf(Optional<HumanCharge> human) {
        return human.filter(HumanCharge::taken).isPresent() ? BrowserTurnReason.TAKEN : BrowserTurnReason.HANDED;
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


    /** 잠금 밖에서 차례를 받은 사건과 줄이 모은 비서 일의 탭 사건을 낸다. */
    private void flush(Long userId, BrowserTurnLine line, Optional<String> granted) {
        List<Object> pending = new ArrayList<>();
        granted.ifPresent(next -> pending.add(new BrowserTurnGranted(userId, next)));
        synchronized (line) {
            line.handed.forEach(entry -> pending.add(new BrowserWorkHandedOver(userId, entry.getKey(), entry.getValue())));
            line.ended.forEach(key -> pending.add(new BrowserWorkEnded(userId, key)));
            line.handed.clear();
            line.ended.clear();
        }
        for (Object event : pending) {
            try {
                events.publishEvent(event);
            } catch (RuntimeException ex) {
                log.warn("browser turn event failed userId={} kind={}", userId, ex.getClass().getSimpleName());
            }
        }
    }


    /**
     * 그 사용자의 줄이다. 비어도 맵에서 지우지 않는다. 지우면 줄을 받아 잠그기 전의 실행과 새 줄을 받은 실행이 서로 다른 줄에서 함께 차례를 쥔다. 줄은 사용자마다
     * 하나라 메모리가 늘지 않는다.
     */
    private BrowserTurnLine line(Long userId) {
        return lines.computeIfAbsent(userId, id -> new BrowserTurnLine());
    }
}
