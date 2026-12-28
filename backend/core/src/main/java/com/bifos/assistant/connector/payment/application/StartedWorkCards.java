package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.delivery.application.dto.DelegationTurn;
import com.bifos.assistant.chat.delivery.domain.ResultDelivery;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryStatus;
import com.bifos.assistant.chat.reply.application.OpenAsks;
import com.bifos.assistant.chat.reply.application.dto.OpenAsk;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.handoff.domain.TaskActionRow;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.handoff.infra.TaskExecutionRepository;
import com.bifos.assistant.followup.application.dto.StartedWork;
import com.bifos.assistant.followup.application.port.StartedWorkStates;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.work.application.dto.WorkPlanView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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
 * 할 일의 「지금 하기」 와 「다르게 하기」 로 시작한 일이 남았는지 카드 화면과 같은 판정으로 읽는다(docs/features/connectors/card-statement/design.md 의 「두 번 누르기 막기」).
 *
 * <p>시작한 실행의 트리에서 출발해, 카드를 마친 뒤 이어 간 turn 과 맡긴 일의 결과를 전한 답까지 따라간다. 로그인을 마친 뒤 서버가 이어 간 turn 은 원래 질문을
 * 물려받아 시작한 루트에 이미 든다. 결과를 전한 답에는 질문이 없어 전달 기록으로 찾고, 그 답의 카드에서 이어 간 turn 도 질문이 없어 카드를 닫은 뒤 처음 시작한 루트로 찾는다.
 * 답의 선택 카드에 사용자가 답해 연 turn 은 새 질문을 가지므로, 그 카드에 답한 글({@link OpenAsks#repliesTo})로 찾는다. 새 상태를 저장하지 않으므로 카드가 만료되거나 닫히면 바로 풀린다.
 */
@Component
@RequiredArgsConstructor
public class StartedWorkCards implements StartedWorkStates {

    private final DelegatedTaskCards cards;
    private final ConnectorHandoffRepository actions;
    private final TaskExecutionRepository turnRoots;
    private final AgentExecutionRepository executions;
    private final DelegatedSubtaskRepository subtasks;
    private final ResultDeliveryReads deliveries;
    private final ResultDeliveryRecorder deliveryTurns;
    private final OpenAsks openAsks;
    private final ChatMessageRepository messages;
    private final TurnCancellation turns;


    /** 시작마다 따로 따라가되, 한 걸음에 필요한 줄은 모든 시작의 것을 한 번에 읽는다. 목록에 할 일이 늘어도 조회 수는 걸음 수만큼만 는다. */
    @Override
    @Transactional(readOnly = true)
    public Set<Long> unfinished(CurrentUser user, Long conversationId, Collection<StartedWork> works) {
        if (works.isEmpty()) {
            return Set.of();
        }
        Room room = roomOf(user, conversationId);
        List<Trace> traces = works.stream().map(Trace::new).toList();
        List<Trace> moving = traces.stream().filter(trace -> !trace.next.isEmpty()).toList();
        while (!moving.isEmpty()) {
            Step step = stepOf(room, moving);
            moving.forEach(trace -> trace.left = left(room, step, trace));
            moving = moving.stream().filter(trace -> !trace.left && !trace.next.isEmpty()).toList();
        }
        List<Trace> ended = traces.stream().filter(trace -> !trace.left).toList();
        Set<Long> asking = asking(conversationId, ended.stream().flatMap(trace -> trace.seen.stream()).collect(Collectors.toSet()));
        ended.forEach(trace -> trace.left = queued(room.lines(), room.views(), trace.questions, trace.seen) || !Collections.disjoint(asking, trace.seen));
        return traces.stream().filter(trace -> trace.left).map(trace -> trace.start).collect(Collectors.toSet());
    }


    private Room roomOf(CurrentUser user, Long conversationId) {
        return new Room(user.id(), conversationId, actions.findTaskRows(user.id(), conversationId), cards.cards(user, conversationId).cards(),
            subtasks.findByUserIdAndConversationIdOrderByWorkIdAscSeqAsc(user.id(), conversationId), deliveries.byWork(conversationId),
            deliveryTurns.delegationTurns(conversationId), Set.copyOf(subtasks.findUndeliveredWorkIds(conversationId)));
    }


    /** 이번 걸음에서 볼 루트들의 트리와, 거기서 다음 루트를 찾을 줄을 한 번에 읽는다. */
    private Step stepOf(Room room, List<Trace> moving) {
        Set<Long> roots = moving.stream().flatMap(trace -> trace.next.stream()).collect(Collectors.toSet());
        Map<Long, List<AgentExecution>> trees = new HashMap<>();
        executions.findAllById(roots).forEach(run -> trees.computeIfAbsent(run.id(), ignored -> new ArrayList<>()).add(run));
        executions.findByRootExecutionIdIn(roots).forEach(run -> trees.computeIfAbsent(run.rootExecutionId(), ignored -> new ArrayList<>()).add(run));
        Set<Long> ids = trees.values().stream().flatMap(List::stream).map(AgentExecution::id).collect(Collectors.toSet());

        Map<Long, Set<Long>> replies = openAsks.repliesByExecution(room.conversationId(), ids);
        Set<Long> replyIds = replies.values().stream().flatMap(Set::stream).collect(Collectors.toSet());
        Map<Long, List<AgentExecution>> replyRuns = replyIds.isEmpty() ? Map.of()
            : executions.findByConversationIdAndQuestionMessageIdIn(room.conversationId(), replyIds).stream()
                .collect(Collectors.groupingBy(AgentExecution::questionMessageId));

        Set<Long> questions = Stream.concat(replyIds.stream(), moving.stream().flatMap(trace -> trace.questions.stream())).collect(Collectors.toSet());
        Set<Long> answered = answered(room, ids, works(room, ids, questions), workIds(room, ids, questions));
        Map<Long, Long> answerRoots = answered.isEmpty() ? Map.of()
            : executions.findAllById(answered).stream().collect(Collectors.toMap(AgentExecution::id, AgentExecution::treeRootId));

        // 카드를 닫은 뒤 처음 시작한 turn 은 가장 먼저 닫은 카드의 때부터 읽어 두고 카드마다 고른다
        List<AgentExecution> later = room.rows().stream()
            .filter(row -> ids.contains(row.originExecutionId()) && HandoffOutcome.continues(row.outcome()))
            .map(TaskActionRow::closedAt).min(Comparator.naturalOrder())
            .map(since -> turnRoots.findByUserIdAndConversationIdAndParentExecutionIdIsNullAndStartedAtGreaterThanEqualOrderByStartedAtAscIdAsc(
                room.userId(), room.conversationId(), since))
            .orElse(List.of());
        return new Step(trees, replies, replyRuns, answerRoots, later);
    }


    /** 그 시작이 이번 걸음의 루트에 남긴 일이 있으면 참이다. 없으면 이어 간 루트를 다음 걸음에 볼 것으로 적는다. */
    private boolean left(Room room, Step step, Trace trace) {
        List<Long> roots = List.copyOf(trace.next);
        trace.next.clear();
        for (Long root : roots) {
            List<AgentExecution> tree = step.trees().getOrDefault(root, List.of());
            Set<Long> ids = tree.stream().map(AgentExecution::id).collect(Collectors.toSet());
            trace.seen.addAll(ids);
            List<TaskActionRow> its = room.rows().stream().filter(row -> ids.contains(row.originExecutionId())).toList();
            List<TaskCardView> works = works(room, ids, trace.questions);
            if (tree.stream().anyMatch(run -> run.status() == ExecutionStatus.RUNNING)
                || its.stream().anyMatch(row -> row.openHandoff() || row.shownApproval())
                || works.stream().anyMatch(StartedWorkCards::open)) {
                return true;
            }
            Set<Long> workIds = workIds(room, ids, trace.questions);
            if (workIds.stream().anyMatch(workId -> delivering(room.byWork().get(workId), room.undelivered().contains(workId)))) {
                return true;
            }
            // 하위 작업의 카드는 그 하위 작업이 이어 간다. 답의 카드만 새 turn 을 연다
            Set<Long> answers = tree.stream().filter(run -> run.subtaskId() == null).map(AgentExecution::id).collect(Collectors.toSet());
            for (TaskActionRow done : its.stream().filter(row -> HandoffOutcome.continues(row.outcome()) && answers.contains(row.originExecutionId())).toList()) {
                Optional<Long> continued = continued(step.later(), root, done);
                if (continued.isEmpty() && turns.findByConversation(room.conversationId()).isPresent()) {
                    // 카드를 닫고 이어 가는 turn 의 실행 줄을 만들기 전일 수 있다
                    return true;
                }
                continued.ifPresent(trace::follow);
            }
            answered(room, ids, works, workIds).stream().map(step.answerRoots()::get).filter(Objects::nonNull).forEach(trace::follow);
            for (Long reply : ids.stream().flatMap(id -> step.replies().getOrDefault(id, Set.of()).stream()).distinct().filter(trace.questions::add).toList()) {
                List<AgentExecution> runs = step.replyRuns().getOrDefault(reply, List.of());
                if (runs.isEmpty() && turns.findByConversation(room.conversationId()).isPresent()) {
                    // 카드에 답한 글을 남기고 실행 줄을 만들기 전일 수 있다
                    return true;
                }
                runs.stream().map(AgentExecution::treeRootId).forEach(trace::follow);
            }
        }
        return false;
    }


    private static List<TaskCardView> works(Room room, Set<Long> executionIds, Set<Long> questionMessageIds) {
        return room.views().stream().filter(card -> from(card, executionIds, questionMessageIds)).toList();
    }


    private static Set<Long> workIds(Room room, Set<Long> executionIds, Set<Long> questionMessageIds) {
        return room.lines().stream()
            .filter(line -> executionIds.contains(line.originExecutionId()) || questionMessageIds.contains(line.questionMessageId()))
            .map(DelegatedSubtask::workId).collect(Collectors.toSet());
    }


    /** 그 일들의 결과를 전한 답이다. 카드는 성공한 일에만 결과 답을 적고, 빨리 끝난 일은 카드가 없다. 실패한 일의 답도 새 일을 맡기므로 전달 기록에서 찾는다. */
    private static Set<Long> answered(Room room, Set<Long> executionIds, List<TaskCardView> works, Set<Long> workIds) {
        return Stream.of(
            works.stream().map(TaskCardView::resultExecutionId),
            workIds.stream().map(room.byWork()::get).filter(Objects::nonNull).map(ResultDelivery::lastAttemptExecutionId),
            executionIds.stream().map(room.byDelegation()::get).filter(Objects::nonNull).map(DelegationTurn::executionId))
            .flatMap(found -> found).filter(Objects::nonNull).collect(Collectors.toSet());
    }


    /** 그 실행이나 시작 글, 선택 카드에 답한 글이 만든 카드인가. */
    private static boolean from(TaskCardView card, Set<Long> executionIds, Set<Long> questionMessageIds) {
        return executionIds.contains(card.answerExecutionId()) || executionIds.contains(card.taskId())
            || questionMessageIds.contains(card.anchorMessageId());
    }


    /** 진행 중이거나 사람 차례이거나 시작을 기다리는 계획 카드인가. 시간이 지났거나 접은 카드는 아니다. */
    private static boolean open(TaskCardView card) {
        return switch (card.state()) {
            case NEEDS_ACTION, RUNNING -> true;
            case PLAN -> card.plan().state() == WorkPlanView.State.PLANNED;
            case SUCCEEDED, FAILED, STOPPED, TIMED_OUT, DEFERRED -> false;
        };
    }


    /** 그 일의 결과를 전하는 답이 남았는가. 실패하거나 멈춘 전달은 끝난 것이다. */
    private static boolean delivering(ResultDelivery delivery, boolean undelivered) {
        return delivery == null ? undelivered : delivery.status() == DeliveryStatus.DELIVERING;
    }


    /**
     * 카드를 닫은 뒤 처음 시작한 turn 의 루트다. 이미 따라간 루트여도 그대로 돌려준다. 건너뛰고 다음 루트를 고르면 사용자가 그 뒤에 한 관계없는 질문을 이어 간 일로 본다.
     */
    private static Optional<Long> continued(List<AgentExecution> later, Long root, TaskActionRow done) {
        return later.stream()
            .filter(run -> !run.startedAt().isBefore(done.closedAt()) && run.id() > root && run.retryOfExecutionId() == null)
            .map(AgentExecution::id)
            .findFirst();
    }


    /** 맡긴 지 얼마 안 돼 카드가 아직 없는 일에 끝나지 않은 하위 작업이 있는가. 카드가 있는 일과 시작 전 계획은 만료까지 보는 카드 상태로 이미 정했다. */
    private static boolean queued(List<DelegatedSubtask> lines, List<TaskCardView> views, Set<Long> questionMessageIds,
        Set<Long> executionIds) {
        Set<Long> shown = views.stream().map(TaskCardView::workId).filter(Objects::nonNull).collect(Collectors.toSet());
        return lines.stream()
            .filter(line -> !line.status().terminal() && line.status() != SubtaskStatus.PLANNED && !shown.contains(line.workId()))
            .anyMatch(line -> executionIds.contains(line.originExecutionId()) || questionMessageIds.contains(line.questionMessageId()));
    }


    /** 그 답들 가운데 선택 카드가 사용자의 답을 기다리는 것이다. 만료가 없는 카드라 그 뒤에 다른 글을 보냈으면 지나간 것으로 본다. */
    private Set<Long> asking(Long conversationId, Set<Long> executionIds) {
        if (executionIds.isEmpty()) {
            return Set.of();
        }
        long lastSaid = messages.findByConversationIdAndRoleOrderByIdDesc(conversationId, MessageRole.USER, PageRequest.of(0, 1)).stream()
            .mapToLong(ChatMessage::id)
            .findFirst()
            .orElse(0L);
        return openAsks.of(conversationId, executionIds).stream().filter(ask -> ask.messageId() > lastSaid).map(OpenAsk::executionId)
            .collect(Collectors.toSet());
    }


    /** 한 대화에서 모든 시작이 함께 보는 줄이다. */
    private record Room(Long userId, Long conversationId, List<TaskActionRow> rows, List<TaskCardView> views, List<DelegatedSubtask> lines,
        Map<Long, ResultDelivery> byWork, Map<Long, DelegationTurn> byDelegation, Set<Long> undelivered) {
    }

    /**
     * 한 걸음에서 읽은 줄이다.
     *
     * @param trees 루트마다 자신과 자손 실행
     * @param replies 답을 남긴 실행마다 그 선택 카드에 답한 글
     * @param replyRuns 그 글마다 시작한 실행
     * @param answerRoots 결과를 전한 답마다 그 루트
     * @param later 카드를 닫은 뒤 시작한 루트. 시작한 순서다
     */
    private record Step(Map<Long, List<AgentExecution>> trees, Map<Long, Set<Long>> replies, Map<Long, List<AgentExecution>> replyRuns,
        Map<Long, Long> answerRoots, List<AgentExecution> later) {
    }

    /** 시작 하나를 따라가는 자리다. */
    private static final class Trace {
        private final Long start;
        private final Set<Long> roots;
        private final Set<Long> questions;
        private final Set<Long> seen = new HashSet<>();
        private final List<Long> next;
        private boolean left;


        private Trace(StartedWork work) {
            this.start = work.questionMessageId();
            this.roots = new HashSet<>(work.rootExecutionIds());
            this.questions = new HashSet<>(Set.of(work.questionMessageId()));
            this.next = new ArrayList<>(work.rootExecutionIds());
        }


        /** 처음 보는 루트면 다음 걸음에 본다. */
        private void follow(Long root) {
            if (roots.add(root)) {
                next.add(root);
            }
        }
    }
}
