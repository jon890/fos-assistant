package com.bifos.assistant.orchestration.subtask.application;

import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.delegation.application.DelegationRuns;
import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.chat.turn.application.dto.WaitingAsk;
import com.bifos.assistant.chat.turn.application.port.WaitingAsksSource;
import com.bifos.assistant.memory.application.CardMemories;
import com.bifos.assistant.memory.application.dto.CardMemory;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.orchestration.subtask.application.dto.AskOutcome;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.orchestration.subtask.application.dto.AskClosedReason;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.subtask.application.dto.DelegatedAskView;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskWaitState;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkSubtaskView;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.AskSave;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskOrder;
import com.bifos.assistant.orchestration.subtask.domain.type.AskSaveResult;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.delegation.application.port.PromotedWorkMemory;
import com.bifos.assistant.proactive.check.application.port.CheckNotificationPolicy;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.DelegatedAskRepository;
import com.bifos.assistant.usage.execution.infra.DelegatedAskRow;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 맡은 실행의 질문을 암호화해 저장하고 답한 시각과 하위 작업으로 상태를 계산한다.
 * 고쳐 맡기기 전에 올린 질문은 새 시도에 쓰지 않는다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DelegatedAsks implements WaitingAsksSource, PromotedWorkMemory {

    /** 사람이 답한 질문을 다시 실행 입력에 넣을 때 앞에 둔다. 답하지 않은 질문을 어떻게 정할지는 맡은 에이전트가 판단한다. */
    static final String ANSWERED_HEADER = "사람이 질문 카드에 답했다. 답에 맞춰 멈춘 단계부터 이어 간다. 이미 조회한 것은 다시 조회하지 않는다. "
        + "답이 「" + AskContent.UNANSWERED + "」 인 질문은 다시 묻지 않고 알맞게 정해 진행하고, 무엇을 어떻게 정했는지 결과에 적되 그것을 알려 주면 더 좁히거나 다시 하겠다는 말은 붙이지 않는다. 정할 수 없으면 그 부분을 결과에 알린다. "
        + "다만 결제, 보내기, 지우기, 바깥 서비스에 저장하기처럼 사람의 확인이나 본인의 입력이 필요한 일은 답을 받은 것으로 보지 않는다. 정해진 승인이나 넘기기를 거치고, 그 길이 없으면 하지 않고 결과에 알린다.";
    /** 답 줄 뒤에 둔다. 앞으로도 쓸 선택인지는 모델이 정한다(스펙 DECISION6, DECISION19). */
    static final String REMEMBER_HINT = "앞으로도 쓸 선택이라고 보면 개인 맥락 주제 문서로 남긴다. 질문 카드 답에서 넓혀 남긴 것임을 알리도록 "
        + "요약 한 줄(summary, 별도 요약 칸이 없으면 요약에 쓰일 제목)과 본문에 ‘질문 카드에서 고름’이라는 말을 그대로 넣는다. "
        + "결과 글에 남긴 것을 알린다. 한 번만 쓸 답이면 남기지 않는다. 답하지 않은 것은 사용자의 선택으로 남기지 않는다.";

    /** 고르기 카드에서 먼저 골라 이어 갈 때, 아직 답이 없는 질문 앞에 둔다. 무엇이 정해졌고 무엇을 다시 물을지는 모델이 정한다. */
    static final String UNANSWERED_HEADER = "사람이 고르기 카드에서 먼저 골라 일을 이어 간다. 아래 질문에는 아직 답하지 않았다. 카드에서 고른 것으로 정해진 질문은 다시 묻지 않는다. "
        + "나머지는 질문 카드에 열려 있고, 답하면 다음에 이어 갈 때 받는다. 열려 있어도 서버가 그 답을 기다려 멈추지는 않는다. 답이 필요 없는 일을 먼저 한다. 그 답이 없으면 더 할 수 없을 때만 그 질문을 ask_user 로 다시 올리고 이 실행을 끝낸다. "
        + "무엇이든 새로 물으면 네가 앞에 올린 질문은 모두 닫히므로, 아직 답이 필요한 질문은 같은 호출의 questions 에 함께 넣는다. 답하지 않은 것을 허락으로 보지 않는다. 구매 승인은 카드의 마지막 선택만 받는다. ";
    /** 새 질문을 올려 답 없이 닫힌 앞 질문 앞에 둔다. 새 질문이 같은 것을 물었는지 서버는 모르므로 정해졌는지는 모델이 정한다. */
    static final String REPLACED_HEADER = "아래 질문은 뒤에 새 질문을 올려 답을 받지 못한 채 닫혔다. 뒤에 받은 답이나 카드에서 고른 것으로 정해졌으면 답을 받은 것으로 보고 다시 묻지 않는다. "
        + "지금 열려 있는 질문이 같은 것을 물으면 이 질문은 따로 묻지 않고 열린 질문의 안내를 따른다. 정해지지 않았고 그 답이 없으면 더 할 수 없을 때만 ask_user 로 한 번 묻고 이 실행을 끝낸다. 묻지 않고 끝내면 답을 기다리지 않고 일이 끝난다. 답하지 않은 것을 허락으로 보지 않는다. ";
    /** 사람이 아직 마지막 선택을 마치지 않았을 때 {@link #UNANSWERED_HEADER} 뒤에 둔다. */
    static final String CONFIRM_FIRST = "결제, 보내기, 지우기, 바깥 서비스에 저장하기를 묻던 질문이면 답을 받기 전에는 하지 않는다.";
    /** 결제까지 맡긴 마지막 선택을 누르기 전에 올라온 질문을 알릴 때 {@link #UNANSWERED_HEADER} 뒤에 둔다. 함께 넘기는 주문 제출 지시와 어긋나지 않게 이 구매의 결제만 뺀다. */
    static final String CONFIRM_OTHERS_FIRST = "이 구매의 결제 확인은 카드의 마지막 선택으로 끝났다. 보내기, 지우기, 바깥 서비스에 저장하기와 다른 결제는 답을 받기 전에 하지 않는다.";
    /** 마지막 선택을 누른 뒤에 올라온 질문을 알릴 때 둔다. 배송지가 다르다는 물음처럼 사람이 선택할 때 몰랐던 것이라 그 선택이나 오른 금액의 수락으로 정해지지 않는다. */
    static final String ASKED_AFTER_CHOICE = "아래 질문은 사람이 마지막 선택을 누른 뒤에 올라왔다. 마지막 선택과 금액 수락은 이 질문의 답이 아니다. "
        + "함께 받은 주문 제출 지시가 있어도 답을 받기 전에는 이 구매의 주문도 제출하지 않는다. 결제, 보내기, 지우기, 바깥 서비스에 저장하기도 하지 않는다.";
    /** 올라온 일의 답 뒤에 둔다. 기억에 남는 것은 서버가 저장한 것뿐이라 모델이 저장했다고 답하지 않게 한다(스펙 DECISION23). */
    static final String SAVED_ONLY_HINT = "이 일에서 기억에 저장되는 것은 위에 저장 결과로 적힌 것뿐이다. 기억 쓰기 도구를 부르지 않는다. "
        + "저장을 고른 답인데 저장 결과가 없으면 저장하지 않았다고 결과 글에 적는다.";

    private final DelegatedAskRepository asks;
    private final DelegatedSubtaskRepository subtasks;
    private final AgentExecutionRepository executions;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final ConversationRepository conversations;
    private final AgentService agents;
    private final NotificationService notifications;
    private final TextCipher cipher;
    private final JsonMapper mapper;
    private final UserExecutionLimiter limiter;
    private final TransactionTemplate transactions;
    private final Clock clock;
    /** 멈춤 표시를 볼 때만 꺼낸다. 위임 서비스가 실행 기록을 거쳐 하위 작업 저장과 이 서비스에 닿아 생성자로 받으면 순환한다. */
    private final ObjectProvider<AgentDelegationService> delegations;
    private final SubtaskTexts texts;
    private final CheckNotificationPolicy notificationPolicy;
    private final AskedWorkPromotion promotion;
    private final ResultDeliveryReads resultDeliveries;
    private final DeferredAskNotices deferredNotices;
    private final CardMemories cardMemories;


    /** 같은 사용자 잠금의 한 트랜잭션에서 질문 자격을 확인하고 질문과 알림을 적는다. */
    public AskOutcome ask(Long userId, Long executionId, AskContent content) {
        return limiter.underUserLock(userId, () -> transactions.execute(status -> {
            AgentExecution execution = executions.findById(executionId).orElseThrow();
            Long subtaskId = subtaskExecutions.findSubtaskId(executionId);
            if (!userId.equals(execution.userId()) || subtaskId == null && execution.delegationKey() == null) {
                return AskOutcome.NOT_DELEGATED;
            }
            if (!asks.findByIds(List.of(executionId)).isEmpty()) {
                return AskOutcome.ALREADY_ASKED;
            }
            DelegatedSubtask subtask = subtaskId == null ? null : subtasks.findById(subtaskId).orElse(null);
            DelegationRuns runs = delegations.getObject().runs();
            if (subtaskId != null && (subtask == null || subtask.status().terminal())
                || execution.status() != ExecutionStatus.RUNNING || runs.stopping(execution)) {
                return AskOutcome.STOPPING;
            }
            boolean childRunning = executions.findByParentExecutionIdInAndDelegationKeyIsNotNullOrderByIdAsc(List.of(executionId))
                .stream()
                .anyMatch(child -> child.status() == ExecutionStatus.RUNNING);
            if (childRunning) {
                return AskOutcome.CHILDREN_RUNNING;
            }
            if (subtaskId != null) {
                return open(executionId, content) ? AskOutcome.OPENED : AskOutcome.ALREADY_ASKED;
            }
            return promotion.open(execution, runs, () -> open(executionId, content));
        }));
    }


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


    /** 위임이 질문을 올려 같은 호출 중에 일로 올라왔을 수 있어 저장한 번호를 읽는다. */
    public boolean inWork(Long executionId) {
        return subtaskExecutions.findSubtaskId(executionId) != null;
    }


    public boolean inPromotedWork(Long executionId) {
        Long id = subtaskExecutions.findSubtaskId(executionId);
        return id != null && subtasks.findById(id).map(DelegatedSubtask::promoted).orElse(false);
    }


    /** 별도로 올라온 일과 그 결과 답의 실행에서는 기억을 읽기만 한다. */
    @Override
    public boolean memoryReadOnly(Long executionId, Long rootId) {
        return inPromotedWork(executionId) || resultDeliveries.workOfAttempt(rootId)
            .flatMap(subtasks::findById).map(DelegatedSubtask::promoted).orElse(false);
    }


    /**
     * 일의 결과를 전하는 비서 답의 실행인가. 그 답이 다시 맡긴 하위 실행과 일 자체의 실행은 아니다. 예매와 딸린 기록의 묶음만 쓰게 할 때 본다
     * ({@code docs/features/proactive/linked-change/design.md} 의 「결과 답에서 묶음 쓰기」).
     */
    public boolean deliversWorkResult(Long executionId, Long rootId) {
        return executionId.equals(rootId) && resultDeliveries.workOfAttempt(rootId).isPresent();
    }


    /**
     * 그 줄들 가운데 끝 상태가 아닌 줄에 답을 기다리는 질문이 있는가. 일 단위 기다림이 질문이 생기면 바로 풀린다(스펙 DECISION16). 사람이 고르기 카드에서 골라
     * 지나온 질문은 열려 있어도 줄을 막지 않으므로 세지 않는다.
     */
    public boolean asking(Collection<DelegatedSubtask> rows) {
        return rows.stream().filter(row -> !row.status().terminal()).anyMatch(row -> !blockingIn(row).isEmpty());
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
        Long subtaskId = subtaskExecutions.findSubtaskId(executionId);
        DelegatedSubtask subtask = subtaskId == null ? null : subtasks.findById(subtaskId).orElse(null);
        if (subtask == null || subtask.status().terminal()) {
            return false;
        }
        List<DelegatedAskRow> open = openIn(subtask);
        if (open.isEmpty()) {
            return false;
        }
        Set<Long> inside = DelegationRuns.idsUnder(executionId, executions.findByRootExecutionId(rootId));
        return open.stream().anyMatch(row -> inside.contains(row.getExecutionId()));
    }


    /**
     * 그 줄에서 답을 기다리는 질문의 이름이다. 고르기 카드에서 골라 지나온 질문은 뺀다. 맡은 에이전트가 쓴 글이라 감싸지 않은 채다. 끝 상태인 줄은 빈 목록이다.
     */
    List<String> openTitles(DelegatedSubtask row) {
        if (row.status().terminal()) {
            return List.of();
        }
        return blockingIn(row).stream()
            .map(this::content)
            .flatMap(Optional::stream)
            .flatMap(content -> content.questions().stream())
            .map(AskContent.Question::title)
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
     * 그 실행에 질문을 올리고 알림을 만든다. 질문 저장과 알림 줄이 함께 되거나 함께 안 되도록 부르는 쪽의 트랜잭션에 참여한다.
     *
     * @return 올렸다. 이미 질문을 올린 실행이면 거짓
     * @throws IllegalArgumentException 카드로 그릴 수 없는 질문이다. {@link AskContent#problems} 가 까닭이다
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean open(Long executionId, AskContent content) {
        List<String> problems = content.problems();
        if (!problems.isEmpty() || content.hasAnswers() || !content.savesShown()) {
            throw new IllegalArgumentException("ask is not drawable: " + problems);
        }
        AgentExecution execution = executions.findById(executionId).orElseThrow();
        Instant now = now();
        Sealed sealed = seal(execution.userId(), executionId, content);
        if (asks.open(executionId, sealed.text(), sealed.keyId(), now) == 0) {
            return false;
        }
        resolveReplaced(execution);
        notifyAsked(execution, content, now);
        return true;
    }


    /**
     * 그 하위 작업의 넘기기와 승인 기다림에 질문의 기다림을 합친다. 하위 작업의 실행(자신과 손자) 가운데 열린 질문이 있으면 사람 손을 기다린다. 하위 작업 자신의
     * 실행이 물었고 {@code since} 뒤에 답했으면 그 답이 넘길 글이다(설계 「멈춤과 이어 가기」). 하위 작업이 끝 상태가 아닐 때 부른다.
     *
     * <p>사람이 고르기 카드에서 골랐으면 열린 질문이 막지 않는다. 그렇게 이어 간 뒤에도 그 질문은 막지 않지만 열려 있어 답을 받는다(설계 「고르기 카드와 겹친 질문」).
     */
    SubtaskWaitState merge(DelegatedSubtask subtask, Instant since, SubtaskWaitState base) {
        List<DelegatedAskRow> rows = current(subtask);
        if (rows.isEmpty()) {
            return base;
        }
        boolean open = !base.picked() && rows.stream().anyMatch(row -> row.getAnsweredAt() == null && !passed(subtask, row, since));
        String answered = resumeInput(subtask, rows, since);
        List<String> inputs = new ArrayList<>(base.inputs());
        if (!answered.isEmpty()) {
            inputs.add(answered);
        }
        return new SubtaskWaitState(base.human() || open, base.executing(), inputs, base.timedOut(), base.picked(), base.purchaseChosenAt(), base.pending());
    }


    /**
     * 다시 실행할 때 넘길 자기 질문의 답 글이다. 기준 실행({@code since}) 뒤에 답한, 하위 작업 자신의 실행이 물은 질문만 넣는다. 손자의 질문은 손자 이어
     * 가기가 다룬다.
     *
     * @return 넘길 답이 없으면 빈 글
     */
    String resumeInput(DelegatedSubtask subtask, Instant since) {
        return resumeInput(subtask, current(subtask), since);
    }


    /**
     * 답하지 않은 채 지나온 질문과 새 질문이 대신해 답 없이 닫힌 질문을 이어 가는 실행에 알리는 글이다. 없으면 빈 글이다. 질문 글은 손자가 쓴 것일 수 있어 감싼다.
     *
     * @param purchaseChosenAt 결제까지 맡긴 마지막 선택이 아직 살아 있으면 그것을 누른 시각, 아니면 null. 알릴 질문이 있을 때만 읽는다
     */
    String unansweredInput(DelegatedSubtask subtask, Instant since, Supplier<Instant> purchaseChosenAt) {
        if (since == null) {
            return "";
        }
        // 이 실행은 이제 시작하므로 기준 실행까지 올린 질문은 모두 지나온 것이다
        List<DelegatedAskRow> all = asks.findBySubtask(subtask.id());
        List<DelegatedAskRow> rows = all.stream()
            .filter(row -> row.getAnsweredAt() == null && !closedQuestion(row, subtask.queuedAt()) && askedInSucceededRun(subtask, row))
            .toList();
        if (questionLines(rows).isEmpty()) {
            return "";
        }
        Instant chosenAt = purchaseChosenAt.get();
        return Stream.of(withGuide(UNANSWERED_HEADER, rows.stream().filter(row -> !replaced(row, all)).toList(), chosenAt),
            withGuide(REPLACED_HEADER, rows.stream().filter(row -> replaced(row, all)).toList(), chosenAt))
            .filter(part -> !part.isEmpty()).collect(Collectors.joining("\n\n"));
    }


    /** 답 없는 질문에 답 전에 하지 말 것을 붙인다. 마지막 선택을 누르기 전과 뒤에 올라온 질문은 안내가 다르다. 질문이 없으면 빈 글이다. */
    private String withGuide(String header, List<DelegatedAskRow> rows, Instant chosenAt) {
        if (questionLines(rows).isEmpty()) {
            return "";
        }
        if (chosenAt == null) {
            return header + CONFIRM_FIRST + "\n" + ExternalData.wrap(questionLines(rows));
        }
        String before = questionLines(rows.stream().filter(row -> row.getAskedAt().isBefore(chosenAt)).toList());
        String after = questionLines(rows.stream().filter(row -> !row.getAskedAt().isBefore(chosenAt)).toList());
        return header + Stream.of(before.isEmpty() ? "" : CONFIRM_OTHERS_FIRST + "\n" + ExternalData.wrap(before),
            after.isEmpty() ? "" : ASKED_AFTER_CHOICE + "\n" + ExternalData.wrap(after)).filter(part -> !part.isEmpty()).collect(Collectors.joining("\n\n"));
    }


    private String questionLines(List<DelegatedAskRow> rows) {
        return rows.stream()
            .map(this::content)
            .flatMap(Optional::stream)
            .flatMap(content -> content.questions().stream())
            .map(question -> "- " + question.title() + ": " + question.text())
            .collect(Collectors.joining("\n"));
    }


    /** 시작하는 실행의 입력에 들지 않았을 수 있는 답을 그 실행 뒤의 답으로 넘긴다. 답 저장과 같은 사용자 잠금에서 부른다. */
    void carryAnswers(Long subtaskId, Long executionId, Instant startedAt, Instant now) {
        executions.findById(executionId).ifPresent(execution -> asks.carryAnswers(subtaskId, execution.hermesSessionId(), startedAt, now));
    }


    /**
     * 열린 채 지나온 질문이다. 질문이 열려 있으면 실행이 성공해도 멈추므로, 성공한 실행이 올린 질문 뒤에 하위 작업 자신의 실행이 또 시작했다면 사람이 고르기 카드에서 골라 이어 간
     * 것이다. 실패해서 다시 한 실행은 손자의 질문을 여전히 기다린다.
     */
    private boolean passed(DelegatedSubtask subtask, DelegatedAskRow row, Instant since) {
        return since != null && row.getAskedAt().isBefore(since) && askedInSucceededRun(subtask, row);
    }


    private boolean askedInSucceededRun(DelegatedSubtask subtask, DelegatedAskRow row) {
        return subtaskExecutions.countSucceededOwnAt(subtask.id(), subtask.correlationSessionId(), row.getAskedAt()) > 0;
    }


    /**
     * 다음 시도가 이어 갈 손자 질문이다. 지금 지시로 올린 손자 질문 가운데 답했지만 아직 이어 가지 않은 것이고, 여럿이면 먼저 답한 것이다. 이어 갔다는 것은 그 손자
     * session 으로 답한 뒤에 시작한 실행이 끝났거나 아직 돈다는 뜻이다. Hermes 가 바빴거나 제출 전에 멈췄거나 브라우저 차례를 기다리는 시도는 뺀다
     * (설계 「손자의 질문」 의 다음 시도의 대상).
     */
    Optional<DelegatedAskRow> nextGrandchild(DelegatedSubtask subtask) {
        return current(subtask).stream()
            .filter(row -> grandchild(subtask, row) && row.getAnsweredAt() != null && row.getHermesSessionId() != null)
            .filter(row -> subtaskExecutions.countStartedInSessionSince(subtask.id(), row.getHermesSessionId(), row.getAnsweredAt()) == 0)
            .min(Comparator.comparing(DelegatedAskRow::getAnsweredAt).thenComparing(DelegatedAskRow::getExecutionId));
    }


    /** 손자 이어 가기의 입력이다. 그 손자 질문의 답 글만 넣는다. 넘기기와 승인의 글은 하위 작업 자신의 다음 시도가 받는다. */
    String grandchildInput(DelegatedSubtask subtask, DelegatedAskRow row) {
        return answered(subtask, List.of(row));
    }


    /** 그 하위 작업의 지금 지시로 올린 질문이다. */
    private List<DelegatedAskRow> current(DelegatedSubtask subtask) {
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
    private static boolean closedQuestion(DelegatedAskRow row, Instant queuedAt) {
        return stale(row, queuedAt) || failedQuestion(row);
    }


    /**
     * 같은 session 이 뒤에 질문을 다시 올렸다. 답하지 않은 앞 질문은 새 질문이 대신한다. 새 질문이 답 없이 실패한 실행의 것이면 함께 닫혀 답할 질문이 남지 않으므로
     * 대신하지 않는다. {@link DelegatedAskRepository} 의 쿼리도 같은 규칙이다.
     */
    private static boolean replaced(DelegatedAskRow row, List<DelegatedAskRow> rows) {
        return row.getAnsweredAt() == null && rows.stream().anyMatch(later -> Objects.equals(later.getSubtaskId(), row.getSubtaskId())
            && Objects.equals(later.getHermesSessionId(), row.getHermesSessionId()) && later.getAskedAt().isAfter(row.getAskedAt())
            && !failedQuestion(later));
    }


    /** 새 질문이 대신한 앞 질문의 알림을 읽음으로 바꾼다. */
    private void resolveReplaced(AgentExecution execution) {
        Long subtaskId = subtaskExecutions.findSubtaskId(execution.id());
        if (subtaskId == null) {
            return;
        }
        List<DelegatedAskRow> rows = asks.findBySubtask(subtaskId);
        rows.stream().filter(row -> replaced(row, rows)).forEach(row -> deferredNotices.resolve(execution.userId(), row));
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


    /** 사용자가 카드에서 직접 고른 답이다. 저장 선택지를 골랐으면 카드에 보인 내용을 답과 한 트랜잭션에서 기억에 남긴다. 그 밖은 {@link #answer} 와 같다. */
    public void answerOnCard(Long userId, DelegatedAskRow row, AskContent answered) {
        answer(userId, row, answered, RunOrigin.INHERITED, () -> cardMemories.lockWrites(userId), save -> saveShown(row, save));
    }


    /**
     * 답을 적고 알림을 읽음으로 바꾼다. 카드에서 직접 고른 답이 아니므로 저장 선택지의 이름이 와도 기억에 남기지 않는다. 그만두기와 같은 사용자 잠금의 트랜잭션에서 하위 작업 상태를 본 뒤 적으므로, 그만둔 뒤에는 답이 적히지 않는다. 두 창에서
     * 함께 답해도 조건부 갱신으로 하나만 적힌다(rule-68). 잠금을 놓기 전에 커밋한다.
     *
     * @param replier 답을 넘긴 실행의 출처. 참인 값을 이어 갈 하위 작업 줄과 그 뒤에 이어지는 줄에 함께 적는다. 사람이 카드에서 답하면 둘 다 거짓이다
     * @throws ApiException 그 하위 작업이 끝났거나 고쳐 다시 줄 섰으면 {@code ASK_CLOSED}, 이미 답했으면 {@code ASK_ALREADY_ANSWERED}
     */
    public void answer(Long userId, DelegatedAskRow row, AskContent answered, RunOrigin replier) {
        answer(userId, row, answered, replier, () -> {
        }, save -> AskSaveResult.NOT_ON_CARD);
    }


    private void answer(
        Long userId, DelegatedAskRow row, AskContent answered, RunOrigin replier, Runnable lockFirst, Function<AskSave, AskSaveResult> settle) {
        limiter.underUserLock(userId, () -> transactions.execute(status -> {
            lockFirst.run();
            // 호출자가 질문을 읽고 잠금을 얻는 사이에 실패하거나 이미 답했을 수 있다.
            DelegatedAskRow current = find(row.getSubtaskId(), row.getExecutionId())
                .filter(question -> Objects.equals(question.getUserId(), userId))
                .orElseThrow(() -> new ApiException(ErrorCode.ASK_CLOSED, "this question has ended"));
            DelegatedSubtask subtask = subtasks.findById(current.getSubtaskId()).orElse(null);
            if (subtask == null || subtask.status().terminal() || closedQuestion(current, subtask.queuedAt())
                || replaced(current, asks.findBySubtask(subtask.id()))) {
                throw new ApiException(ErrorCode.ASK_CLOSED, "the work of this question has ended");
            }
            if (current.getAnsweredAt() != null) {
                throw new ApiException(ErrorCode.ASK_ALREADY_ANSWERED, "this question is already answered");
            }
            Sealed sealed = seal(userId, current.getExecutionId(), answered.settling(settle));
            if (asks.answer(current.getExecutionId(), sealed.text(), sealed.keyId(), now()) == 0) {
                throw new ApiException(ErrorCode.ASK_CLOSED, "this question has ended");
            }
            deferredNotices.resolve(userId, current);
            if (replier.fromUnattendedWork() || replier.viewOnly()) {
                // 뒤 줄은 이 답으로 만든 결과를 받아 돌므로 다시 하기와 같이 함께 적는다
                Set<Long> followers = Set.copyOf(SubtaskOrder.withDependents(subtasks.findByWorkIdOrderBySeqAsc(subtask.workId()), subtask.id()));
                if (replier.fromUnattendedWork()) {
                    subtasks.markUnattendedEdit(followers);
                }
                if (replier.viewOnly()) {
                    subtasks.markViewOnlyEdit(followers);
                }
            }
            return null;
        }));
    }


    /** 답을 적는 트랜잭션에서 부른다. 답이 적히지 않으면 저장도 되돌아간다. */
    private AskSaveResult saveShown(DelegatedAskRow row, AskSave save) {
        return cardMemories.save(new CardMemory(row.getUserId(), row.getAgentId(), row.getConversationId(), row.getExecutionId(),
            save.title(), save.content(), save.collection(), save.external(), save.replacesId(), save.replacesRevision()))
            .map(outcome -> switch (outcome) {
                case REMEMBERED -> AskSaveResult.SAVED;
                case UPDATED -> AskSaveResult.UPDATED;
                case ALREADY_KNOWN -> AskSaveResult.ALREADY_KNOWN;
                case SECRET_REFUSED -> AskSaveResult.SECRET_REFUSED;
                default -> AskSaveResult.NOT_SAVED;
            }).orElse(AskSaveResult.CHANGED);
    }


    /**
     * 닫힌 질문의 알림을 읽음으로 바꾼다. 하위 작업이 끝 상태이면 답하지 않은 모든 질문, 고쳐 맡겨 다시 줄 섰으면 그 앞의 질문이다. 하위 작업을 옮긴 트랜잭션
     * 안에서 부르거나, 그만두기와 고치기의 정리가 트랜잭션 밖에서 부른다. 여러 번 불러도 같다.
     */
    @Transactional
    public void resolveClosed(Long userId, Long subtaskId) {
        DelegatedSubtask subtask = subtasks.findById(subtaskId).orElse(null);
        if (subtask == null) {
            return;
        }
        asks.findBySubtask(subtaskId).stream()
            .filter(row -> row.getAnsweredAt() == null && (subtask.status().terminal() || closedQuestion(row, subtask.queuedAt())))
            .forEach(row -> deferredNotices.resolve(userId, row));
    }


    private String resumeInput(DelegatedSubtask subtask, List<DelegatedAskRow> rows, Instant since) {
        return answered(subtask, rows.stream()
            .filter(row -> row.getAnsweredAt() != null && (since == null || row.getAnsweredAt().isAfter(since)))
            .filter(row -> !grandchild(subtask, row))
            .toList());
    }


    /** 하위 작업 안에서 맡긴 실행(손자)의 질문이다. 부모 실행이 같은 하위 작업에 있다. */
    private static boolean grandchild(DelegatedSubtask subtask, DelegatedAskRow row) {
        return Objects.equals(row.getParentSubtaskId(), row.getSubtaskId())
            || subtask.promoted() && row.getParentExecutionId() == null
                && !Objects.equals(row.getHermesSessionId(), subtask.correlationSessionId());
    }


    /** 질문마다 {@code <header>: <고른 답>} 한 줄이다. 웹의 카드 답 형식과 같은 모양이다. 고른 저장이 있으면 그 결과를 뒤에 한 줄씩 붙인다. */
    private static String answerLines(AskContent content) {
        StringBuilder lines = new StringBuilder();
        for (int index = 0; index < content.questions().size(); index++) {
            lines.append('\n').append(content.questions().get(index).title()).append(": ")
                .append(String.join(", ", content.answers().get(index)));
        }
        content.settledSaves().forEach(save -> lines.append('\n').append(save.resultLine()));
        return lines.toString();
    }


    /** 답한 질문들의 답 글이다. 사람이 맡긴 일이어도 카드의 저장 결과가 있으면 기억에 남기라는 말을 붙이지 않는다. 서버가 이미 저장했거나 저장하지 않기로 했다. */
    private String answered(DelegatedSubtask subtask, List<DelegatedAskRow> rows) {
        List<AskContent> contents = rows.stream().flatMap(row -> content(row).stream()).filter(AskContent::hasAnswers).toList();
        if (contents.isEmpty()) {
            return "";
        }
        boolean settled = contents.stream().anyMatch(content -> !content.settledSaves().isEmpty());
        String hint = subtask.promoted() ? "\n" + SAVED_ONLY_HINT : settled ? "" : "\n" + REMEMBER_HINT;
        return ANSWERED_HEADER + contents.stream().map(DelegatedAsks::answerLines).collect(Collectors.joining()) + hint;
    }


    private void notifyAsked(AgentExecution execution, AskContent content, Instant now) {
        if (execution.conversationId() == null || notificationPolicy.deferDelegatedQuestion(execution, now)) {
            return;
        }
        conversations.findById(execution.conversationId()).ifPresent(conversation -> {
            String title = agents.findById(execution.agentId()).map(Agent::name).orElse("맡은 에이전트");
            NoticeBody body = NoticeBody.model(content.questions().getFirst().title());
            NotificationTarget target = new NotificationTarget(NotificationTargetType.CONVERSATION, conversation.publicId());
            UUID source = DeferredAskNotices.individualSource(execution.id());
            if (notificationPolicy.sendsAfterQuiet(execution)) {
                // 저장한 바로 뒤에 조용한 시간이 시작돼도 이 질문의 푸시는 사라지지 않는다
                notifications.notifyAfterQuiet(execution.userId(), NotificationKind.DELEGATED_QUESTION, title, body, target, source);
            } else {
                notifications.notifyOnce(execution.userId(), NotificationKind.DELEGATED_QUESTION, title, body, target, source);
            }
            asks.markNotified(execution.id(), now);
        });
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


    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }


    private record Sealed(String text, Long keyId) {
    }
}
