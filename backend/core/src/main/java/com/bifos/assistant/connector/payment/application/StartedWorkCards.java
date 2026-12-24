package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.reply.application.OpenAsks;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.handoff.domain.TaskActionRow;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.handoff.infra.TaskExecutionRepository;
import com.bifos.assistant.followup.application.port.StartedWorkStates;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.plan.application.dto.WorkPlanView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 할 일의 「지금 하기」 로 시작한 일이 남았는지 카드 화면과 같은 판정으로 읽는다(docs/features/connectors/card-statement/design.md 의 「두 번 누르기 막기」).
 *
 * <p>시작한 실행의 트리에서 출발해, 카드를 마친 뒤 이어 간 turn 과 맡긴 일의 결과를 전한 답까지 따라간다. 이어 간 turn 은 사용자 질문이 없어
 * {@link DelegatedTaskCards} 처럼 카드를 닫은 뒤 처음 시작한 루트로 찾는다. 새 상태를 저장하지 않으므로 카드가 만료되거나 닫히면 바로 풀린다.
 */
@Component
@RequiredArgsConstructor
public class StartedWorkCards implements StartedWorkStates {

    private final DelegatedTaskCards cards;
    private final ConnectorHandoffRepository actions;
    private final TaskExecutionRepository turnRoots;
    private final AgentExecutionRepository executions;
    private final DelegatedSubtaskRepository subtasks;
    private final OpenAsks openAsks;
    private final ChatMessageRepository messages;
    private final TurnCancellation turns;


    @Override
    @Transactional(readOnly = true)
    public boolean unfinished(CurrentUser user, Long conversationId, Long questionMessageId, Collection<Long> rootExecutionIds) {
        List<TaskActionRow> rows = actions.findTaskRows(user.id(), conversationId);
        List<TaskCardView> views = cards.cards(user, conversationId).cards();
        Set<Long> roots = new HashSet<>(rootExecutionIds);
        Deque<Long> next = new ArrayDeque<>(roots);
        Set<Long> seen = new HashSet<>();
        while (!next.isEmpty()) {
            Long root = next.poll();
            List<AgentExecution> tree = Stream.concat(executions.findById(root).stream(), executions.findByRootExecutionId(root).stream()).toList();
            Set<Long> ids = tree.stream().map(AgentExecution::id).collect(Collectors.toSet());
            seen.addAll(ids);
            List<TaskActionRow> its = rows.stream().filter(row -> ids.contains(row.originExecutionId())).toList();
            List<TaskCardView> works = views.stream().filter(card -> from(card, ids, questionMessageId)).toList();
            if (tree.stream().anyMatch(run -> run.status() == ExecutionStatus.RUNNING)
                || its.stream().anyMatch(row -> row.openHandoff() || row.shownApproval())
                || works.stream().anyMatch(StartedWorkCards::open)) {
                return true;
            }
            // 하위 작업의 카드는 그 하위 작업이 이어 간다. 답의 카드만 새 turn 을 연다
            Set<Long> answers = tree.stream().filter(run -> run.subtaskId() == null).map(AgentExecution::id).collect(Collectors.toSet());
            for (TaskActionRow done : its.stream().filter(row -> row.outcome() == HandoffOutcome.DONE && answers.contains(row.originExecutionId())).toList()) {
                Optional<Long> continued = continued(user.id(), conversationId, root, done, roots);
                if (continued.isEmpty() && turns.findByConversation(conversationId).isPresent()) {
                    // 카드를 닫고 이어 가는 turn 의 실행 줄을 만들기 전일 수 있다
                    return true;
                }
                continued.filter(roots::add).ifPresent(next::add);
            }
            executions.findAllById(works.stream().map(TaskCardView::resultExecutionId).filter(Objects::nonNull).toList()).stream()
                .map(AgentExecution::treeRootId)
                .filter(roots::add)
                .forEach(next::add);
        }
        return queued(conversationId, questionMessageId, seen) || asking(conversationId, seen);
    }


    /** 그 실행이나 시작 글이 만든 카드인가. */
    private static boolean from(TaskCardView card, Set<Long> executionIds, Long questionMessageId) {
        return executionIds.contains(card.answerExecutionId()) || executionIds.contains(card.taskId())
            || questionMessageId.equals(card.anchorMessageId());
    }


    /** 진행 중이거나 사람 차례이거나 시작을 기다리는 계획 카드인가. 시간이 지났거나 접은 카드는 아니다. */
    private static boolean open(TaskCardView card) {
        return switch (card.state()) {
            case NEEDS_ACTION, RUNNING -> true;
            case PLAN -> card.plan().state() == WorkPlanView.State.PLANNED || card.plan().state() == WorkPlanView.State.STARTING;
            case SUCCEEDED, FAILED, STOPPED, TIMED_OUT, DEFERRED -> false;
        };
    }


    /** 카드를 닫은 뒤 처음 시작한 turn 의 루트다. */
    private Optional<Long> continued(Long userId, Long conversationId, Long root, TaskActionRow done, Set<Long> taken) {
        return turnRoots.findByUserIdAndConversationIdAndParentExecutionIdIsNullAndStartedAtGreaterThanEqualOrderByStartedAtAscIdAsc(
            userId, conversationId, done.closedAt()).stream()
            .filter(run -> run.id() > root && run.retryOfExecutionId() == null && !taken.contains(run.id()))
            .map(AgentExecution::id)
            .findFirst();
    }


    /** 맡긴 지 얼마 안 돼 카드가 아직 없는 하위 작업이 차례를 기다리거나 도는가. */
    private boolean queued(Long conversationId, Long questionMessageId, Set<Long> executionIds) {
        return subtasks.findByConversationIdAndWorkFinishedAtIsNullAndWorkStoppedAtIsNull(conversationId).stream()
            .filter(row -> row.status() == SubtaskStatus.WAITING || row.status() == SubtaskStatus.RUNNING)
            .anyMatch(row -> executionIds.contains(row.originExecutionId()) || questionMessageId.equals(row.questionMessageId()));
    }


    /** 그 답들의 선택 카드가 사용자의 답을 기다리는가. 만료가 없는 카드라 그 뒤에 다른 글을 보냈으면 지나간 것으로 본다. */
    private boolean asking(Long conversationId, Set<Long> executionIds) {
        long lastSaid = messages.findByConversationIdAndRoleOrderByIdDesc(conversationId, MessageRole.USER, PageRequest.of(0, 1)).stream()
            .mapToLong(ChatMessage::id)
            .findFirst()
            .orElse(0L);
        return openAsks.of(conversationId, executionIds).stream().anyMatch(ask -> ask.messageId() > lastSaid);
    }
}
