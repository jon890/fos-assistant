package com.bifos.assistant.orchestration.subtask.application;

import com.bifos.assistant.orchestration.delegation.application.DelegationRuns;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.turn.application.dto.WaitingAsk;
import com.bifos.assistant.chat.turn.application.port.WaitingAsksSource;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.orchestration.subtask.application.dto.AskClosedReason;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.subtask.application.dto.DelegatedAskView;
import com.bifos.assistant.orchestration.subtask.application.dto.PickedDoubt;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkSubtaskView;
import com.bifos.assistant.orchestration.subtask.application.dto.AnsweredAsk;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.DelegatedAskRepository;
import com.bifos.assistant.usage.execution.infra.projection.DelegatedAskRow;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 맡은 실행의 질문을 암호화해 저장하고 답한 시각과 하위 작업으로 상태를 계산한다.
 * 고쳐 맡기기 전에 올린 질문은 새 시도에 쓰지 않는다.
 *
 * <p>질문을 올리는 일은 {@link DelegatedAskOpening}, 답을 받는 일은 {@link DelegatedAskReplies}, 이어 가는 일은 {@link DelegatedAskResumes} 가 한다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DelegatedAsks implements WaitingAsksSource {

    private final DelegatedAskRepository asks;
    private final DelegatedSubtaskRepository subtasks;
    private final AgentExecutionRepository executions;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final AgentService agents;
    private final TextCipher cipher;
    private final JsonMapper mapper;
    private final Clock clock;
    private final SubtaskTexts texts;


    /**
     * 그 실행이 올린 질문의 상태다. 질문을 올리지 않은 실행이면 비어 있다. {@code agent_status} 가 결과 글 대신 안내를 줄 때 쓴다(설계 「비서 쪽에 보이는 것」).
     */
    public Optional<AskState> stateOf(Long executionId) {
        List<DelegatedAskRow> rows = asks.findByIds(List.of(executionId));
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        DelegatedAskRow row = rows.getFirst();
        if (row.getAnsweredAt() != null) {
            return Optional.of(AskState.ANSWERED);
        }
        DelegatedSubtask subtask = row.getSubtaskId() == null ? null : subtasks.findById(row.getSubtaskId()).orElse(null);
        boolean closed = subtask == null || subtask.status().terminal() || closedQuestion(row, subtask.queuedAt());
        closed = closed || replaced(row, asks.findBySubtask(row.getSubtaskId()));
        return Optional.of(closed ? AskState.CLOSED : AskState.OPEN);
    }


    /**
     * 그 줄들 가운데 끝 상태가 아닌 줄에 답을 기다리는 질문이 있는가. 일 단위 기다림이 질문이 생기면 바로 풀린다(스펙 DECISION16). 사람이 고르기 카드에서 골라
     * 지나온 질문은 열려 있어도 줄을 막지 않으므로 세지 않는다.
     */
    public boolean asking(Collection<DelegatedSubtask> rows) {
        return rows.stream().filter(row -> !row.status().terminal()).anyMatch(row -> !blockingIn(row).isEmpty());
    }


    /** 그 줄이 지금 지시로 올린 질문에 사람이 마지막으로 답한 때다. */
    public Optional<Instant> answeredAt(DelegatedSubtask row) {
        return current(row).stream().map(DelegatedAskRow::getAnsweredAt).filter(Objects::nonNull).max(Comparator.naturalOrder());
    }


    /** 열린 질문 가운데 줄이 답을 기다리는 것이다. 지나온 질문은 답을 받지만 줄을 막지 않아 뺀다. */
    private List<DelegatedAskRow> blockingIn(DelegatedSubtask row) {
        List<DelegatedAskRow> open = openIn(row);
        if (open.isEmpty()) {
            return open;
        }
        Instant since = attemptStart(row);
        return open.stream().filter(ask -> !passed(row, ask, since)).toList();
    }


    /** 도는 시도나 멈춘 시도의 실행이 시작한 시각이다. 다음 실행을 시작하려는 줄이면 지금이다. 그 앞에 올린 질문은 모두 지나온 것인지 본다. */
    private Instant attemptStart(DelegatedSubtask row) {
        AgentExecution current = row.currentExecutionId() == null ? null : executions.findById(row.currentExecutionId()).orElse(null);
        boolean attached = current != null && (row.status() == SubtaskStatus.PAUSED
            || row.status() == SubtaskStatus.RUNNING && !current.startedAt().isBefore(row.updatedAt()));
        return attached ? current.startedAt() : clock.instant();
    }


    /** 기다리는 실행과 그 아래 실행이 올린 질문만 확인한다. 같은 하위 작업의 다른 가지는 기다림을 풀지 않는다. */
    public boolean askingUnder(AgentExecution execution) {
        return execution != null && askingUnder(execution.id(), execution.treeRootId());
    }


    public boolean askingUnder(Long executionId, Long rootId) {
        return !openUnder(executionId, rootId).isEmpty();
    }


    /** 그 실행과 그 아래 실행이 올려 답을 기다리는 질문의 이름과 묻는 까닭이다. 맡은 에이전트가 쓴 글이라 감싸지 않은 채다. */
    public List<String> questionsUnder(Long executionId, Long rootId) {
        return described(openUnder(executionId, rootId));
    }


    private List<DelegatedAskRow> openUnder(Long executionId, Long rootId) {
        Long subtaskId = subtaskExecutions.findSubtaskId(executionId);
        DelegatedSubtask subtask = subtaskId == null ? null : subtasks.findById(subtaskId).orElse(null);
        if (subtask == null || subtask.status().terminal()) {
            return List.of();
        }
        List<DelegatedAskRow> open = openIn(subtask);
        if (open.isEmpty()) {
            return open;
        }
        Set<Long> inside = DelegationRuns.idsUnder(executionId, executions.findByRootExecutionId(rootId));
        return open.stream().filter(row -> inside.contains(row.getExecutionId())).toList();
    }


    /**
     * 그 줄에서 답을 기다리는 질문의 이름과 묻는 까닭이다. 고르기 카드에서 골라 지나온 질문은 뺀다. 맡은 에이전트가 쓴 글이라 감싸지 않은 채다. 끝 상태인 줄은 빈 목록이다.
     */
    List<String> openQuestions(DelegatedSubtask row) {
        return row.status().terminal() ? List.of() : described(blockingIn(row));
    }


    private List<String> described(List<DelegatedAskRow> rows) {
        return rows.stream()
            .map(this::content)
            .flatMap(Optional::stream)
            .flatMap(content -> content.questions().stream())
            .map(question -> question.title() + " (묻는 까닭: " + question.why() + ")")
            .toList();
    }


    private List<DelegatedAskRow> openIn(DelegatedSubtask row) {
        return current(row).stream().filter(ask -> ask.getAnsweredAt() == null && ask.getText() != null).toList();
    }


    /**
     * 그 대화에서 답을 기다리는 질문이다. 비서의 대화 turn 지시가 입력창 글이 질문의 답인지 판단하도록 넣는다(스펙 DECISION12). 다른 사용자의 줄은 뺀다.
     */
    @Override
    @Transactional(readOnly = true)
    public List<WaitingAsk> waiting(Long userId, Long conversationId) {
        List<WaitingAsk> found = new ArrayList<>();
        for (DelegatedSubtask row : subtasks.findByConversationIdAndWorkFinishedAtIsNullAndWorkStoppedAtIsNull(conversationId)) {
            if (!row.userId().equals(userId) || row.status().terminal()) {
                continue;
            }
            for (DelegatedAskRow ask : current(row)) {
                if (ask.getAnsweredAt() != null) {
                    continue;
                }
                content(ask).ifPresent(content -> found.add(new WaitingAsk(row.workId(), ask.getExecutionId(), texts.name(row),
                    agents.findById(ask.getAgentId()).map(Agent::name).orElse("맡은 에이전트"), ask.getAskedAt(),
                    content.questions().stream().map(question -> new WaitingAsk.Question(question.header(), question.text(),
                        question.options().stream().map(AskContent.Option::label).toList())).toList())));
            }
        }
        return found;
    }


    /**
     * 열린 채 지나온 질문이다. 질문이 열려 있으면 실행이 성공해도 멈추므로, 성공한 실행이 올린 질문 뒤에 하위 작업 자신의 실행이 또 시작했다면 사람이 고르기 카드에서 골라 이어 간
     * 것이다. 실패해서 다시 한 실행은 손자의 질문을 여전히 기다린다.
     */
    boolean passed(DelegatedSubtask subtask, DelegatedAskRow row, Instant since) {
        return since != null && row.getAskedAt().isBefore(since) && askedInSucceededRun(subtask, row);
    }


    boolean askedInSucceededRun(DelegatedSubtask subtask, DelegatedAskRow row) {
        return subtaskExecutions.countSucceededOwnAt(subtask.id(), subtask.correlationSessionId(), row.getAskedAt()) > 0;
    }


    /** 그 하위 작업의 지금 지시로 올린 질문이다. */
    List<DelegatedAskRow> current(DelegatedSubtask subtask) {
        List<DelegatedAskRow> rows = asks.findBySubtask(subtask.id());
        return rows.stream()
            .filter(row -> !closedQuestion(row, subtask.queuedAt()) && !replaced(row, rows))
            .toList();
    }


    /**
     * 그 실행들이 올린 질문을 카드 모양으로 읽는다. 상태는 물은 실행이 속한 하위 작업의 상태로 계산한다. 주어진 줄 밖의 실행과, 고쳐 맡겨 다시 줄 선 줄의 그 앞
     * 질문은 빠진다.
     */
    public List<DelegatedAskView> views(Collection<Long> executionIds, Collection<WorkSubtaskView> lines) {
        if (executionIds.isEmpty()) {
            return List.of();
        }
        Map<Long, WorkSubtaskView> byId = lines.stream().collect(Collectors.toMap(WorkSubtaskView::subtaskId, line -> line, (a, b) -> a));
        List<DelegatedAskView> views = new ArrayList<>();
        List<DelegatedAskRow> rows = asks.findByIds(executionIds);
        for (DelegatedAskRow row : rows) {
            WorkSubtaskView line = row.getSubtaskId() == null ? null : byId.get(row.getSubtaskId());
            // 일이 성공했으면 지난 실패나 고르기 카드로 지나온 미응답 질문을 끝나지 못한 일로 보이지 않는다. 다시 올린 질문이 대신한 앞 질문도 뺀다.
            if (row.getAnsweredAt() == null && (line != null && line.status() == SubtaskStatus.SUCCEEDED || replaced(row, rows))) {
                continue;
            }
            if (line != null && !stale(row, line.queuedAt())) {
                content(row).ifPresent(content -> views.add(view(row, content, line.status())));
            }
        }
        return views;
    }


    /** 실패한 시도의 미응답 질문은 다음 시도를 막지 않는다. 이미 받은 답은 그대로 남긴다. */
    static boolean closedQuestion(DelegatedAskRow row, Instant queuedAt) {
        return stale(row, queuedAt) || failedQuestion(row);
    }


    /**
     * 같은 session 이 뒤에 질문을 다시 올렸다. 답하지 않은 앞 질문은 새 질문이 대신한다. 새 질문이 답 없이 실패한 실행의 것이면 함께 닫혀 답할 질문이 남지 않으므로
     * 대신하지 않는다. {@link DelegatedAskRepository} 의 쿼리도 같은 규칙이다.
     */
    static boolean replaced(DelegatedAskRow row, List<DelegatedAskRow> rows) {
        return row.getAnsweredAt() == null && rows.stream().anyMatch(later -> Objects.equals(later.getSubtaskId(), row.getSubtaskId())
            && Objects.equals(later.getHermesSessionId(), row.getHermesSessionId()) && later.getAskedAt().isAfter(row.getAskedAt())
            && !failedQuestion(later));
    }


    private static boolean failedQuestion(DelegatedAskRow row) {
        return row.getAnsweredAt() == null && row.getExecutionStatus() == ExecutionStatus.FAILED;
    }


    /** 줄을 고쳐 맡겨 다시 줄 세우기 전에 올린 질문이다. 옛 지시의 것이라 닫힌 것으로 본다. */
    private static boolean stale(DelegatedAskRow row, Instant queuedAt) {
        return queuedAt != null && row.getAskedAt().isBefore(queuedAt);
    }


    /** 그 하위 작업의 그 질문이다. 질문이 없거나 그 하위 작업의 실행이 아니면 비어 있다. */
    public Optional<DelegatedAskRow> find(Long subtaskId, Long askId) {
        return asks.findBySubtask(subtaskId).stream().filter(row -> row.getExecutionId().equals(askId)).findFirst();
    }


    /** 그 내역 확인이 이번 주문인지 묻는 질문에 사용자가 카드에서 마지막으로 고른 답이다. 글로 쓴 답이나 비서가 넘긴 답은 세지 않는다. */
    public Optional<PickedDoubt> pickedDoubt(Long subtaskId, UUID checkId) {
        return asks.findBySubtask(subtaskId).stream().filter(row -> row.getAnsweredAt() != null)
            .sorted(Comparator.comparing(DelegatedAskRow::getAnsweredAt))
            .flatMap(row -> content(row).map(AskContent::doubt).filter(doubt -> doubt.checkId().equals(checkId) && doubt.picked() != null)
                .map(doubt -> new PickedDoubt(doubt.picked(), row.getExecutionId(), row.getAnsweredAt())).stream())
            .reduce((first, last) -> last);
    }


    /**
     * 그 하위 작업이 {@code at} 뒤에 올려 사용자가 답한 질문이다. 물은 순서가 아니라 답한 순서다. 이어 가는 실행을 붙일 때 같은 session 의 답만 시각을 뒤로
     * 옮기므로, 옮긴 답은 그 사이 다른 session 에 한 답보다 뒤로 갈 수 있다. 시각이 같으면 물은 순서를 쓴다. 답은 사용자가 카드에서 고르거나 대화에 쓴 것만
     * 저장되고, 비서가 제 뜻으로 적지 못한다.
     */
    public List<AnsweredAsk> answeredSince(Long userId, Long subtaskId, Instant at) {
        return asks.findBySubtask(subtaskId).stream()
            .filter(row -> userId.equals(row.getUserId()) && row.getAnsweredAt() != null && !row.getAskedAt().isBefore(at))
            .sorted(Comparator.comparing(DelegatedAskRow::getAnsweredAt).thenComparing(DelegatedAskRow::getAskedAt))
            .flatMap(row -> content(row).filter(AskContent::hasAnswers).map(card -> new AnsweredAsk(row.getAnsweredAt(), card)).stream()).toList();
    }


    /** 저장한 질문과 답이다. 풀지 못하거나 대화 정리로 지웠으면 비어 있다. */
    public Optional<AskContent> content(DelegatedAskRow row) {
        if (row.getText() == null) {
            return Optional.empty();
        }
        Optional<String> plain = row.getKeyId() == null
            ? Optional.of(row.getText())
            : cipher.open(row.getKeyId(), row.getUserId(), aad(row.getExecutionId(), row.getUserId()), row.getText());
        try {
            return plain.map(text -> mapper.readValue(text, AskContent.class));
        } catch (JacksonException ex) {
            log.warn("질문 글을 읽지 못했다 executionId={}", row.getExecutionId(), ex);
            return Optional.empty();
        }
    }


    /** 질문을 감싸 적는다. 이미 질문을 올린 실행이면 적지 않고 거짓이다. 부르는 쪽의 트랜잭션 안에서 부른다. */
    boolean writeQuestion(Long userId, Long executionId, AskContent content, Instant now) {
        Sealed sealed = seal(userId, executionId, content);
        return asks.open(executionId, sealed.text(), sealed.keyId(), now) != 0;
    }


    /** 답을 감싸 적는다. 그사이 닫혔거나 이미 답한 질문이면 적지 않고 거짓이다. 부르는 쪽의 트랜잭션 안에서 부른다. */
    boolean writeAnswer(Long userId, Long executionId, AskContent answered, Instant now) {
        Sealed sealed = seal(userId, executionId, answered);
        return asks.answer(executionId, sealed.text(), sealed.keyId(), now) != 0;
    }


    private static DelegatedAskView view(DelegatedAskRow row, AskContent content, SubtaskStatus status) {
        AskState state = row.getAnsweredAt() != null ? AskState.ANSWERED : status.terminal() || failedQuestion(row) ? AskState.CLOSED : AskState.OPEN;
        AskClosedReason reason = state != AskState.CLOSED ? null
            : status == SubtaskStatus.STOPPED ? AskClosedReason.STOPPED : AskClosedReason.ENDED;
        return new DelegatedAskView(row.getExecutionId(), row.getSubtaskId(), row.getAgentId(), content.questions(), state, reason,
            state == AskState.ANSWERED ? content.answers() : null, row.getAskedAt());
    }


    private Sealed seal(Long userId, Long executionId, AskContent content) {
        String json = mapper.writeValueAsString(content);
        if (!cipher.enabled()) {
            return new Sealed(json, null);
        }
        SealedText sealed = cipher.seal(userId, aad(executionId, userId), json)
            .orElseThrow(() -> new IllegalStateException("ask encryption is not enabled"));
        return new Sealed(sealed.content(), sealed.keyId());
    }


    private static String aad(Long executionId, Long userId) {
        return "agent_execution:" + executionId + ":ask:user:" + userId;
    }


    private record Sealed(String text, Long keyId) {
    }
}
