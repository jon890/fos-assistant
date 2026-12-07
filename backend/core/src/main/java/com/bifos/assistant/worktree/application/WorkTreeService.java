package com.bifos.assistant.worktree.application;

import com.bifos.assistant.chat.conversation.application.ConversationFacts;
import com.bifos.assistant.chat.conversation.application.dto.ConversationFact;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.reply.application.OpenAsks;
import com.bifos.assistant.chat.reply.application.dto.OpenAsk;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.connector.approval.application.WaitingApprovals;
import com.bifos.assistant.connector.approval.application.dto.WaitingApproval;
import com.bifos.assistant.connector.handoff.application.FinishedTaskCards;
import com.bifos.assistant.connector.handoff.application.dto.FinishedTaskCard;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardRow;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.application.ExecutionAgentQuery;
import com.bifos.assistant.worktree.application.dto.WorkTreeView;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 한 사용자의 대기와 진행 중 작업을 지금 기록(맡긴 일 카드, 기다리는 승인 줄과 넘기기, 열린 할 일, 기본 대화의 답하지 않은 선택 카드)에서 만든다. 저장하지 않고 읽기만
 * 한다(docs/features/agent/work-tree/design.md, 스펙 DECISION2, DECISION8). 완료 열은 완료한 일({@code finishedwork})이 준다.
 *
 * <p>원본 하나가 실패하면 응답 전체가 실패한다. 일부만 보이면 기다리는 일이 조용히 빠진 것처럼 보이기 때문이다. 읽기 전용 트랜잭션 하나에서 읽되 원본마다 따로
 * 읽는다. 읽는 사이에 바뀐 것은 다음 읽기에 나온다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WorkTreeService {
    /** 답의 선택 카드가 대기 작업으로 남는 시간이다. 화면에서 하루 동안 열려 누를 수 있는 카드와 같다(work-tree 설계 「답의 선택 카드」). */
    static final Duration ASK_WINDOW = Duration.ofHours(24);

    private final WaitingApprovals waitingApprovals;
    private final FinishedTaskCards taskCards;
    private final RoomConversations rooms;
    private final ConversationFacts conversations;
    private final ExecutionAgentQuery executions;
    private final FollowUpService followUps;
    private final OpenAsks openAsks;
    private final Clock clock;


    /** 요청자 본인의 대기와 진행 중 작업이다. */
    @Transactional(readOnly = true)
    public WorkTreeView of(CurrentUser user) {
        return of(user, Set.of());
    }


    /**
     * 요청자 본인의 대기와 진행 중 작업에서 그 실행이 묶인 맡긴 일 카드를 뺀 것이다. 비서의 결과 turn 이 전하는 일을 매 turn 구역에서 빼는 데 쓴다. 그 카드에 묶인 승인과
     * 넘기기는 카드와 함께 빠지고 따로 작업이 되지 않는다(work-tree 설계 「한 사실은 모델 입력의 한 곳에서만」).
     *
     * @param excludedExecutionIds 뺄 카드의 실행 번호. 비어 있으면 빼지 않는다
     */
    @Transactional(readOnly = true)
    public WorkTreeView of(CurrentUser user, Set<Long> excludedExecutionIds) {
        long started = System.nanoTime();
        Instant now = clock.instant();
        List<WaitingApproval> waiting = waitingApprovals.of(user.id());
        Optional<Conversation> room = rooms.find(user.id());
        List<Long> moreConversations = new ArrayList<>(waiting.stream().map(WaitingApproval::conversationId).toList());
        room.ifPresent(found -> moreConversations.add(found.id()));
        List<FinishedTaskCard> cards = taskCards.between(user, now, now, moreConversations);
        List<FollowUpSnapshot> open = followUps.openAndProposedOf(user.id()).stream()
            .filter(followUp -> followUp.status() == FollowUpStatus.OPEN)
            .toList();
        List<OpenAsk> asks = room.map(found -> openAsks.since(found.id(), now.minus(ASK_WINDOW))).orElse(List.of());

        Set<Long> executionIds = Stream.of(
            cards.stream().map(FinishedTaskCard::anchorExecutionId),
            waiting.stream().map(WaitingApproval::originExecutionId),
            open.stream().map(FollowUpSnapshot::proposedByExecutionId),
            asks.stream().map(OpenAsk::executionId))
            .flatMap(ids -> ids)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        Map<Long, Long> roots = executions.treeRootIdsOf(executionIds);
        Set<Long> conversationIds = Stream.of(
            cards.stream().map(FinishedTaskCard::conversationId),
            waiting.stream().map(WaitingApproval::conversationId),
            open.stream().map(FollowUpSnapshot::conversationId),
            room.stream().map(Conversation::id))
            .flatMap(ids -> ids)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        Map<Long, ConversationFact> facts = conversations.of(user.id(), conversationIds);
        List<UUID> cardRowIds = cards.stream()
            .filter(WorkTreeService::open)
            .flatMap(card -> card.rows().stream().map(TaskCardRow::publicId))
            .toList();
        Map<UUID, WaitingApproval> cardRows = waitingApprovals.rows(user.id(), cardRowIds).stream()
            .collect(Collectors.toMap(WaitingApproval::publicId, Function.identity()));

        WorkTreeView built = new WorkTreeItems(roots, executions.attendedRoots(Set.copyOf(roots.values())), facts,
            room.map(found -> facts.get(found.id())).orElse(null), cardRows)
                .build(cards, waiting, open, asks);
        WorkTreeView view = without(built, cards.stream()
            .filter(card -> !Collections.disjoint(card.executionIds(), excludedExecutionIds))
            .map(FinishedTaskCard::key)
            .collect(Collectors.toSet()));
        log.info("work tree built userId={} waiting={} running={} tookMs={}", user.id(), view.waiting().size(), view.running().size(),
            Duration.ofNanos(System.nanoTime() - started).toMillis());
        return view;
    }


    private static WorkTreeView without(WorkTreeView view, Set<String> keys) {
        if (keys.isEmpty()) {
            return view;
        }
        return new WorkTreeView(view.waiting().stream().filter(item -> !keys.contains(item.key())).toList(),
            view.running().stream().filter(item -> !keys.contains(item.key())).toList());
    }


    /** 보드에 오를 수 있는 카드인가. 단계 목록의 줄 제목을 이 카드들만 읽는다. */
    private static boolean open(FinishedTaskCard card) {
        return switch (card.state()) {
            case NEEDS_ACTION, RUNNING -> true;
            case SUCCEEDED, FAILED -> card.pendingRefusal();
            default -> false;
        };
    }
}
