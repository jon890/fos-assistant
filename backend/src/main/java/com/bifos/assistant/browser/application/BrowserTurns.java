package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnGranted;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 사용자마다 브라우저를 한 건씩 쓰게 하는 차례 줄이다(docs/features/agent/multi-task-card/design.md 의 「브라우저 차례(PR3)」, 스펙 DECISION8,
 * DECISION22, DECISION28, DECISION36). 사용자마다 브라우저가 하나라 모든 실행이 같은 줄에 선다.
 *
 * <p>차례를 쥔 쪽 하나와 기다리는 줄 하나를 JVM 메모리에 둔다. 쥔 쪽과 기다리는 쪽은 뜻을 모르는 열쇠 글이다. 놓으면 줄의 맨 앞에 차례를 넘기고
 * {@link BrowserTurnGranted} 를 낸다. 열쇠의 일이 끝났는지는 {@link BrowserTurnHolders} 에 묻는다. 서버가 다시 뜨면 줄이 사라지고, 하위 작업 쪽은
 * {@code orchestration} 이 브라우저 대기 줄로 다시 세운다.
 *
 * <p>로그인을 기다리는 쪽은 {@link BrowserTurnProperties#loginHold()} 동안 차례를 쥔다. 로그인 탭과 잠금({@link BrowserLoginHold})은 따로 10분까지
 * 남으므로, 그 잠금이 남은 동안은 차례를 받은 쪽도 쓰지 못한 것으로 답하고 풀리면 다시 알린다. 사람의 원격 화면은 이 줄 밖이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserTurns {

    private final BrowserLoginHold loginHold;
    private final BrowserTurnHolders holders;
    private final ApplicationEventPublisher events;
    private final LiveProperties<BrowserTurnProperties> properties;
    private final Clock clock;
    private final Map<Long, Line> lines = new ConcurrentHashMap<>();


    @PostConstruct
    void listenToLoginRelease() {
        loginHold.onReleased(this::afterLoginReleased);
    }


    /**
     * 브라우저를 쓰기 직전에 차례를 청한다. 차례이면 쓴 것으로 적고, 아니면 줄 끝에 세운다. 도구 판정의 제한 시간 안에 답하도록 메모리만 본다.
     *
     * @param parks 차례가 아니면 실행을 멈췄다가 차례가 오면 다시 실행하는 쪽(하위 작업)인가. 그렇다면 막혔다고 적고, 받은 차례를 쓰지 못한 때의 시간을
     * 로그인 시간으로 센다
     */
    public BrowserTurnAnswer request(Long userId, String key, boolean parks) {
        Line line = line(userId);
        Optional<String> granted;
        BrowserTurnAnswer answer;
        synchronized (line) {
            touch(line, key);
            if (parks) {
                line.parking.add(key);
            }
            granted = promote(line);
            answer = peek(userId, line, key);
            if (answer.granted()) {
                line.holder.used = true;
                line.holder.loginSince = null;
                line.blocked.remove(key);
            } else if (parks) {
                line.blocked.add(key);
            }
        }
        granted.ifPresent(next -> publish(userId, next));
        return answer;
    }


    /**
     * 차례가 오거나 {@code max} 가 지날 때까지 기다린다. 쓴 것으로 적지 않으므로 받은 차례는 다음 브라우저 호출이 쓴다. 줄에 없으면 끝에 세운다.
     */
    public BrowserTurnAnswer await(Long userId, String key, Duration max) {
        Instant deadline = clock.instant().plus(max);
        Line line = line(userId);
        Optional<String> granted;
        BrowserTurnAnswer answer;
        synchronized (line) {
            touch(line, key);
            granted = promote(line);
            answer = peek(userId, line, key);
        }
        granted.ifPresent(next -> publish(userId, next));
        while (!answer.granted()) {
            long left = Duration.between(clock.instant(), deadline).toMillis();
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
                answer = peek(userId, line, key);
            }
        }
        return answer;
    }


    /** 그 열쇠가 차례를 쥐었고 다른 로그인 탭에 막히지 않았는가. 쥔 것으로 적지 않는다. */
    public boolean usable(Long userId, String key) {
        Line line = lines.get(userId);
        if (line == null) {
            return false;
        }
        synchronized (line) {
            return line.holder != null && line.holder.key.equals(key) && !lockedByOtherLogin(userId, line);
        }
    }


    /** 그 열쇠가 차례를 쥐었거나 줄에 섰는가. */
    public boolean known(Long userId, String key) {
        Line line = lines.get(userId);
        if (line == null) {
            return false;
        }
        synchronized (line) {
            return line.holder != null && line.holder.key.equals(key) || line.waiting.contains(key);
        }
    }


    /** 그 열쇠가 막힌 뒤 브라우저 호출이 통과한 적이 없는가. 하위 작업을 브라우저 대기로 옮길지와 이어 갈 글을 정한다. */
    public boolean blocked(Long userId, String key) {
        Line line = lines.get(userId);
        if (line == null) {
            return false;
        }
        synchronized (line) {
            return line.blocked.contains(key);
        }
    }


    /**
     * 막혔다는 표시를 지우고 막혔었는지 답한다. 브라우저 대기에서 이어 가는 실행이 시작할 때 부른다. 이어 간 실행이 브라우저를 다시 부르지 않고 끝나도 또 브라우저
     * 대기로 멈추지 않게 한다.
     */
    public boolean takeBlocked(Long userId, String key) {
        Line line = lines.get(userId);
        if (line == null) {
            return false;
        }
        synchronized (line) {
            return line.blocked.remove(key);
        }
    }


    /** 앞에 선 수다. 차례를 쥐었으면 0, 줄에 없으면 비어 있다. */
    public Optional<Integer> ahead(Long userId, String key) {
        Line line = lines.get(userId);
        if (line == null) {
            return Optional.empty();
        }
        synchronized (line) {
            if (line.holder != null && line.holder.key.equals(key)) {
                return Optional.of(0);
            }
            int index = new ArrayList<>(line.waiting).indexOf(key);
            return index < 0 ? Optional.empty() : Optional.of(index + (line.holder == null ? 0 : 1));
        }
    }


    /**
     * 막힌 채 서버가 다시 떴거나 줄에서 빠진 브라우저 대기 하위 작업을 줄 끝에 다시 세운다. 이미 쥐었거나 섰으면 그대로다. 부르는 쪽이 멈춘 순서로 부른다.
     */
    public void enqueueBlocked(Long userId, String key) {
        Line line = line(userId);
        Optional<String> granted;
        synchronized (line) {
            touch(line, key);
            line.parking.add(key);
            line.blocked.add(key);
            if (!(line.holder != null && line.holder.key.equals(key))) {
                line.waiting.add(key);
            }
            granted = promote(line);
            line.notifyAll();
        }
        granted.ifPresent(next -> publish(userId, next));
    }


    /**
     * 사람이 로그인 카드에서 요청을 보냈다. 그 열쇠가 로그인을 기다리며 차례를 쥐었으면 쥐는 시간을 다시 센다. 로그인 시간이 지나 차례를 놓았던 열쇠면 기다리는
     * 줄의 맨 앞(쥔 쪽 뒤)에 세운다. 쥔 쪽을 밀어내지 않는다(스펙 DECISION22, DECISION36).
     */
    public void loginActivity(Long userId, String key) {
        Line line = line(userId);
        Optional<String> granted = Optional.empty();
        synchronized (line) {
            touch(line, key);
            if (line.holder != null && line.holder.key.equals(key)) {
                if (line.holder.loginSince != null) {
                    line.holder.loginSince = clock.instant();
                }
            } else if (line.lapsed.remove(key)) {
                toFront(line, key);
                granted = promote(line);
                line.notifyAll();
            }
        }
        granted.ifPresent(next -> publish(userId, next));
    }


    /**
     * 앞 열쇠의 자리를 새 열쇠가 물려받는다. 로그인을 마치고 같은 답을 이어 가는 turn 이 카드를 띄운 turn 의 차례를 잇게 한다(multi-task-card 설계
     * 「비서의 먼저 로그인(PR4)」). 앞 열쇠가 차례를 쥐었으면 새 열쇠가 받은 차례처럼 쥐고, 기다리는 줄에 섰으면 그 자리에 서고, 로그인 시간이 지나 놓았던
     * 열쇠면 줄 맨 앞에 선다(스펙 DECISION36). 앞 열쇠가 줄에 없으면 아무것도 하지 않는다.
     */
    public void handOver(Long userId, String from, String to) {
        Line line = lines.get(userId);
        if (line == null || from.equals(to)) {
            return;
        }
        Optional<String> granted = Optional.empty();
        synchronized (line) {
            if (!inLine(line, from)) {
                return;
            }
            touch(line, from);
            touch(line, to);
            if (line.holder != null && line.holder.key.equals(from)) {
                line.waiting.remove(to);
                line.holder = new Holder(to, clock.instant());
            } else if (line.waiting.contains(from)) {
                List<String> order = new ArrayList<>(line.waiting);
                order.remove(to);
                order.set(order.indexOf(from), to);
                line.waiting.clear();
                line.waiting.addAll(order);
            } else if (line.lapsed.contains(from)) {
                toFront(line, to);
                granted = promote(line);
            }
            line.lapsed.remove(from);
            line.parking.remove(from);
            line.blocked.remove(from);
            line.notifyAll();
        }
        granted.ifPresent(next -> publish(userId, next));
    }


    /**
     * 그 사용자의 쥔 쪽과 기다리는 쪽이 아직 살아 있는지 묻고 끝난 것을 뺀다. 로그인을 기다리는 쪽은 로그인 시간을, 차례를 받고 쓰지 않은 쪽은 받은 뒤 시간을 본다.
     * turn 이 닫히거나 하위 작업이 멈춘 뒤와 주기마다 부른다. 상태를 묻는 동안은 줄을 잠그지 않는다.
     */
    public void refresh(Long userId) {
        Line line = lines.get(userId);
        if (line == null) {
            return;
        }
        Set<String> keys = new LinkedHashSet<>();
        long since;
        synchronized (line) {
            since = line.changes;
            if (line.holder != null) {
                keys.add(line.holder.key);
            }
            keys.addAll(line.waiting);
            keys.addAll(line.lapsed);
            keys.addAll(line.parking);
        }
        Map<String, HolderState> states = new HashMap<>();
        keys.forEach(key -> states.put(key, stateOf(userId, key)));
        Optional<String> granted;
        synchronized (line) {
            // 묻는 동안 다시 청하거나 손댄 열쇠의 답은 그 전 상태라 버린다. 이어 가 브라우저를 쓰는 열쇠를 옛 GONE 으로 놓지 않는다
            states.keySet().removeIf(key -> line.touched.getOrDefault(key, 0L) > since);
            Instant now = clock.instant();
            line.waiting.removeIf(key -> states.get(key) == HolderState.GONE);
            List<String> loggedIn = line.lapsed.stream().filter(key -> states.get(key) == HolderState.ACTIVE).toList();
            line.lapsed.removeIf(key -> states.containsKey(key) && states.get(key) != HolderState.LOGIN);
            // 차례를 놓은 뒤 사람이 원격 화면에서 로그인을 마쳤다. 카드에서 손댄 것과 같이 줄 맨 앞에 선다(스펙 REQ8, DECISION22)
            loggedIn.reversed().forEach(key -> toFront(line, key));
            line.blocked.removeIf(key -> states.get(key) == HolderState.GONE);
            line.parking.removeIf(key -> states.get(key) == HolderState.GONE);
            if (line.holder != null && states.containsKey(line.holder.key)) {
                settleHolder(userId, line, states.get(line.holder.key), now);
            }
            granted = promote(line);
            line.notifyAll();
            line.touched.keySet().removeIf(key -> line.touched.get(key) <= since && !inLine(line, key));
        }
        granted.ifPresent(next -> publish(userId, next));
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


    /** 줄을 잠근 채 부른다. 쥔 쪽의 상태로 놓을지, 로그인 시간을 셀지 정한다. */
    private void settleHolder(Long userId, Line line, HolderState state, Instant now) {
        Holder holder = line.holder;
        BrowserTurnProperties current = properties.current();
        switch (state) {
            case GONE -> release(line);
            case LOGIN -> {
                if (holder.loginSince == null) {
                    holder.loginSince = now;
                } else if (!holder.loginSince.plus(current.loginHold()).isAfter(now)) {
                    // 로그인 시간이 지났다. 차례를 넘기고, 사람이 그 카드에서 다시 손대면 줄 맨 앞에 서게 기억한다(스펙 DECISION22)
                    log.info("browser turn login hold lapsed userId={}", userId);
                    line.lapsed.add(holder.key);
                    release(line);
                }
            }
            case ACTIVE -> {
                if (holder.loginSince != null) {
                    // 로그인을 마치고 다시 움직인다. 받은 차례처럼 쓰기를 기다린다
                    holder.loginSince = null;
                    holder.used = false;
                    holder.grantedAt = now;
                }
                if (holder.used || lockedByOtherLogin(userId, line)) {
                    return;
                }
                boolean parks = line.parking.contains(holder.key);
                Duration hold = parks ? current.loginHold() : current.grantHold();
                if (holder.grantedAt.plus(hold).isAfter(now)) {
                    return;
                }
                if (!parks) {
                    release(line);
                } else if (!line.waiting.isEmpty()) {
                    // 받은 차례를 자리가 없어 쓰지 못한 하위 작업이다. 놓고 줄의 맨 앞에 다시 선다
                    String key = holder.key;
                    release(line);
                    List<String> rest = new ArrayList<>(line.waiting);
                    line.waiting.clear();
                    line.waiting.add(rest.removeFirst());
                    line.waiting.add(key);
                    line.waiting.addAll(rest);
                } else {
                    holder.grantedAt = now;
                }
            }
        }
    }


    /** 줄을 잠근 채 부른다. 그 열쇠에 손댄 차례 번호를 적는다. 훑기가 묻는 동안 손댄 열쇠의 답을 버리는 데 쓴다. */
    private static void touch(Line line, String key) {
        line.touched.put(key, ++line.changes);
    }


    /** 줄을 잠근 채 부른다. 그 열쇠가 줄의 어느 칸에든 남았는가. */
    private static boolean inLine(Line line, String key) {
        return line.holder != null && line.holder.key.equals(key) || line.waiting.contains(key) || line.parking.contains(key)
            || line.blocked.contains(key) || line.lapsed.contains(key);
    }


    /** 줄을 잠근 채 부른다. 그 열쇠를 기다리는 줄의 맨 앞(쥔 쪽 뒤)에 세운다. 이미 쥐었으면 그대로다. */
    private static void toFront(Line line, String key) {
        if (line.holder != null && line.holder.key.equals(key)) {
            return;
        }
        List<String> rest = new ArrayList<>(line.waiting);
        rest.remove(key);
        line.waiting.clear();
        line.waiting.add(key);
        line.waiting.addAll(rest);
    }


    /** 줄을 잠근 채 부른다. 차례를 쥔 쪽을 비운다. 넘기기는 {@link #promote} 가 한다. */
    private static void release(Line line) {
        line.holder = null;
    }


    /** 줄을 잠근 채 부른다. 쥔 쪽이 비었으면 줄 맨 앞에 차례를 넘기고 그 열쇠를 준다. 사건은 잠금 밖에서 낸다. */
    private Optional<String> promote(Line line) {
        if (line.holder != null || line.waiting.isEmpty()) {
            return Optional.empty();
        }
        String next = line.waiting.removeFirst();
        line.holder = new Holder(next, clock.instant());
        return Optional.of(next);
    }


    /** 줄을 잠근 채 부른다. 그 열쇠가 지금 써도 되는지 보고, 아니면 줄에 세운다. */
    private BrowserTurnAnswer peek(Long userId, Line line, String key) {
        if (line.holder == null) {
            line.holder = new Holder(key, clock.instant());
        }
        if (line.holder.key.equals(key)) {
            return lockedByOtherLogin(userId, line) ? new BrowserTurnAnswer(false, 0) : BrowserTurnAnswer.GRANTED;
        }
        line.waiting.add(key);
        return new BrowserTurnAnswer(false, new ArrayList<>(line.waiting).indexOf(key) + 1);
    }


    /** 쥔 쪽이 자기 로그인을 기다리는 것이 아닌데 로그인 탭이 브라우저를 잠갔는가. 넘겨받은 쪽은 탭이 닫힐 때까지 기다린다(스펙 DECISION36). */
    private boolean lockedByOtherLogin(Long userId, Line line) {
        return line.holder.loginSince == null && loginHold.held(userId);
    }


    private void afterLoginReleased(Long userId) {
        Line line = lines.get(userId);
        if (line == null) {
            return;
        }
        String holderKey;
        synchronized (line) {
            if (line.holder == null || line.holder.loginSince != null) {
                return;
            }
            // 잠금이 남은 동안 쓰지 못했으므로 받은 뒤 시간을 다시 센다
            line.holder.grantedAt = clock.instant();
            holderKey = line.holder.key;
            line.notifyAll();
        }
        publish(userId, holderKey);
    }


    private HolderState stateOf(Long userId, String key) {
        try {
            return holders.state(userId, key);
        } catch (RuntimeException ex) {
            log.warn("browser turn holder state failed userId={} kind={}", userId, ex.getClass().getSimpleName());
            return HolderState.ACTIVE;
        }
    }


    private void publish(Long userId, String key) {
        try {
            events.publishEvent(new BrowserTurnGranted(userId, key));
        } catch (RuntimeException ex) {
            log.warn("browser turn granted event failed userId={} kind={}", userId, ex.getClass().getSimpleName());
        }
    }


    /**
     * 그 사용자의 줄이다. 비어도 맵에서 지우지 않는다. 지우면 줄을 받아 잠그기 전의 실행과 새 줄을 받은 실행이 서로 다른 줄에서 함께 차례를 쥔다. 줄은 사용자마다
     * 하나라 메모리가 늘지 않는다.
     */
    private Line line(Long userId) {
        return lines.computeIfAbsent(userId, id -> new Line());
    }


    /** 한 사용자의 줄이다. 모든 칸은 이 객체를 잠그고 읽고 쓴다. */
    private static final class Line {
        private Holder holder;
        /** 차례를 기다리는 열쇠다. 먼저 선 순서다 */
        private final LinkedHashSet<String> waiting = new LinkedHashSet<>();
        /** 차례가 아니면 멈췄다가 차례가 오면 다시 실행하는 열쇠다 */
        private final Set<String> parking = new HashSet<>();
        /** 그 가운데 막힌 뒤 브라우저 호출이 통과한 적이 없는 열쇠다 */
        private final Set<String> blocked = new HashSet<>();
        /** 로그인 시간이 지나 차례를 놓은 열쇠다. 사람이 그 카드에서 다시 손대면 줄 맨 앞에 선다 */
        private final Set<String> lapsed = new HashSet<>();
        /** 열쇠마다 마지막으로 청하거나 손댄 차례 번호다 */
        private final Map<String, Long> touched = new HashMap<>();
        private long changes;
    }

    /** 차례를 쥔 쪽이다. */
    private static final class Holder {
        private final String key;
        private Instant grantedAt;
        /** 받은 뒤 브라우저 호출이 통과했다 */
        private boolean used;
        /** 로그인을 기다리며 쥔 때. 사람이 카드에서 요청을 보내면 다시 센다 */
        private Instant loginSince;


        private Holder(String key, Instant grantedAt) {
            this.key = key;
            this.grantedAt = grantedAt;
        }
    }
}
