package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.chat.turn.application.dto.ConversationDeleted;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.approval.application.ConnectorApprovalResume;
import com.bifos.assistant.connector.handoff.application.dto.StopReleaseResult;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskStopResult;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.util.LinkedHashSet;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * [이어 하기] 가 같은 일을 다시 시키기 전에 멈춘 넘기기를 놓는다(docs/features/proactive/resume-yesterday/design.md 의 「다시 시키기(PR2)」 2번).
 *
 * <p>맡긴 일 카드와 바로 부른 turn 의 넘기기는 이어 갈 수 없음({@code UNAVAILABLE})으로 닫는다. 하위 작업 실행의 넘기기는 닫지 않고 그 하위 작업을
 * 그만둔다. 닫으면 닫기 사건이 그 하위 작업을 다시 깨워 같은 일을 두 번 한다. 알림 줄은 남기지 않는다. 다시 시키는 글이 곧 대화에 보이기 때문이다. 이미 제출한
 * 결제의 인증을 놓을 때만 주문 내역을 확인하라는 글을 남긴다.
 *
 * <p>대화를 지우면 그 대화에 남은 넘기기와 승인 대기도 놓는다(docs/features/chat/mobile-default-chat/design.md 의 「대화를 지울 때」). 지운 대화의
 * 카드는 사람이 닫을 수 없어, 두면 브라우저가 계속 사람 차지로 남는다. 지운 직후에 놓지 못했거나 그 뒤에 새로 열린 것은 {@link #sweepDeleted} 가 놓는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StoppedWorkRelease {

    private final ConnectorHandoffRepository actions;
    private final ConnectorHandoffs handoffs;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final SubtaskScheduler subtasks;
    private final ConnectorActionService approvals;
    private final ConnectorApprovalResume waitingApprovals;
    private final TransactionTemplate transactions;
    private final BackgroundTasks background;
    private final Clock clock;
    private final AtomicBoolean sweeping = new AtomicBoolean();


    /**
     * 그 사용자의 넘기기 하나를 놓는다.
     *
     * @throws ApiException 줄이 없거나 남의 줄이거나 넘기기가 아니면 {@code CONVERSATION_NOT_FOUND}. 없는 번호와 같은 답이다
     */
    public StopReleaseResult release(CurrentUser user, UUID publicId) {
        ConnectorAction action = actions.findByPublicId(publicId)
            .filter(found -> Objects.equals(found.userId(), user.id()))
            .filter(found -> found.handoff() != null && found.handoff().need() != null)
            .orElseThrow(() -> new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist"));
        if (action.handoff().closedAt() != null) {
            return StopReleaseResult.ALREADY_CLOSED;
        }
        Long subtaskId = subtaskExecutions.findSubtaskId(action.originExecutionId());
        if (subtaskId == null) {
            return handoffs.abandon(action, false, HandoffOutcome.UNAVAILABLE) ? StopReleaseResult.CLOSED : StopReleaseResult.ALREADY_CLOSED;
        }
        if (subtasks.stopSubtask(user.id(), subtaskId, false) == SubtaskStopResult.APPROVED_RUNNING) {
            return StopReleaseResult.APPROVED_RUNNING;
        }
        // 이미 끝난 줄이라 그만두기가 정리하지 않았으면 남은 카드만 닫는다. 이어 갈 실행이 없으므로 탭도 놓는다(넘기기 카드의 「그만할래요」 와 같다)
        handoffs.abandon(action, true, HandoffOutcome.STOPPED);
        return StopReleaseResult.SUBTASK_STOPPED;
    }


    /** 대화를 지운 트랜잭션이 커밋되면 새 스레드에서 놓는다. 띄우지 못해도 지우기는 끝난 것이고 {@link #sweepDeleted} 가 놓는다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onConversationDeleted(ConversationDeleted event) {
        try {
            background.start("deleted-conversation-release-" + event.conversationId(), () -> releaseDeleted(event.conversationId()));
        } catch (RuntimeException | Error ex) {
            log.warn("지운 대화의 넘기기를 놓는 스레드를 띄우지 못했다 conversationId={}", event.conversationId(), ex);
        }
    }


    /** 주기마다 새 스레드에서 한 번 훑는다. 실행 멈춤을 기다릴 수 있어 공용 스케줄러를 붙잡지 않는다. 앞 주기가 아직 돌면 건너뛴다. */
    @Scheduled(fixedDelayString = "${assistant.browser.sweep-interval}", initialDelayString = "${assistant.browser.sweep-interval}")
    public void sweepDeleted() {
        if (!sweeping.compareAndSet(false, true)) {
            return;
        }
        try {
            background.start("deleted-conversation-sweep", () -> {
                try {
                    sweepDeletedOnce();
                } finally {
                    sweeping.set(false);
                }
            });
        } catch (RuntimeException | Error ex) {
            sweeping.set(false);
            log.warn("지운 대화의 넘기기를 훑는 스레드를 띄우지 못했다", ex);
        }
    }


    /** 지운 대화에 남은 넘기기와 승인 대기를 다시 놓는다. 앞서 실패한 것과, 지운 뒤 끝난 실행이 새로 연 것이 남는다. */
    private void sweepDeletedOnce() {
        Set<Long> left = new LinkedHashSet<>(actions.findDeletedConversationsWithLeft());
        // 지울 때 돌던 하위 작업이 그 뒤 브라우저를 기다리며 멈췄을 수 있다
        left.addAll(subtasks.deletedConversationsWaitingBrowser());
        left.forEach(this::releaseDeleted);
    }


    /** 지운 대화에 남은 줄을 "그만둠" 으로 놓는다. 여러 번 불러도 같다. 한 줄이 실패해도 나머지는 놓는다. */
    private void releaseDeleted(Long conversationId) {
        try {
            // 결제 인증은 기다림을 먼저 끝내야 결제 줄과 묶음이 결과 모름으로 함께 남는다. 그때 새로 열리는 탭 확인 카드는 아래에서 닫는다
            for (ConnectorAction row : actions.findLeftForHuman(conversationId)) {
                if (awaitingPayment(row)) {
                    quietly(row, () -> waitingApprovals.endWaiting(row.userId(), row.publicId()));
                }
            }
            // 하위 작업의 카드를 닫기만 하면 닫기 사건이 그 하위 작업을 다시 깨운다. 먼저 그만둔다
            Set<Long> seen = new HashSet<>();
            for (ConnectorAction row : actions.findLeftForHuman(conversationId)) {
                Long subtaskId = subtaskExecutions.findSubtaskId(row.originExecutionId());
                if (subtaskId != null && seen.add(subtaskId) && !holdsPayment(row.userId(), subtaskId)) {
                    quietly(row, () -> subtasks.stopSubtask(row.userId(), subtaskId, false));
                }
            }
            // 카드 없이 브라우저를 기다리던 하위 작업도 그만둔다. 두면 자리가 났을 때 지운 대화의 브라우저를 켜고 이어 돈다
            for (DelegatedSubtask waiting : subtasks.browserWaitsOf(conversationId)) {
                if (!holdsPayment(waiting.userId(), waiting.id())) {
                    stopWaiting(waiting);
                }
            }
            for (ConnectorAction row : actions.findLeftForHuman(conversationId)) {
                quietly(row, () -> close(row));
            }
        } catch (RuntimeException ex) {
            log.warn("지운 대화에 남은 넘기기를 읽지 못했다 conversationId={}", conversationId, ex);
        }
    }


    private void stopWaiting(DelegatedSubtask waiting) {
        try {
            subtasks.stopSubtask(waiting.userId(), waiting.id(), false);
        } catch (RuntimeException ex) {
            log.warn("지운 대화의 브라우저 대기 하위 작업을 그만두지 못했다 subtaskId={}", waiting.id(), ex);
        }
    }


    private void close(ConnectorAction row) {
        if (awaitingPayment(row)) {
            // 기다림을 끝내지 못했다. 카드만 닫으면 결제 결과를 확인하는 줄과 구분되지 않으므로 열어 두고 다음 훑기가 처음부터 다시 한다
            return;
        }
        if (need(row) != null && row.handoff().closedAt() == null) {
            transactions.executeWithoutResult(status -> handoffs.abandon(row, true, HandoffOutcome.STOPPED));
        }
        if (row.status() == ActionStatus.PENDING) {
            transactions.executeWithoutResult(
                status -> approvals.refusePendingOfTask(row.userId(), List.of(row.publicId()), false, clock.instant()));
        } else if (row.status() == ActionStatus.WAITING) {
            waitingApprovals.endWaiting(row.userId(), row.publicId());
        }
    }


    /**
     * 그 하위 작업에 아직 끝나지 않은 결제 인증이 있는가. 결제 결과를 확인하는 중이면 그만두기가 확인이 끝나기 전에 결과 모름으로 끝내고, 기다림을 끝내지
     * 못했으면 그만두기가 카드만 닫을 수 있어 하위 작업을 그대로 둔다.
     */
    private boolean holdsPayment(Long userId, Long subtaskId) {
        return actions.findOwnedBySubtask(userId, subtaskId).stream()
            .anyMatch(StoppedWorkRelease::awaitingPayment);
    }


    /** 결제 인증을 기다리거나, 인증 화면이 닫혀 결제 결과를 확인하는 줄인가. */
    private static boolean awaitingPayment(ConnectorAction row) {
        return row.status() == ActionStatus.WAITING && need(row) == HandoffNeed.PAYMENT_AUTH;
    }


    private static HandoffNeed need(ConnectorAction row) {
        return row.handoff() == null ? null : row.handoff().need();
    }


    private static void quietly(ConnectorAction row, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException ex) {
            log.warn("지운 대화의 넘기기를 놓지 못했다 actionId={}", row.publicId(), ex);
        }
    }
}
