package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskStopResult;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.chat.turn.application.port.OpenWorksSource;
import com.bifos.assistant.chat.turn.application.dto.OpenWork;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.handoff.application.dto.TaskStopResult;
import com.bifos.assistant.connector.handoff.application.dto.TaskStopTarget;
import com.bifos.assistant.connector.handoff.application.dto.TaskStopView;
import com.bifos.assistant.connector.handoff.domain.TaskActionRow;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.handoff.infra.TaskExecutionRepository;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 맡긴 일 카드 하나를 그만둔다(single-chat-ui spec REQ9). 순서와 답은 {@code docs/features/chat/single-chat-ui/design.md} 의 「그만두기(PR4)」 가
 * 갖는다.
 *
 * <p>한 트랜잭션 안에서 사용자 줄과 카드의 기준 실행 줄을 잠그고 카드를 다시 만든 뒤, 기다리는 승인을 거절하고 열린 넘기기를 닫는다. 실행은 커밋한 뒤에 멈춘다.
 * 그 카드의 실행과 그 아래, 「다 했어요」 로 이어 간 turn 만 멈추고 같은 turn 의 다른 카드는 건드리지 않는다.
 *
 * <p>두 창의 그만두기는 기준 실행 줄의 잠금이 순서를 정한다. 앞 요청이 커밋한 뒤 멈춤이 끝나기 전에 들어온 뒤 요청을 알아보려고, 멈추는 중인 카드
 * 번호를 이 프로세스 안에 잠깐 둔다. 이 표시는 Control Plane 이 한 대일 때만 맞는 보조 장치다. 여러 대로 늘리면 다시 본다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DelegatedTaskStop implements OpenWorksSource {
    private static final String TASK_KEY = "task:";
    private static final String WORK_KEY = "work:";

    private final DelegatedTaskCards cards;
    private final SubtaskScheduler subtasks;
    private final TaskExecutionRepository executions;
    private final ConnectorHandoffRepository handoffRows;
    private final ConnectorHandoffs handoffs;
    private final ConnectorActionService approvals;
    private final AgentDelegationService delegations;
    private final ChatService chat;
    private final TransactionTemplate transactions;
    private final AppUserRepository users;
    private final Clock clock;

    /** 멈추는 중인 카드의 기준 실행 번호다. 잠금 안에서 넣고 멈춤이 끝나면 뺀다. */
    private final Set<Long> stopping = ConcurrentHashMap.newKeySet();


    /**
     * 주인의 대화에 있는 카드 하나를 그만둔다. 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다.
     *
     * @throws ApiException 그 대화의 카드가 아니면 {@code CONVERSATION_NOT_FOUND}. 남의 대화 경로와 같은 응답이다
     */
    public TaskStopView stop(CurrentUser user, Long conversationId, Long taskId) {
        boolean[] marked = {false};
        Decision decision;
        try {
            decision = transactions.execute(status -> decide(user, conversationId, taskId, marked));
        } catch (RuntimeException ex) {
            // 표시를 넣은 뒤 커밋이 실패했으면 이 요청이 넣은 표시만 뺀다.
            if (marked[0]) {
                stopping.remove(taskId);
            }
            throw ex;
        }
        if (decision.result() != TaskStopResult.STOPPED) {
            return new TaskStopView(decision.result(), decision.card());
        }
        if (!marked[0]) {
            // 멈출 실행이 없는 카드다. 승인과 넘기기를 닫아 이미 그만둠이 됐다.
            return new TaskStopView(TaskStopResult.STOPPED, reread(user, conversationId, taskId));
        }
        try {
            decision.task().delegations().forEach(delegations::stopSubtree);
            decision.task().turns().forEach(rootId -> stopTurn(user, rootId));
            // 커밋한 뒤 멈추기까지 그 실행이 새로 낸 승인과 넘기기를 닫는다. 이미 멈췄으므로 도는 승인이 있어도 되돌리지 않는다.
            transactions.executeWithoutResult(status -> {
                users.findByIdForUpdate(user.id());
                cards.task(user, conversationId, taskId).ifPresent(task -> close(user, task.rows(), false));
            });
        } finally {
            stopping.remove(taskId);
        }
        return new TaskStopView(TaskStopResult.STOPPED, reread(user, conversationId, taskId));
    }


    /**
     * 이 대화의 끝나지 않은 일 카드다(mid-turn-message 설계 「맡긴 일 구역」). 그만두면 지금 도는 turn 까지 멈추는 카드는 뺀다. 그 카드를 그만두면 「그 일만
     * 그만두고 지금 답은 계속한다」 가 깨진다(설계 DECISION15).
     */
    @Override
    public List<OpenWork> openWorks(CurrentUser owner, Long conversationId, Long currentRootExecutionId) {
        return transactions.execute(status -> cards.cards(owner, conversationId).cards().stream()
            .filter(card -> card.state() == TaskCardState.RUNNING || card.state() == TaskCardState.NEEDS_ACTION)
            .filter(card -> card.workId() != null || !stopsTurn(owner, conversationId, card.taskId(), currentRootExecutionId))
            .map(DelegatedTaskStop::openWorkOf)
            .toList());
    }


    private boolean stopsTurn(CurrentUser owner, Long conversationId, Long taskId, Long rootExecutionId) {
        return rootExecutionId != null && cards.task(owner, conversationId, taskId)
            .map(task -> task.turns().contains(rootExecutionId))
            .orElse(false);
    }


    private static OpenWork openWorkOf(TaskCardView card) {
        String key = card.workId() != null ? WORK_KEY + card.workId() : TASK_KEY + card.taskId();
        String title = card.workTitle() != null ? card.workTitle() : card.title();
        List<OpenWork.Line> lines = card.subtasks().stream()
            .map(line -> new OpenWork.Line(line.name(), line.state() == null ? null : line.state().name()))
            .toList();
        return new OpenWork(key, title, card.state().name(), lines);
    }


    /** 카드 열쇠의 종류에 따라 줄 그만두기나 일 그만두기를 부른다. 화면의 두 그만두기 단추와 같은 길이되, 비서가 글을 보고 멈추는 것이라 보낸 결제의 결과가 정해지지 않은 일은 멈추지 않는다(설계 DECISION15). */
    @Override
    public boolean stop(CurrentUser owner, Long conversationId, String cardKey) {
        if (cardKey == null) {
            return false;
        }
        try {
            if (cardKey.startsWith(TASK_KEY)) {
                return stop(owner, conversationId, Long.valueOf(cardKey.substring(TASK_KEY.length()))).result() == TaskStopResult.STOPPED;
            }
            if (cardKey.startsWith(WORK_KEY)) {
                Long workId = Long.valueOf(cardKey.substring(WORK_KEY.length()));
                return subtasks.stopWorkByAssistant(owner.id(), conversationId, workId) == SubtaskStopResult.STOPPED;
            }
        } catch (NumberFormatException ex) {
            return false;
        }
        return false;
    }


    private TaskCardView reread(CurrentUser user, Long conversationId, Long taskId) {
        return transactions.execute(status -> cards.task(user, conversationId, taskId).map(TaskStopTarget::card).orElse(null));
    }


    /** @param marked 멈추는 중 표시를 이 요청이 넣었으면 첫 칸이 참이 된다 */
    private Decision decide(CurrentUser user, Long conversationId, Long taskId, boolean[] marked) {
        // 결제 묶음까지 닫을 수 있어 결제 전이와 같은 순서로 사용자 줄을 먼저 잠근다. 나중에 잠그면 승인과 서로 기다릴 수 있다
        users.findByIdForUpdate(user.id());
        executions.lockById(taskId)
            .filter(anchor -> Objects.equals(anchor.userId(), user.id()) && Objects.equals(anchor.conversationId(), conversationId))
            .orElseThrow(DelegatedTaskStop::notFound);
        TaskStopTarget task = cards.task(user, conversationId, taskId).orElseThrow(DelegatedTaskStop::notFound);
        TaskCardState state = task.card().state();
        boolean ended = state == TaskCardState.SUCCEEDED || state == TaskCardState.FAILED || state == TaskCardState.STOPPED;
        if (ended || stopping.contains(taskId)) {
            return Decision.of(TaskStopResult.ALREADY_ENDED, task);
        }
        int closed = close(user, task.rows(), true);
        if (closed < 0) {
            return Decision.of(TaskStopResult.APPROVED_RUNNING, task);
        }
        boolean running = task.running();
        if (closed == 0 && !running) {
            return Decision.of(TaskStopResult.ALREADY_ENDED, task);
        }
        if (running) {
            marked[0] = stopping.add(taskId);
        }
        return new Decision(TaskStopResult.STOPPED, task.card(), task);
    }


    /**
     * 카드의 기다리는 승인을 거절하고 열린 넘기기를 닫는다. 트랜잭션 안에서 부른다.
     *
     * @return 바꾼 줄 수. {@code refuseIfExecuting} 이고 도는 승인이 있으면 아무것도 바꾸지 않고 -1
     */
    private int close(CurrentUser user, List<TaskActionRow> rows, boolean refuseIfExecuting) {
        Collection<UUID> approvalIds = rows.stream()
            .filter(TaskActionRow::approval)
            .map(TaskActionRow::publicId)
            .toList();
        int refused = approvals.refusePendingOfTask(user.id(), approvalIds, refuseIfExecuting, clock.instant());
        if (refused < 0) {
            return -1;
        }
        int closed = 0;
        for (TaskActionRow row : rows) {
            if (row.outcome() == HandoffOutcome.AWAITING_READY) {
                // 연결은 마쳤고 준비가 끝나기를 기다리던 일이다. 그만두면 준비가 끝나도 이어 가지 않는다
                closed += handoffRows.findByPublicId(row.publicId()).filter(action -> Objects.equals(action.userId(), user.id()))
                    .filter(action -> handoffs.endWaiting(action, HandoffOutcome.STOPPED)).isPresent() ? 1 : 0;
                continue;
            }
            if (!row.openHandoff()) {
                continue;
            }
            // 그만두기는 이어 가는 글을 보내지 않으므로 남긴 탭을 놓을 쪽이 없다. 닫으면서 함께 놓는다.
            boolean done = handoffRows.findByPublicId(row.publicId())
                .filter(action -> Objects.equals(action.userId(), user.id()))
                .map(action -> handoffs.abandon(action, true, HandoffOutcome.STOPPED))
                .orElse(false);
            closed += done ? 1 : 0;
        }
        return refused + closed;
    }


    /** 「다 했어요」 로 이어 간 turn 을 사용자의 중지와 같은 길로 멈춘다. 이미 끝났거나 이 서버가 돌리지 않으면 로그만 남긴다. */
    private void stopTurn(CurrentUser user, Long rootId) {
        try {
            chat.stop(user, rootId);
        } catch (ApiException ex) {
            log.info("그만둔 카드의 이어 간 turn 을 멈추지 못했다 executionId={} code={}", rootId, ex.code());
        }
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist");
    }


    /** 잠금 안의 판정이다. {@code task} 는 멈출 것을 담는다. */
    private record Decision(TaskStopResult result, TaskCardView card, TaskStopTarget task) {
        static Decision of(TaskStopResult result, TaskStopTarget task) {
            return new Decision(result, task.card(), task);
        }
    }

}
