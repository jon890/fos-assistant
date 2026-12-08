package com.bifos.assistant.usage.responsetime.domain;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * 대화 turn 하나의 응답 시간 측정 상태다. 시작 시각, 앞 turn 대기가 끝난 시각, 준비 시계, 첫 표시를 적었는지와 첫 글자 후보를 든다.
 *
 * <p>여는 쪽은 turn 이 끝날 때 {@link #timer()} 를 닫는다. 중계 스레드와 turn 스레드가 함께 읽어 바뀌는 칸은 volatile 이다.
 */
public final class ResponseTiming {

    private final ResponseTimeMode mode;
    private final Instant startedAt;
    private final Instant seatedAt;
    private final PrepTimer timer;
    private final AtomicBoolean displayed = new AtomicBoolean();
    private volatile Long executionId;
    private volatile Instant answerCandidate;


    /**
     * @param startedAt 사용자가 질문을 보낸 때
     * @param seatedAt 대기 글 turn 이 대화 자리를 잡은 때. 앞 turn 대기를 세지 않는 turn 은 null 이다
     */
    public ResponseTiming(ResponseTimeMode mode, Instant startedAt, Instant seatedAt, PrepTimer timer) {
        this.mode = mode;
        this.startedAt = startedAt;
        this.seatedAt = seatedAt;
        this.timer = timer;
    }


    public ResponseTimeMode mode() {
        return mode;
    }


    public Instant startedAt() {
        return startedAt;
    }


    public Instant seatedAt() {
        return seatedAt;
    }


    public PrepTimer timer() {
        return timer;
    }


    public Long executionId() {
        return executionId;
    }


    public void executionId(Long value) {
        executionId = value;
    }


    /** 첫 표시를 아직 적지 않았으면 적었다고 표시하고 참을 돌려준다. */
    public boolean markDisplayed() {
        return displayed.compareAndSet(false, true);
    }


    public Instant answerCandidate() {
        return answerCandidate;
    }


    public void answerCandidate(Instant value) {
        answerCandidate = value;
    }


    /** 람다로 감쌀 수 없는 준비 구간의 시작이다. */
    public void start(PrepPart part) {
        timer.start(part);
    }


    public void stop(PrepPart part) {
        timer.stop(part);
    }


    public <T> T measure(PrepPart part, Supplier<T> work) {
        return timer.measure(part, work);
    }
}
