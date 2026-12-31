package com.bifos.assistant.finishedwork.application.service;

import com.bifos.assistant.chat.artifact.application.MessageFiles;
import com.bifos.assistant.shared.contract.common.MessageFile;
import com.bifos.assistant.chat.conversation.application.AnswerTexts;
import com.bifos.assistant.chat.conversation.application.ConversationFacts;
import com.bifos.assistant.connector.approval.application.FinishedApprovals;
import com.bifos.assistant.connector.approval.application.dto.FinishedApproval;
import com.bifos.assistant.connector.handoff.application.FinishedTaskCards;
import com.bifos.assistant.connector.handoff.application.dto.FinishedTaskCard;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.finishedwork.application.dto.FinishedRange;
import com.bifos.assistant.shared.contract.chat.FinishedWorkView;
import com.bifos.assistant.finishedwork.application.dto.ResultAnswer;
import com.bifos.assistant.finishedwork.domain.FirstSentence;
import com.bifos.assistant.followup.application.ClosedFollowUps;
import com.bifos.assistant.followup.application.dto.ClosedFollowUp;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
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
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 7일 범위(서비스 시간대 날짜)의 완료한 일을 네 기록(할 일, 맡긴 일 카드, 승인 줄, 작업 기록)에서 읽어 한 목록으로 만든다. 저장하지 않는다
 * (ADR-20261204 / finished-work). 범위는 인자가 없으면 오늘을 포함한 7일이고, {@code before} 를 주면 그 날 앞 7일이다
 * (docs/features/agent/work-tree/design.md 의 「완료 열 넓히기(PR1)」). 줄이 되는 것과 되지 않는 것은 {@link FinishedItems} 가 정한다.
 *
 * <p>원본 하나가 실패하면 응답 전체가 실패한다. 일부만 보이면 끝난 일이 조용히 빠진 것처럼 보이기 때문이다.
 */
@Service
@RequiredArgsConstructor
public class FinishedWorkService {
    /** 한 번에 보이는 날 수다(todo-screen 스펙 DECISION6, work-tree 스펙 DECISION10). */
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
    private final WriteTurns writeTurns;
    private final MessageFiles messageFiles;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;


