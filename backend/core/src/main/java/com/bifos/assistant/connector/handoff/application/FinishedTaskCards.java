package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.chat.conversation.application.ConversationFacts;
import com.bifos.assistant.chat.conversation.application.dto.ConversationFact;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.chat.delivery.domain.ResultDelivery;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.handoff.application.dto.FinishedTaskCard;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardBundle;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.handoff.domain.TaskActionRow;
import com.bifos.assistant.connector.handoff.infra.TaskExecutionRepository;
import com.bifos.assistant.orchestration.application.WorkViews;
import com.bifos.assistant.orchestration.application.dto.WorkSubtaskView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자의 최근 대화에서 맡긴 일 카드와 일 카드를 대화의 카드 응답과 같은 계산({@link DelegatedTaskCards})으로 읽는다. 완료한 일이 부른다
 * (docs/features/chat/todo-screen/design.md 의 「줄이 되는 것과 되지 않는 것(PR1)」).
 *
 * <p>카드 계산은 대화마다의 질의로 짜여 있어 대화마다 한 번 부른다. 질의 수는 후보 대화 수에 비례한다. 점검 대화는 사람이 없는 일이라 읽지 않는다.
 */
@Service
@RequiredArgsConstructor
public class FinishedTaskCards {
    private static final Set<TaskCardState> FINISHED = Set.of(TaskCardState.SUCCEEDED, TaskCardState.FAILED, TaskCardState.STOPPED);

    /** 후보 대화를 고르는 폭이다. 범위 첫 순간보다 이만큼 앞에 시작한 일까지 본다. 이보다 오래 걸린 맡긴 일은 빠진다. */
    static final Duration STARTED_WINDOW = Duration.ofDays(7);

    private final DelegatedTaskCards cards;
    private final TaskExecutionRepository executions;
    private final ConversationFacts conversations;
    private final WorkViews works;
    private final ResultDeliveryReads deliveries;


    /**
     * 후보 대화의 카드를 끝나지 않은 것까지 모두 준다. 범위 끝 뒤에 시작한 실행의 대화는 더 읽지 않는다.
     *
     * @param from 완료한 일 범위의 첫 순간
     * @param to 완료한 일 범위의 끝 순간(들지 않음)
     * @param moreConversations 함께 볼 대화. 그 기간에 끝난 승인 줄의 대화를 넘긴다
     */
    @Transactional(readOnly = true)
    public List<FinishedTaskCard> between(CurrentUser user, Instant from, Instant to, Collection<Long> moreConversations) {
        Set<Long> candidates = new LinkedHashSet<>(
            executions.findConversationIdsStartedBetween(user.id(), from.minus(STARTED_WINDOW), to));
        moreConversations.stream().filter(Objects::nonNull).forEach(candidates::add);
        Map<Long, ConversationFact> facts = conversations.of(user.id(), candidates);
        List<FinishedTaskCard> found = new ArrayList<>();
        for (Long conversationId : candidates) {
            ConversationFact fact = facts.get(conversationId);
            if (fact == null || fact.check()) {
                continue;
            }
            List<TaskCardBundle> bundles = cards.bundles(user, conversationId);
            Map<Long, WorkSubtaskView> workLines = new LinkedHashMap<>();
            Map<Long, ResultDelivery> workDeliveries = Map.of();
            if (bundles.stream().anyMatch(bundle -> bundle.view().workId() != null)) {
                works.of(user.id(), conversationId).forEach(line -> workLines.putIfAbsent(line.workId(), line));
                workDeliveries = deliveries.byWork(conversationId);
            }
            for (TaskCardBundle bundle : bundles) {
                found.add(bundle.view().workId() == null
                    ? task(conversationId, bundle)
                    : work(conversationId, bundle, workLines.get(bundle.view().workId()), workDeliveries.get(bundle.view().workId())));
            }
        }
        return found;
    }


    private static FinishedTaskCard task(Long conversationId, TaskCardBundle bundle) {
        TaskCardView view = bundle.view();
        boolean finished = FINISHED.contains(view.state());
        Instant finishedAt = finished
            ? Stream.of(
                bundle.members().stream().map(AgentExecution::finishedAt),
                bundle.rows().stream().map(TaskActionRow::closedAt),
                bundle.rows().stream().map(TaskActionRow::executedAt),
                bundle.rows().stream().map(TaskActionRow::decidedAt),
                acknowledgedRefusals(bundle))
                .flatMap(times -> times)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(null)
            : null;
        return new FinishedTaskCard("task:" + view.taskId(), view.taskId(), null, conversationId, view.state(), view.agent(), finishedAt,
            view.taskId(), view.answerExecutionId(), view.anchorMessageId(), view.resultExecutionId(), view.resultMessageId(),
            view.state() == TaskCardState.FAILED ? errorOf(bundle) : null, ids(bundle), approvals(bundle), pendingRefusal(view, bundle));
    }


