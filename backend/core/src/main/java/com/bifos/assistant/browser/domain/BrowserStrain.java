package com.bifos.assistant.browser.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 사용자 브라우저가 자원(프로세스 수, 메모리)이 모자란 신호를 브라우저마다 센다(docs/features/browser/user-browser/flow.md 의 「되살리기 상한」).
 *
 * <p>신호는 되살리기, 탭 렌더러 종료, 연결이 곧바로 끊긴 도구 호출이다. 2026-12-08 운영에서 한 브라우저가 49분 동안 13번 되살려졌고, 그때마다 복원된 탭이
 * 다시 한도를 채워 같은 실패가 되풀이됐다. 그래서 짧은 시간에 신호가 쌓이면 그 사용자의 되살리기를 {@link #PAUSE} 동안 멈춘다.
 *
 * <p>Control Plane 은 한 프로세스라 메모리에만 둔다. 다시 뜨면 처음부터 센다. 시각은 부르는 쪽이 넘긴다.
 */
public class BrowserStrain {

    /** 신호를 세는 시간 창이다. */
    static final Duration WINDOW = Duration.ofMinutes(10);
    /** 창 안 되살리기 수가 이만큼이면 더 되살리지 않는다. 한 번 응답하지 않은 Chrome 에 두 번까지 기회를 준다. */
    static final int REVIVAL_LIMIT = 2;
    /** 창 안 신호(되살리기, 탭 종료, 끊김) 합이 이만큼이면 더 되살리지 않는다. */
    static final int SIGNAL_LIMIT = 4;
    /** 되살리기 사이에 두는 최소 간격이다. */
    static final Duration REVIVAL_GAP = Duration.ofMinutes(1);
    /** 상한에 걸리면 되살리기를 멈추는 시간이다. */
    static final Duration PAUSE = Duration.ofMinutes(10);
    /** 탭 종료를 「연달아」 로 보는 시간 창이다. */
    static final Duration CRASH_WINDOW = Duration.ofMinutes(5);
    /** 창 안 탭 종료가 이만큼이면 연달아 난 것이다. */
    static final int CRASH_STREAK = 2;


    /** 되살리기를 건너뛴 까닭이다. 로그에 쓴다. */
    public enum Refusal {
        /** 앞서 상한에 걸려 멈춘 동안이다. */
        PAUSED,
        /** 창 안 되살리기 수가 상한이다. */
        REVIVAL_LIMIT,
        /** 창 안 신호 합이 상한이다. */
        SIGNAL_LIMIT,
        /** 앞 되살리기와 간격이 짧다. */
        REVIVAL_GAP
    }


    private final Map<BrowserKey, Signals> users = new ConcurrentHashMap<>();


    /** 지금 그 사용자의 브라우저를 되살려도 되는가. 상한에 걸리면 그때부터 {@link #PAUSE} 동안 멈춘다. */
    public Optional<Refusal> revivalRefusal(BrowserKey browserKey, Instant now) {
        Signals signals = users.get(browserKey);
        return signals == null ? Optional.empty() : signals.refusal(now, true);
    }


    /**
     * 서비스가 거듭 죽어 끝난 브라우저를 다시 켜도 되는가. 그 끝남을 이미 되살리기 한 번으로 적었으므로 앞 되살리기와의 간격은 보지 않고 멈춘
     * 동안과 상한만 본다.
     */
    public Optional<Refusal> limitRefusal(BrowserKey browserKey, Instant now) {
        Signals signals = users.get(browserKey);
        return signals == null ? Optional.empty() : signals.refusal(now, false);
    }


    /** 되살리기를 시작했다. */
    public void revived(BrowserKey browserKey, Instant now) {
        signals(browserKey).revived(now);
    }


    /** 도구가 그 탭 렌더러 종료로 끝났다. 탭 종료가 연달아 났으면 참이다. */
    public boolean crashed(BrowserKey browserKey, Instant now) {
        return signals(browserKey).crashed(now);
    }


    /** 도구가 연결을 붙이지 못했거나 연결이 곧바로 끊겨 끝났다. */
    public void dropped(BrowserKey browserKey, Instant now) {
        signals(browserKey).dropped(now);
    }


    private Signals signals(BrowserKey browserKey) {
        return users.computeIfAbsent(browserKey, ignored -> new Signals());
    }


    /** 한 사용자의 신호 시각이다. 고칠 때는 이 객체로 잠근다. */
    private static final class Signals {

        private final Deque<Instant> revivals = new ArrayDeque<>();
        private final Deque<Instant> crashes = new ArrayDeque<>();
        private final Deque<Instant> all = new ArrayDeque<>();
        private Instant pausedUntil;


        synchronized Optional<Refusal> refusal(Instant now, boolean gap) {
            prune(now);
            if (pausedUntil != null && now.isBefore(pausedUntil)) {
                return Optional.of(Refusal.PAUSED);
            }
            Refusal limit = revivals.size() >= REVIVAL_LIMIT ? Refusal.REVIVAL_LIMIT : all.size() >= SIGNAL_LIMIT ? Refusal.SIGNAL_LIMIT : null;
            if (limit != null) {
                pausedUntil = now.plus(PAUSE);
                return Optional.of(limit);
            }
            if (gap && !revivals.isEmpty() && now.isBefore(revivals.peekLast().plus(REVIVAL_GAP))) {
                return Optional.of(Refusal.REVIVAL_GAP);
            }
            return Optional.empty();
        }


        synchronized void revived(Instant now) {
            prune(now);
            revivals.addLast(now);
            all.addLast(now);
        }


        synchronized boolean crashed(Instant now) {
            prune(now);
            crashes.addLast(now);
            all.addLast(now);
            return crashes.stream().filter(at -> !at.isBefore(now.minus(CRASH_WINDOW))).count() >= CRASH_STREAK;
        }


        synchronized void dropped(Instant now) {
            prune(now);
            all.addLast(now);
        }


        private void prune(Instant now) {
            Instant cutoff = now.minus(WINDOW);
            for (Deque<Instant> times : List.of(revivals, crashes, all)) {
                while (!times.isEmpty() && times.peekFirst().isBefore(cutoff)) {
                    times.removeFirst();
                }
            }
        }
    }
}
