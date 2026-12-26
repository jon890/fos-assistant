package com.bifos.assistant.quality.taskoutcome.domain;

import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.offer.domain.type.PurchaseTaskStatus;
import com.bifos.assistant.quality.taskoutcome.domain.type.TaskOutcomeKind;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumSet;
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
 * <p>최종 승인 뒤 주문이 확인된 결제와 사람이 직접 결제하게 넘긴 주문서를 성공으로 본다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TaskOutcomeJudge {

    /** 판정 규칙 버전이다. 규칙을 바꾸면 올리고 화면은 같은 버전끼리만 센다. */
    public static final int VERSION = 3;

    private static final Set<PurchaseTaskStatus> ENDED = EnumSet.of(PurchaseTaskStatus.FAILED, PurchaseTaskStatus.REJECTED,
        PurchaseTaskStatus.UNKNOWN, PurchaseTaskStatus.EXPIRED, PurchaseTaskStatus.PURCHASE_CONFIRMED);


    /**
     * 판정 표의 앞 줄부터 본다. 그만둠, 사람에게 넘김, 다시 맡김, 한 번에 끝남, 실패 순이다.
     *
     * <p>그만둠은 결제 넘기기 카드의 "사지 않을래요", 결제 승인 카드의 중단, 승인 거절이다. 로그인, 캡차 카드의 "그만할래요" 와 맡긴 일 카드
     * 그만두기는 비서가 막혀 넘긴 경우 사람에게 넘김이고 그 밖에는 실패다. 승인 카드가 만료된 일도 실패다.
     */
    public static TaskOutcomeKind judge(TaskSignals signals) {
        boolean stuck = signals.handoffNeed() == HandoffNeed.UNEXPECTED_PAGE && signals.handoffNote();
        if (handsPayment(signals.handoffNeed()) && signals.handoffOutcome() == HandoffOutcome.STOPPED
            || signals.status() == PurchaseTaskStatus.REJECTED && signals.errorCode() == null || "purchase_stopped".equals(signals.errorCode())) {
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


    /** 사람이 결제할 화면을 넘긴 것인가. {@code HUMAN_STEP} 은 결제 묶음에 든 주문서만 온다({@code PurchaseTaskFacts.withHandedSheet}). */
    private static boolean handsPayment(HandoffNeed need) {
        return need == HandoffNeed.PAYMENT || need == HandoffNeed.HUMAN_STEP;
    }


    /** 주문이 확인됐거나 수동 결제 넘기기에 닿았는가. 화면 조작으로 넘긴 주문서는 승인 줄이 없거나 실패했어도 닿은 것이다. */
    public static boolean reachedPayment(PurchaseTaskStatus status, HandoffNeed handoffNeed) {
        return status == PurchaseTaskStatus.PURCHASE_CONFIRMED
            || status == PurchaseTaskStatus.SUCCEEDED && handoffNeed == HandoffNeed.PAYMENT
            || handoffNeed == HandoffNeed.HUMAN_STEP;
    }


    /**
     * 일의 끝 사건 가운데 먼저 온 것이다. 결제 넘기기와 사람 넘기기의 닫기, 승인 줄의 끝(주문 확인, 실패, 거절, 결과 모름, 만료), 같은 대화의 다음 일 시작이다.
     * 화면 조작으로 주문서를 넘겼으면 그 앞에 끝난 승인 줄은 일의 끝이 아니다. 없으면 빈 값이고, 그때는 마지막 turn 뒤 24시간을 끝으로 본다.
     */
    public static Optional<Instant> endEvent(TaskSignals signals, Instant handoffClosedAt, Instant settledAt, Instant nextTaskStart) {
        Instant closed = handsPayment(signals.handoffNeed()) || signals.handoffNeed() == HandoffNeed.UNEXPECTED_PAGE ? handoffClosedAt : null;
        Instant ended = signals.handoffNeed() != HandoffNeed.HUMAN_STEP && signals.status() != null && ENDED.contains(signals.status()) ? settledAt : null;
        return Stream.of(closed, ended, nextTaskStart).filter(Objects::nonNull).min(Comparator.naturalOrder());
    }
}