    /** 일 카드는 결과 답 정리가 끝난 때, 결과 답이 없으면 일을 그만둔 때, 그 밖은 일이 끝난 때 끝났다. */
    private static FinishedTaskCard work(Long conversationId, TaskCardBundle bundle, WorkSubtaskView line, ResultDelivery delivery) {
        TaskCardView view = bundle.view();
        Instant finishedAt = null;
        if (FINISHED.contains(view.state())) {
            if (delivery != null && delivery.lastAttemptFinishedAt() != null) {
                finishedAt = delivery.lastAttemptFinishedAt();
            } else if (line != null) {
                finishedAt = line.workStoppedAt() != null ? line.workStoppedAt() : line.workFinishedAt();
            }
            // 실행하지 못한 승인을 사람이 확인했으면 그 확인까지 끝난 뒤다(work-tree 설계 「맡긴 일 카드 안의 실행하지 못한 승인」)
            Instant base = finishedAt;
            finishedAt = acknowledgedRefusals(bundle).filter(Objects::nonNull)
                .filter(at -> base == null || at.isAfter(base))
                .max(Comparator.naturalOrder())
                .orElse(base);
        }
        // 실행 전에 그만두거나 시작하지 못하고 끝난 일은 하위 작업 실행이 없다. 그때는 일을 맡긴 실행으로 사람이 있는 일인지 본다.
        Long anchor = !bundle.members().isEmpty() ? bundle.members().getFirst().id() : line == null ? null : line.originExecutionId();
        return new FinishedTaskCard("work:" + view.workId(), null, view.workId(), conversationId, view.state(), view.agent(), finishedAt,
            anchor, view.answerExecutionId(), view.anchorMessageId(), view.resultExecutionId(), view.resultMessageId(), null, ids(bundle),
            approvals(bundle), pendingRefusal(view, bundle));
    }


    /** 카드 안의 실행하지 못한 승인을 사람이 확인한 시각이다. */
    private static Stream<Instant> acknowledgedRefusals(TaskCardBundle bundle) {
        return bundle.rows().stream()
            .filter(row -> ConnectorAction.unexecuted(row.status(), row.errorCode()))
            .map(TaskActionRow::acknowledgedAt);
    }


    /**
     * 카드 안에 사람이 아직 확인하지 않은 실행하지 못한 승인이 남았는가. 남았으면 끝난 카드도 사람 차례라 완료한 일에 없다. 그만둔 카드는 사람이 일을 접은
     * 것이라 다시 시도할 차례가 아니어서 늘 거짓이고, 완료한 일의 그만둠에 든다(work-tree 설계 「대기에서 빠지는 길」 끝 줄).
     */
    private static boolean pendingRefusal(TaskCardView view, TaskCardBundle bundle) {
        return view.state() != TaskCardState.STOPPED && bundle.rows().stream()
            .anyMatch(row -> ConnectorAction.unexecuted(row.status(), row.errorCode()) && row.acknowledgedAt() == null);
    }


    /** 이어 간 turn 이 있으면 가장 늦게 시작한 turn 의 루트, 없으면 기준 실행의 오류 코드다. 카드 상태를 정한 실행과 같다. */
    private static String errorOf(TaskCardBundle bundle) {
        Long taskId = bundle.view().taskId();
        return bundle.members().stream()
            .filter(execution -> execution.parentExecutionId() == null && !execution.id().equals(taskId))
            .max(Comparator.comparing(AgentExecution::startedAt).thenComparing(AgentExecution::id))
            .or(() -> bundle.members().stream().filter(execution -> execution.id().equals(taskId)).findFirst())
            .map(AgentExecution::errorCode)
            .orElse(null);
    }


    private static Set<Long> ids(TaskCardBundle bundle) {
        return bundle.members().stream().map(AgentExecution::id).collect(Collectors.toSet());
    }


    private static Set<UUID> approvals(TaskCardBundle bundle) {
        return bundle.rows().stream().filter(TaskActionRow::approval).map(TaskActionRow::publicId).collect(Collectors.toSet());
    }
}