    /**
     * @param before 범위가 끝나는 날의 다음 날. null 이면 오늘을 포함한 7일이다
     * @throws ApiException 오늘 뒤의 {@code before} 면 {@link ErrorCode#VALIDATION_FAILED}
     */
    @Transactional(readOnly = true)
    public FinishedWorkView list(CurrentUser user, LocalDate before) {
        LocalDate today = LocalDate.ofInstant(clock.instant(), serviceTime.zone());
        if (before != null && before.isAfter(today)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "before must not be after today");
        }
        LocalDate end = before == null ? today.plusDays(1) : before;
        return range(user, today, end.minusDays(DAYS), end).view();
    }


    /**
     * 끝난 날이 {@code firstDay} 부터 {@code lastDay} 까지인 완료한 일과, 끝남인 맡긴 일마다 결과를 전한 답이다. 비서의 조회 도구가 부른다
     * (docs/features/agent/work-tree/design.md 의 「조회 도구(PR1)」). 범위의 폭과 상한은 부르는 쪽이 정한다. 줄이 되는 규칙은 {@link #list} 와 같다.
     */
    @Transactional(readOnly = true)
    public FinishedRange between(CurrentUser user, LocalDate firstDay, LocalDate lastDay) {
        LocalDate today = LocalDate.ofInstant(clock.instant(), serviceTime.zone());
        return range(user, today, firstDay, lastDay.plusDays(1));
    }


    /** {@code firstDay} 0시부터 {@code end} 0시 앞까지(서비스 시간대)에 끝난 일이다. */
    private FinishedRange range(CurrentUser user, LocalDate today, LocalDate firstDay, LocalDate end) {
        ZoneId zone = serviceTime.zone();
        Instant from = firstDay.atStartOfDay(zone).toInstant();
        Instant to = end.atStartOfDay(zone).toInstant();
        List<ClosedFollowUp> closed = followUps.between(user.id(), from, to);
        List<FinishedApproval> ended = approvals.between(user.id(), from.minus(LINES_WINDOW), to);
        List<SettledWorkLog> writes = workLogs.settledWrites(user.id(), from.minus(LINES_WINDOW), to);
        List<FinishedTaskCard> cards = taskCards.between(user, from, to, ended.stream().map(FinishedApproval::conversationId).toList());
        Set<Long> executionIds = Stream.of(
            cards.stream().map(FinishedTaskCard::anchorExecutionId),
            ended.stream().map(FinishedApproval::originExecutionId),
            writes.stream().map(SettledWorkLog::executionId),
            closed.stream().map(ClosedFollowUp::proposedByExecutionId))
            .flatMap(ids -> ids)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        Map<Long, Long> roots = executions.treeRootIdsOf(executionIds);
        Set<Long> conversationIds = Stream.of(
            cards.stream().map(FinishedTaskCard::conversationId),
            ended.stream().map(FinishedApproval::conversationId),
            closed.stream().map(ClosedFollowUp::conversationId))
            .flatMap(ids -> ids)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        Map<String, ResultAnswer> answerOf = resultAnswers(cards, from, to);
        Map<String, String> resultTexts = results(user.id(), cards);
        Set<Long> turnRoots = writeRoots(writes, roots, from);
        turnRoots.addAll(unnamedCardRoots(cards, roots, resultTexts, from, to));
        FinishedItems items = new FinishedItems(zone, from, to, roots, executions.attendedRoots(Set.copyOf(roots.values())),
            conversations.of(user.id(), conversationIds),
            conversations.byPublicIds(user.id(), writes.stream().map(SettledWorkLog::conversationPublicId).toList()),
            resultTexts, files(user, answerOf), writeTurns.of(user.id(), turnRoots));
        FinishedWorkView view = new FinishedWorkView(today, firstDay, end.minusDays(1), earlier(user, from),
            items.build(cards, closed, ended, writes));
        return new FinishedRange(view, answerOf);
    }


    /** 따로 줄이 될 수 있는 쓰기의 트리 루트다. 범위 앞의 쓰기와 승인 카드를 거친 쓰기는 따로 줄이 되지 않아 답을 읽지 않는다. */
    private static Set<Long> writeRoots(List<SettledWorkLog> writes, Map<Long, Long> roots, Instant from) {
        return writes.stream()
            .filter(write -> write.executionId() != null && !write.resultAt().isBefore(from) && !FinishedItems.throughCard(write))
            .map(write -> roots.get(write.executionId()))
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    }


    /** 이름도 결과 문장도 없는 완료 카드가 원래 부탁을 제목으로 볼 루트다. 기존 쓰기의 답 조회와 함께 읽는다. */
    private static Set<Long> unnamedCardRoots(List<FinishedTaskCard> cards, Map<Long, Long> roots, Map<String, String> resultTexts, Instant from,
        Instant to) {
        return cards.stream()
            .filter(card -> card.finishedAt() != null && !card.finishedAt().isBefore(from) && card.finishedAt().isBefore(to))
            .filter(card -> FinishedItems.storedTitle(card) == null && !resultTexts.containsKey(card.key()))
            .map(FinishedTaskCard::anchorExecutionId)
            .filter(Objects::nonNull)
            .map(roots::get)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    }


    /**
     * 범위 첫 순간 앞에 거슬러 볼 기록이 있는가. 사용자의 가장 이른 실행 시작이나 할 일 생성이 그보다 앞이면 참이다. 그 앞 7일이 비어 있을 수 있다
     * (work-tree 설계 DECISION15).
     */
    private boolean earlier(CurrentUser user, Instant from) {
        return Stream.of(executions.firstStartedAt(user.id()), followUps.firstCreatedAt(user.id()))
            .flatMap(Optional::stream)
            .anyMatch(at -> at.isBefore(from));
    }


    /**
     * 끝남인 카드마다 부르는 이름과 대답 말을 뗀 결과 답의 첫 문장이다. 비서가 한 일의 제목과 같은 규칙이다. 떼고 남는 글이 없는 카드는 맵에 없다. 열쇠는 카드 열쇠다.
     * 대화마다 두 번 읽는다.
     */
    private Map<String, String> results(Long userId, List<FinishedTaskCard> cards) {
        List<FinishedTaskCard> succeeded = cards.stream()
            .filter(card -> card.state() == TaskCardState.SUCCEEDED && card.finishedAt() != null)
            .toList();
        if (succeeded.isEmpty()) {
            return Map.of();
        }
        String name = writeTurns.callName(userId);
        Map<String, String> found = new HashMap<>();
        succeeded.stream()
            .collect(Collectors.groupingBy(FinishedTaskCard::conversationId))
            .forEach((conversationId, done) -> {
                Map<Long, String> byExecution = answers.ofExecutions(conversationId,
                    done.stream().map(FinishedTaskCard::resultExecutionId).toList());
                Map<Long, String> byMessage = answers.ofMessages(conversationId,
                    done.stream().map(FinishedTaskCard::resultMessageId).toList());
                done.forEach(card -> {
                    String text = FirstSentence.withoutCall(card.resultMessageId() != null ? byMessage.get(card.resultMessageId())
                        : byExecution.get(card.resultExecutionId()), name);
                    if (text != null) {
                        found.put(card.key(), text);
                    }
                });
            });
        return found;
    }


    /**
     * 범위 안에 끝난 카드마다 결과를 전한 답이다. 열쇠는 카드 열쇠다. 결과 답이 실행이면 그 실행의 답, 결과 도착 알림 줄이면 그 뒤 같은 대화의 첫 답이다
     * (work-tree 설계 「결과물 파일」). 범위 안에 끝난 카드만 읽는다. 그 대화의 지난 카드까지 알림 줄마다 질의하지 않으려는 것이다. 답이 없는 카드는 맵에 없다.
     */
    private Map<String, ResultAnswer> resultAnswers(List<FinishedTaskCard> cards, Instant from, Instant to) {
        Map<String, ResultAnswer> answerOf = new HashMap<>();
        cards.stream()
            .filter(card -> card.finishedAt() != null && !card.finishedAt().isBefore(from) && card.finishedAt().isBefore(to))
            .filter(card -> card.resultMessageId() != null || card.resultExecutionId() != null)
            .collect(Collectors.groupingBy(FinishedTaskCard::conversationId))
            .forEach((conversationId, done) -> {
                Map<Long, Long> byExecution = answers.answerIdsOfExecutions(conversationId,
                    done.stream().filter(card -> card.resultMessageId() == null).map(FinishedTaskCard::resultExecutionId).toList());
                Map<Long, Long> byNotice = answers.firstAnswerIdsAfter(conversationId,
                    done.stream().map(FinishedTaskCard::resultMessageId).toList());
                done.forEach(card -> {
                    Long answer = card.resultMessageId() != null ? byNotice.get(card.resultMessageId())
                        : byExecution.get(card.resultExecutionId());
                    if (answer != null) {
                        answerOf.put(card.key(), new ResultAnswer(conversationId, answer));
                    }
                });
            });
        return answerOf;
    }


    /** 결과를 전한 답마다 묶인 결과물 파일이다. 열쇠는 카드 열쇠다. 파일이 없는 카드는 맵에 없다. */
    private Map<String, List<MessageFile>> files(CurrentUser user, Map<String, ResultAnswer> answerOf) {
        Map<Long, List<MessageFile>> byMessage = messageFiles.of(user.id(), answerOf.values().stream().map(ResultAnswer::messageId).toList());
        Map<String, List<MessageFile>> found = new HashMap<>();
        answerOf.forEach((key, answer) -> {
            List<MessageFile> its = byMessage.get(answer.messageId());
            if (its != null) {
                found.put(key, its);
            }
        });
        return found;
    }
}
