package com.bifos.assistant.browser.login.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 진행 기록 하나의 판단 자리다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」 의 호출 수, 설계 DECISION36).
 *
 * <p>같은 지문은 한 번만 판단하고, 한 번에 하나만 돌며, 모두 {@link #MAX_CALLS} 번까지다. 뒤에서 시작하는 판단은 지문을 처음 본 뒤
 * {@link #STEADY} 동안 그대로일 때만 시작해, 돌아가는 배너 글처럼 잠깐 바뀐 화면에 호출을 쓰지 않는다. 광고처럼 지문이 끝없이 바뀌는 화면은 로그인에 쓰는 칸이
 * {@link #CHANGING} 동안 그대로면 시작한다({@link #beginChanging}). 판단 실패도 결과로 남기되, 다음 읽기가
 * {@link #retry} 로 지우면 같은 지문을 {@link #MAX_FAILURES} 번까지 다시 판단한다. 여러 요청 스레드가 함께 부르므로 모든 메서드가 이 객체로 잠근다.
 */
public final class JudgeSlot {

    public static final int MAX_CALLS = 20;
    /** 같은 지문의 판단이 실패할 수 있는 횟수다. 여기까지 실패하면 그 실패를 결과로 두고 다시 부르지 않는다. */
    public static final int MAX_FAILURES = 3;
    public static final Duration STEADY = Duration.ofSeconds(1);
    /** 지문이 계속 바뀌는 화면에서 로그인에 쓰는 칸이 그대로여야 하는 시간이다. 화면이 그려지는 중에 판단하지 않게 {@link #STEADY} 보다 길다. */
    public static final Duration CHANGING = Duration.ofSeconds(3);
    /**
     * 지문별 마지막 결과다. 호출마다 하나를 적으므로 호출 상한을 넘지 않는다. 판단을 얻은 결과는 {@link #forget} 과 {@link #again} 이 지울 때까지 남아 같은
     * 지문을 다시 부르지 않고, 실패한 결과는 {@link #retry} 가 {@link #MAX_FAILURES} 번까지 지워 다시 판단하게 한다.
     */
    private final Map<String, Result> results = new HashMap<>();
    /** 지문별로 판단이 실패한 횟수다. */
    private final Map<String, Integer> failures = new HashMap<>();
    private String running;
    private int calls;
    /** 카드가 끝나 결과를 더 두지 않는가. */
    private boolean closed;
    /** 넘어가는 중이라 상한에서 되돌린 호출 수다. 되돌리기도 {@link #MAX_CALLS} 번까지라 호출이 끝없이 늘지 않는다. */
    private int returned;
    private String seen;
    private Instant seenAt;
    /** 지문이 계속 바뀌는 동안 그대로인 로그인 칸의 열쇠와 그것을 처음 본 시각이다. */
    private String form;
    private Instant formAt;
    /** 카드를 보인 채 바뀌는 화면을 다시 판단한 로그인 칸의 열쇠, 그 횟수, 마지막으로 시작한 시각이다. */
    private String repeated;
    private int repeats;
    private Instant repeatedAt;


    /**
     * 한 지문의 판단 결과다.
     *
     * @param judgment 확인을 지난 판단. 판단 실패면 null 이다
     * @param digest 판단한 화면 요약. 카드 글을 이 요약에서 꺼낸다
     * @param judgedAt 판단을 마친 시각. 남은 초에서 지난 시간을 뺄 때 쓴다
     * @param masked 판단을 시작할 때 쥔 값(한 번 쓰는 값 포함)으로 가린 요약. 사이트 문구를 이 요약에서 꺼낸다. 한 번 쓰는 값은 제출 요청이 끝나면 지우므로,
     * 뒤늦게 끝난 판단의 문구도 그 값을 가리게 하려는 것이다
     */
    public record Result(LoginJudgment judgment, LoginScreenDigest digest, Instant judgedAt, LoginScreenDigest masked) {

        /** 가린 요약을 따로 두지 않은 결과다. 문구도 {@code digest} 에서 꺼낸다. */
        public Result(LoginJudgment judgment, LoginScreenDigest digest, Instant judgedAt) {
            this(judgment, digest, judgedAt, digest);
        }


        public Optional<LoginJudgment> found() {
            return Optional.ofNullable(judgment);
        }
    }

    /** {@link #begin} 의 답이다. */
    public enum Start {
        /** 판단 자리를 잡았다. 부르는 쪽이 판단하고 {@link #end} 를 부른다. */
        STARTED,
        /** 이 지문의 결과가 이미 있다. */
        DONE,
        /** 다른 판단이 돌고 있다. */
        RUNNING,
        /** 지문을 처음 본 지 {@link #STEADY} 가 지나지 않았다. */
        UNSTEADY,
        /** 호출 상한에 닿았다. */
        LIMIT
    }


    public synchronized Optional<Result> result(String print) {
        return Optional.ofNullable(results.get(print));
    }


    /**
     * 그 지문의 판단 자리를 잡는다.
     *
     * @param steady 참이면 지문을 처음 본 뒤 {@link #STEADY} 동안 그대로일 때만 잡는다. 사람이 넣기를 누른 뒤처럼 바로 판단해야 하면 거짓이다
     */
    public synchronized Start begin(String print, Instant now, boolean steady) {
        if (results.containsKey(print)) {
            return Start.DONE;
        }
        if (!print.equals(seen)) {
            seen = print;
            seenAt = now;
        }
        if (running != null) {
            return Start.RUNNING;
        }
        if (calls >= MAX_CALLS) {
            return Start.LIMIT;
        }
        if (steady && Duration.between(seenAt, now).compareTo(STEADY) < 0) {
            return Start.UNSTEADY;
        }
        running = print;
        calls++;
        return Start.STARTED;
    }


    /**
     * 뒤에서 시작하는 판단의 자리를 잡는다. 지문이 {@link #STEADY} 동안 그대로이거나, 지문은 계속 바뀌어도 {@code formPrint} 가 {@link #CHANGING} 동안
     * 그대로면 잡는다. 카드가 보이는데 단추 번호만 밀려 같은 칸을 되풀이해 판단하면 그 간격을 두 배씩 늘려, 카드를 열어 둔 동안 호출 상한을 다 쓰지 않는다.
     *
     * @param formPrint 로그인에 쓰는 칸의 열쇠({@link LoginScreenDigest#formPrint}). 지문이 그대로일 때만 판단하려면 null 이다
     * @param shown 보인 카드가 같은 문서의 같은 로그인 칸을 판단한 것인가. 참이면 되풀이하는 간격을 늘린다
     */
    public synchronized Start beginChanging(String print, String formPrint, boolean shown, Instant now) {
        if (formPrint == null || !formPrint.equals(form)) {
            form = formPrint;
            formAt = now;
        }
        boolean repeating = shown && formPrint != null && formPrint.equals(repeated);
        boolean waited = formPrint != null && Duration.between(formAt, now).compareTo(CHANGING) >= 0
            && (!repeating || Duration.between(repeatedAt, now).compareTo(CHANGING.multipliedBy(1L << repeats)) >= 0);
        Start start = begin(print, now, !waited);
        if (start == Start.STARTED && shown && formPrint != null) {
            repeats = repeating ? repeats + 1 : 1;
            repeated = formPrint;
            repeatedAt = now;
        }
        return start;
    }


    /**
     * 그 지문의 결과를 지운다. 사람이 누른 단추가 같은 문서의 남은 시간만 바꿔 지문이 그대로일 때(다시 보내기) 새 화면을 다시 판단하게 한다. 도는 판단은
     * 건드리지 않고 호출 수는 되돌리지 않는다.
     */
    public synchronized void forget(String print) {
        if (!print.equals(running)) {
            results.remove(print);
            failures.remove(print);
        }
    }


    /**
     * 그 지문의 판단이 실패로 끝났고 {@link #MAX_FAILURES} 번과 호출 상한에 닿지 않았으면 결과를 지워 다시 판단하게 한다. 모델은 같은 화면에도 답이 달라져,
     * 한 번 실패한 화면이 바뀔 때까지 카드가 멈춰 있지 않게 하려는 것이다. 호출 수는 되돌리지 않는다. 화면을 새로 읽은 쪽이 결과를 찾기 전에 부른다.
     */
    public synchronized void retry(String print) {
        Result result = results.get(print);
        if (result != null && result.judgment() == null && calls < MAX_CALLS && failures.getOrDefault(print, 0) < MAX_FAILURES) {
            results.remove(print);
        }
    }


    /** 그 지문의 판단이 실패한 적이 있는가. */
    public synchronized boolean failedBefore(String print) {
        return failures.containsKey(print);
    }


    /**
     * 화면이 아직 넘어가는 중이라는 결과를 지우고 그 호출을 상한에서 되돌린다. 느린 화면을 기다리는 동안 판단할 횟수를 다 쓰지 않게 한다. 기다림은 부르는 쪽이
     * 시간으로 끝낸다.
     */
    public synchronized void again(String print) {
        if (!print.equals(running) && results.remove(print) != null && returned < MAX_CALLS) {
            returned++;
            calls--;
        }
    }


    /** 잡은 자리의 판단을 마친다. 기다리는 쪽을 깨운다. */
    public synchronized void end(String print, Result result) {
        if (!closed) {
            results.put(print, result);
        }
        if (result.judgment() == null) {
            failures.merge(print, 1, Integer::sum);
        }
        if (print.equals(running)) {
            running = null;
        }
        notifyAll();
    }


    /** 로그인이 끝났다. 화면 요약이 든 결과를 모두 지우고, 도는 판단이 뒤늦게 끝나도 결과를 두지 않는다. */
    public synchronized void close() {
        closed = true;
        results.clear();
    }


    /** 도는 판단이 없어질 때까지 {@code limit} 안에서 기다린다. */
    public synchronized void awaitIdle(Duration limit) throws InterruptedException {
        long deadline = System.nanoTime() + limit.toNanos();
        long left = limit.toNanos();
        while (running != null && left > 0) {
            wait(Math.max(1, left / 1_000_000));
            left = deadline - System.nanoTime();
        }
    }


    /** 돌고 있는 판단이 있는가. */
    public synchronized boolean running() {
        return running != null;
    }


    /** 호출 상한에 닿았는가. */
    public synchronized boolean limited() {
        return calls >= MAX_CALLS;
    }


    /**
     * 그 지문의 결과가 생기거나 도는 판단이 없어질 때까지 기다린다.
     *
     * @return 그 지문의 결과. 기다림이 끝나도 없으면 빈 값이다
     */
    public synchronized Optional<Result> await(String print, Duration limit) throws InterruptedException {
        long deadline = System.nanoTime() + limit.toNanos();
        while (!results.containsKey(print) && running != null) {
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                break;
            }
            wait(Math.max(1, left / 1_000_000));
        }
        return Optional.ofNullable(results.get(print));
    }
}
