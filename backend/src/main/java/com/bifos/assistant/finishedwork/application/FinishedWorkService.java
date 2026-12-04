package com.bifos.assistant.finishedwork.application;

import com.bifos.assistant.chat.conversation.application.AnswerTexts;
import com.bifos.assistant.chat.conversation.application.ConversationFacts;
import com.bifos.assistant.connector.approval.application.FinishedApprovals;
import com.bifos.assistant.connector.approval.application.dto.FinishedApproval;
import com.bifos.assistant.connector.handoff.application.FinishedTaskCards;
import com.bifos.assistant.connector.handoff.application.dto.FinishedTaskCard;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.finishedwork.application.dto.FinishedWorkView;
import com.bifos.assistant.followup.application.ClosedFollowUps;
import com.bifos.assistant.followup.application.dto.ClosedFollowUp;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.usage.execution.application.ExecutionAgentQuery;
import com.bifos.assistant.worklog.application.WorkLogReads;
import com.bifos.assistant.worklog.application.dto.SettledWorkLog;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 최근 7일(서비스 시간대 날짜, 오늘 포함)의 완료한 일을 네 기록(할 일, 맡긴 일 카드, 승인 줄, 작업 기록)에서 읽어 한 목록으로 만든다. 저장하지 않는다
 * (ADR-20261204 / finished-work). 줄이 되는 것과 되지 않는 것은 {@link FinishedItems} 가 정한다.
 *
 * <p>원본 하나가 실패하면 응답 전체가 실패한다. 일부만 보이면 끝난 일이 조용히 빠진 것처럼 보이기 때문이다.
 */
@Service
@RequiredArgsConstructor
public class FinishedWorkService {
    /** 오늘을 포함한 날 수다(todo-screen 스펙 DECISION6). */
    static final int DAYS = 7;

    /**
     * 승인과 쓰기를 범위 첫 순간보다 앞으로 더 읽는 폭이다. 범위 첫날 전에 시작해 범위 안에 끝난 맡긴 일을 펼치면 그 앞쪽 쓰기와 승인도 보여야 한다.
     * 맡긴 일 카드의 후보를 고르는 폭({@code FinishedTaskCards.STARTED_WINDOW})과 같다. 따로 줄이 되는 것은 범위 안에 끝난 것만이다.
     */
    static final Duration LINES_WINDOW = Duration.ofDays(7);

    private final ClosedFollowUps followUps;
    private final FinishedApprovals approvals;
    private final WorkLogReads workLogs;
    private final FinishedTaskCards taskCards;
    private final ExecutionAgentQuery executions;
    private final ConversationFacts conversations;
    private final AnswerTexts answers;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;


    @Transactional(readOnly = true)
    public FinishedWorkView list(CurrentUser user) {
        ZoneId zone = serviceTime.zone();
        LocalDate today = LocalDate.ofInstant(clock.instant(), zone);
        LocalDate firstDay = today.minusDays(DAYS - 1L);
        Instant from = firstDay.atStartOfDay(zone).toInstant();
        List<ClosedFollowUp> closed = followUps.since(user.id(), from);
        List<FinishedApproval> approved = approvals.since(user.id(), from.minus(LINES_WINDOW));
        List<SettledWorkLog> writes = workLogs.settledWrites(user.id(), from.minus(LINES_WINDOW));
        List<FinishedTaskCard> cards = taskCards.since(user, from, approved.stream().map(FinishedApproval::conversationId).toList());
        Set<Long> executionIds = Stream.of(
            cards.stream().map(FinishedTaskCard::anchorExecutionId),
            approved.stream().map(FinishedApproval::originExecutionId),
            writes.stream().map(SettledWorkLog::executionId),
            closed.stream().map(ClosedFollowUp::proposedByExecutionId))
            .flatMap(ids -> ids)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        Map<Long, Long> roots = executions.treeRootIdsOf(executionIds);
        Set<Long> conversationIds = Stream.of(
            cards.stream().map(FinishedTaskCard::conversationId),
            approved.stream().map(FinishedApproval::conversationId),
            closed.stream().map(ClosedFollowUp::conversationId))
            .flatMap(ids -> ids)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        FinishedItems items = new FinishedItems(zone, from, roots, executions.attendedRoots(Set.copyOf(roots.values())),
            conversations.of(user.id(), conversationIds),
            conversations.byPublicIds(user.id(), writes.stream().map(SettledWorkLog::conversationPublicId).toList()),
            results(cards));
        return new FinishedWorkView(today, firstDay, items.build(cards, closed, approved, writes));
    }


    /** 끝남인 카드마다 결과 답 본문이다. 열쇠는 카드 열쇠다. 대화마다 두 번 읽는다. */
    private Map<String, String> results(List<FinishedTaskCard> cards) {
        Map<String, String> found = new HashMap<>();
        cards.stream()
            .filter(card -> card.state() == TaskCardState.SUCCEEDED && card.finishedAt() != null)
            .collect(Collectors.groupingBy(FinishedTaskCard::conversationId))
            .forEach((conversationId, done) -> {
                Map<Long, String> byExecution = answers.ofExecutions(conversationId,
                    done.stream().map(FinishedTaskCard::resultExecutionId).toList());
                Map<Long, String> byMessage = answers.ofMessages(conversationId,
                    done.stream().map(FinishedTaskCard::resultMessageId).toList());
                done.forEach(card -> {
                    String text = card.resultMessageId() != null ? byMessage.get(card.resultMessageId())
                        : byExecution.get(card.resultExecutionId());
                    if (text != null) {
                        found.put(card.key(), text);
                    }
                });
            });
        return found;
    }
}
