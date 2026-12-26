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
import com.bifos.assistant.followup.application.service.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.application.ExecutionAgentQuery;
import com.bifos.assistant.shared.contract.agent.WorkTreeItem;
import com.bifos.assistant.shared.contract.agent.WorkTreeView;
import com.bifos.assistant.worktree.application.port.ResumableStops;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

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
    /** 이어 하기 열쇠를 모을 때 가장 이른 멈춤 시각보다 앞당기는 여유다. 브리핑 모으기의 기록 여유와 같다. */
    private static final Duration STOP_MARGIN = Duration.ofDays(1);

    private final WaitingApprovals waitingApprovals;
    private final FinishedTaskCards taskCards;
    private final RoomConversations rooms;
    private final ConversationFacts conversations;
    private final ExecutionAgentQuery executions;
    private final FollowUpService followUps;
    private final OpenAsks openAsks;
    /**
     * 이어 하기 열쇠를 묻는 포트다. 구현(맡길 일 목록)이 이어 하기 흐름을 거쳐 대화 turn 의 빈들에 닿고, 이 서비스도 turn 의 작업 구역에서 쓰여 생성 때 고리가
     * 생긴다. 그래서 보드를 읽을 때 꺼낸다. 구현이 없는 검사 문맥에서는 비어 있고 열쇠는 모두 null 이다.
     */
    private final ObjectProvider<ResumableStops> resumable;
    private final PlatformTransactionManager transactionManager;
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
        return assemble(user, excludedExecutionIds).view();
    }


    /**
     * 「할 일」 보드의 대기와 진행 중 작업이다. {@link #of(CurrentUser)} 에 대기 항목마다 이어 하기 대표 멈춤 열쇠({@code resumeKey})를 더한다
     * (docs/features/agent/task-catalog/design.md 의 「보드 대기 카드의 이어 하기(PR7)」). 실행하지 못한 승인이 있는 항목과 할 일은 늘 null 이다. 열쇠를
     * 구하다 실패하면 모두 null 로 두고 보드는 그대로 돌려준다.
     *
     * <p>보드 조립만 읽기 트랜잭션에서 하고 포트는 그 밖에서 부른다. 포트 안의 읽기가 바깥 트랜잭션에 참여하면, 그 읽기가 실패할 때 바깥이 롤백 전용으로 남아 예외를
     * 잡아도 커밋에서 보드 응답이 깨진다.
     */
    public WorkTreeView board(CurrentUser user) {
        var read = new TransactionTemplate(transactionManager);
        read.setReadOnly(true);
        Assembled assembled = Objects.requireNonNull(read.execute(status -> assemble(user, Set.of())));
        Map<String, Set<String>> keysByItem = new LinkedHashMap<>();
        Instant earliest = null;
        for (WorkTreeItem item : assembled.view().waiting()) {
            WorkTreeItems.Stops stops = assembled.stops().get(item.key());
            if (stops == null || refused(item)) {
                continue;
            }
            keysByItem.put(item.key(), stops.keys());
            if (stops.at() != null && (earliest == null || stops.at().isBefore(earliest))) {
                earliest = stops.at();
            }
        }
        if (keysByItem.isEmpty()) {
            return assembled.view();
        }
        Instant now = clock.instant();
        Instant since = earliest == null ? now : earliest.minus(STOP_MARGIN);
        long started = System.nanoTime();
        Map<String, String> leads;
        try {
            ResumableStops port = resumable.getIfAvailable();
            if (port == null) {
                return assembled.view();
            }
            leads = port.leads(user, since, keysByItem);
        } catch (RuntimeException ex) {
            log.warn("work tree resume keys failed userId={} kind={}", user.id(), ex.getClass().getSimpleName());
            return assembled.view();
        }
        log.info("work tree resume keys userId={} items={} keys={} scanDays={} tookMs={}", user.id(), keysByItem.size(), leads.size(),
            Duration.between(since, now).toDays(), Duration.ofNanos(System.nanoTime() - started).toMillis());
        WorkTreeView view = assembled.view();
        return new WorkTreeView(view.waiting().stream().map(item -> withResumeKey(item, leads.get(item.key()))).toList(), view.running());
    }


    /** 실행하지 못한 승인(거절 사유)이 있는 항목이다. 그 카드는 「다시 시도」 와 「닫기」 만 둔다(스펙 DECISION54). */
    private static boolean refused(WorkTreeItem item) {
        return item.now() != null && item.now().refusal() != null || item.steps().stream().anyMatch(step -> step.refusal() != null);
    }


    private static WorkTreeItem withResumeKey(WorkTreeItem item, String resumeKey) {
        if (resumeKey == null) {
            return item;
        }
        return new WorkTreeItem(item.key(), item.kind(), item.column(), item.title(), item.agent(), item.changedAt(), item.now(), item.steps(),
            item.chat(), item.elsewhere(), item.ended(), item.files(), resumeKey);
    }


    /** 만든 보드와 대기 항목마다의 멈춤이다. */
    private record Assembled(WorkTreeView view, Map<String, WorkTreeItems.Stops> stops) {
    }


    private Assembled assemble(CurrentUser user, Set<Long> excludedExecutionIds) {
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

        WorkTreeItems items = new WorkTreeItems(roots, executions.attendedRoots(Set.copyOf(roots.values())), facts,
            room.map(found -> facts.get(found.id())).orElse(null), cardRows);
        WorkTreeView built = items.build(cards, waiting, open, asks);
        WorkTreeView view = without(built, cards.stream()
            .filter(card -> !Collections.disjoint(card.executionIds(), excludedExecutionIds))
            .map(FinishedTaskCard::key)
            .collect(Collectors.toSet()));
        log.info("work tree built userId={} waiting={} running={} tookMs={}", user.id(), view.waiting().size(), view.running().size(),
            Duration.ofNanos(System.nanoTime() - started).toMillis());
        return new Assembled(view, items.stops());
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
