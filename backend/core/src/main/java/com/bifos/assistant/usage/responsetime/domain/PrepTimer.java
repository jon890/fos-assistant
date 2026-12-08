package com.bifos.assistant.usage.responsetime.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * turn 하나의 준비 구간을 재는 시계다(응답 시간 추이 설계 「준비 시간」).
 *
 * <p>구간 길이는 단조 시계로 잰다. 앞 turn 대기처럼 turn 을 넘는 경계는 서버 시각으로 받는다. turn 스레드에 묶어 두어, 같은 스레드에서 부르는 기억
 * 검색이 문맥 조립 안의 하위 구간을 남길 수 있다. 여는 쪽이 {@link #close()} 로 풀어야 다음 turn 에 남지 않는다. 묶인 시계가 없으면
 * {@link #timed} 는 일만 한다.
 */
public final class PrepTimer implements AutoCloseable {

    private static final ThreadLocal<PrepTimer> CURRENT = new ThreadLocal<>();

    private final LongSupplier nanos;
    private final Map<PrepPart, Long> measured = new EnumMap<>(PrepPart.class);
    private final Map<PrepPart, Long> opened = new EnumMap<>(PrepPart.class);
    private final PrepTimer previous;


    private PrepTimer(LongSupplier nanos, PrepTimer previous) {
        this.nanos = nanos;
        this.previous = previous;
    }


    /** 지금 스레드에 새 시계를 묶는다. 이미 묶인 시계가 있으면 닫을 때 되돌린다. */
    public static PrepTimer begin() {
        return begin(System::nanoTime);
    }


    /** 테스트가 단조 시계를 바꿔 끼운다. */
    public static PrepTimer begin(LongSupplier nanos) {
        PrepTimer timer = new PrepTimer(nanos, CURRENT.get());
        CURRENT.set(timer);
        return timer;
    }


    /** 지금 스레드에 묶인 시계다. */
    public static Optional<PrepTimer> current() {
        return Optional.ofNullable(CURRENT.get());
    }


    /** 묶인 시계가 있으면 {@code work} 의 걸린 시간을 그 칸에 더한다. 없으면 일만 한다. */
    public static <T> T timed(PrepPart part, Supplier<T> work) {
        PrepTimer timer = CURRENT.get();
        return timer == null ? work.get() : timer.measure(part, work);
    }


    /** {@code work} 의 걸린 시간을 그 칸에 더한다. 예외로 끝나도 더한다. */
    public <T> T measure(PrepPart part, Supplier<T> work) {
        long from = nanos.getAsLong();
        try {
            return work.get();
        } finally {
            add(part, nanos.getAsLong() - from);
        }
    }


    /** {@link #measure} 의 돌려줄 값이 없는 꼴이다. */
    public void measure(PrepPart part, Runnable work) {
        measure(part, () -> {
            work.run();
            return null;
        });
    }


    /** 람다로 감쌀 수 없는 구간의 시작이다. {@link #stop} 과 짝이다. */
    public synchronized void start(PrepPart part) {
        opened.put(part, nanos.getAsLong());
    }


    /** {@link #start} 로 연 구간을 닫아 그 칸에 더한다. 열지 않은 구간이면 아무것도 하지 않는다. */
    public synchronized void stop(PrepPart part) {
        Long from = opened.remove(part);
        if (from != null) {
            add(part, nanos.getAsLong() - from);
        }
    }


    private synchronized void add(PrepPart part, long elapsedNanos) {
        measured.merge(part, Math.max(0, elapsedNanos), Long::sum);
    }


    /**
     * 제출 시각에 칸을 닫는다. 기억 검색은 문맥 조립 구간 안에서 재므로 문맥 조립에서 뺀다. 앞 turn 대기는 보낸 때부터 자리를 잡은 때까지다.
     *
     * @param startedAt 사용자가 질문을 보낸 때
     * @param seatedAt 이 turn 이 대화 자리를 잡은 때. 보낸 때보다 앞서면 대기는 0 이다
     * @param submittedAt Hermes 에 제출한 때
     */
    public synchronized PrepBreakdown breakdown(Instant startedAt, Instant seatedAt, Instant submittedAt) {
        Map<PrepPart, Long> millis = new EnumMap<>(PrepPart.class);
        millis.put(PrepPart.WAIT, seatedAt == null ? 0 : Math.max(0, Duration.between(startedAt, seatedAt).toMillis()));
        long memory = measured.getOrDefault(PrepPart.MEMORY, 0L);
        for (PrepPart part : PrepPart.values()) {
            if (part == PrepPart.WAIT) {
                continue;
            }
            long value = measured.getOrDefault(part, 0L);
            if (part == PrepPart.CONTEXT) {
                value = Math.max(0, value - memory);
            }
            millis.put(part, Duration.ofNanos(value).toMillis());
        }
        return PrepBreakdown.of(millis, Duration.between(startedAt, submittedAt).toMillis());
    }


    @Override
    public void close() {
        if (CURRENT.get() == this) {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }
}
