package com.bifos.assistant.quality.taskoutcome.domain;

import com.bifos.assistant.quality.taskoutcome.domain.type.TaskOutcomeKind;
import java.time.Instant;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 구매 일 하나의 결과와 끝을 정하는 규칙이다(docs/features/memory/task-knowledge/design.md 의 「구매 일 판정(PR1)」 판정 표).
 * 실행 기록에서 모은 사실만 받고 DB 를 읽지 않는다.
 *
 * <p>결제 확인 도구의 결과는 Control Plane 에 남지 않는다. 결제 확인은 결제 넘기기 뒤에만 오므로 결제 넘기기가 열린 것으로 성공을 본다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TaskOutcomeJudge {

    /** 판정 규칙 버전이다. 규칙을 바꾸면 올리고 화면은 같은 버전끼리만 센다. */
    public static final int VERSION = 1;

    static final String PAYMENT = "PAYMENT";
    static final String STUCK = "UNEXPECTED_PAGE";
    static final String STOPPED = "STOPPED";
    static final String SUCCEEDED = "SUCCEEDED";
    static final String REJECTED = "REJECTED";
    /** 맡긴 일 카드를 그만둬 닫은 승인 줄의 {@code error_code} 다({@code ConnectorAction.TASK_STOPPED}). */
    static final String TASK_STOPPED = "task_stopped";
    private static final Set<String> ENDED = Set.of("FAILED", REJECTED, "UNKNOWN", "EXPIRED");


    /**
     * 판정 표의 앞 줄부터 본다. 그만둠, 사람에게 넘김, 다시 맡김, 한 번에 끝남, 실패 순이다.
     *
     * <p>그만둠은 사용자가 스스로 멈춘 일이다. 승인 거절, 넘기기 카드의 "사지 않을래요" 나 "그만할래요", 맡긴 일 카드의 그만두기다(스펙 REQ9 의
     * "사용자가 사지 않기로 하고 멈춘 일"). 비서가 막혀 넘긴 카드를 사람이 그만둔 것은 막힌 결과라 사람에게 넘김이다. 승인 카드를 그대로 둬
     * 만료된 일은 실패다.
     */
    public static TaskOutcomeKind judge(TaskSignals signals) {
        boolean stuck = STUCK.equals(signals.handoffNeed()) && signals.handoffNote();
        if (!stuck && STOPPED.equals(signals.handoffOutcome())
            || REJECTED.equals(signals.status()) && (signals.errorCode() == null || TASK_STOPPED.equals(signals.errorCode()))) {
            return TaskOutcomeKind.ABANDONED;
        }
        if (stuck) {
            return TaskOutcomeKind.HANDED_OFF;
        }
        if (signals.retriedHere() || Boolean.TRUE.equals(signals.reorderedElsewhere())) {
            return TaskOutcomeKind.RETRIED;
        }
        if (signals.reorderedElsewhere() == null) {
            return TaskOutcomeKind.UNDECIDED;
        }
        return reachedPayment(signals.status(), signals.handoffNeed()) ? TaskOutcomeKind.ONE_SHOT : TaskOutcomeKind.FAILED;
    }


    /** 결제 넘기기가 열린 승인 줄인가. */
    public static boolean reachedPayment(String status, String handoffNeed) {
        return SUCCEEDED.equals(status) && PAYMENT.equals(handoffNeed);
    }


    /**
     * 일의 끝 사건 가운데 먼저 온 것이다. 결제 넘기기와 사람 넘기기의 닫기, 승인 줄의 끝(실패, 거절, 결과 모름, 만료), 같은 대화의 다음 일 시작이다.
     * 없으면 빈 값이고, 그때는 마지막 turn 뒤 24시간을 끝으로 본다.
     */
    public static Optional<Instant> endEvent(TaskSignals signals, Instant handoffClosedAt, Instant settledAt, Instant nextTaskStart) {
        Instant closed = PAYMENT.equals(signals.handoffNeed()) || STUCK.equals(signals.handoffNeed()) ? handoffClosedAt : null;
        Instant ended = signals.status() != null && ENDED.contains(signals.status()) ? settledAt : null;
        return Stream.of(closed, ended, nextTaskStart).filter(Objects::nonNull).min(Comparator.naturalOrder());
    }
}
