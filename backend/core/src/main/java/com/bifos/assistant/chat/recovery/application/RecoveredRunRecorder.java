package com.bifos.assistant.chat.recovery.application;

import com.bifos.assistant.runtime.application.dto.RunOutcome;
import com.bifos.assistant.chat.turn.application.TurnSteers;
import com.bifos.assistant.chat.nextturn.application.dto.DelegationFinished;
import com.bifos.assistant.chat.nextturn.application.port.DelegationOutputClip;
import com.bifos.assistant.chat.recovery.application.port.RecoveredAnswerGuard;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.artifact.application.ArtifactAutoVault;
import com.bifos.assistant.chat.artifact.application.ArtifactService;
import com.bifos.assistant.chat.conversation.application.ConversationWriter;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.reply.domain.NoticeSummary;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.chat.recovery.application.dto.RecoveredRunKind;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.ExecutionEventRecorder;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.EventObservation;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 기동할 때 {@code RUNNING} 으로 남은 실행 줄 하나에 Hermes 의 답을 적는다(ADR-061).
 *
 * <p>실행 줄은 보통 turn 과 같은 기록 경로({@link ExecutionRecorder})로 적는다. 종류마다 함께 적는 것이 다르고,
 * 그 표는 {@code docs/features/chat/chat/flow.md} 의 「기동할 때 남은 실행 정리」 가 갖는다.
 *
 * <p><b>같은 실행을 몇 번 적으려 해도 한 번만 적힌다.</b> 근거는 실행 줄 하나다. 트랜잭션에서 그 줄을 잠그고
 * {@code RUNNING} 이 아니면 아무것도 하지 않는다. 메시지와 session 은 그 트랜잭션 안에서만 적는다. 끝 사건과
 * 결과물 묶기와 알림은 트랜잭션이 끝난 뒤, 실제로 적었을 때만 한다.
 *
 * <p>끝 사건과 결과물 묶기와 알림은 커밋 뒤에 한 번만 한다. 커밋과 그 일들 사이에 프로세스가 죽으면 다시 하지
 * 않는다. 줄이 이미 끝난 상태라 다음 기동이 그 줄을 다시 적지 않기 때문이다. 위임 결과만은 전했다는 표시가 실행
 * 줄에 있어 기동 뒤 깨우기가 전한다.
 *
 * <p>그 실행 줄을 이은 전달 시도는 실행 줄을 적는 트랜잭션에서 함께 닫는다(ADR-075). 둘이 함께 적히거나 함께 되돌아간다.
 *
 * <p>Hermes 에 묻고 기다리는 것, turn 잠금, 대기 줄을 멈추는 것은 여기서 하지 않는다. 부르는 쪽이 한다. 다시
 * 붙어 끝난 대화 turn 은 추천 질문 갱신을 돌리지 않는다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class RecoveredRunRecorder {

    /** 물을 곳도 이어 갈 곳도 없는 실행에 적는 오류 코드다. */
    private static final String ORPHANED = "ORPHANED";

    private final TransactionTemplate transactions;
    private final AgentExecutionRepository executionRepository;
    private final ExecutionRecorder executions;
    private final ExecutionEventRecorder eventRecorder;
    private final ExecutionEventRepository executionEvents;
    private final AgentService agents;
    private final ConversationRepository conversations;
    private final ConversationWriter conversationWriter;
    private final ChatMessageRepository messages;
    private final DelegationOutputClip delegationOutput;
    private final ArtifactService artifacts;
    private final ArtifactAutoVault autoVault;
    private final ConversationEventHub hub;
    private final ApplicationEventPublisher events;
    private final ResultDeliveryRecorder resultDeliveries;
    private final ResultDeliveryReads deliveryReads;
    private final TurnSteers steers;
    /** 답을 그대로 남기면 안 되는 turn 을 가린다. 구현이 없으면 모든 답을 남긴다. */
    private final List<RecoveredAnswerGuard> answerGuards;

    private final Clock clock;


    /**
     * 끝난 결과를 적는다. 이미 끝난 줄이면 거짓이다.
     *
     * <p>실제로 돈 모델을 알려고 Hermes 세션을 한 번 조회할 수 있다. 실행 줄을 잠그기 전에 끝내고, 잠근 뒤에 아직 {@code RUNNING} 인지 다시
     * 본다. 이미 끝난 줄이면 조회하지 않는다.
     *
     * <p>적다가 예외가 나면 그 트랜잭션에서 적은 것이 모두 되돌아가고 예외가 그대로 올라간다. 줄이
     * {@code RUNNING} 으로 남으므로 부르는 쪽이 다시 적을 수 있다.
     */
    public boolean settle(Long executionId, RunResult result) {
        AgentExecution seen = executionRepository.findById(executionId).orElse(null);
        if (seen == null || seen.status() != ExecutionStatus.RUNNING) {
            return false;
        }
        Optional<SessionRuntime> served = agents.findById(seen.agentId())
            .map(agent -> executions.served(
                seen, agent, result, ModelChoice.stored(seen.provider(), seen.model(), seen.reasoningEffort())));
        boolean finished = finishOnce(
            executionId,
            row -> served
                .map(runtime -> settleLocked(row, result, runtime))
                .orElseGet(() -> failLocked(row, ORPHANED)));
        if (finished) {
            settleSteer(executionId, result);
        }
        return finished;
    }


    /** 사건을 받던 프로세스가 사라졌다. 이 실행이 도는 동안에도 받지 못한 도구 사건이 있을 수 있음을 남긴다. */
    public void interruptObservation(Long executionId) {
        transactions.executeWithoutResult(status -> executions.interruptEventObservation(executionId));
    }


    /** Hermes 의 결과 없이 FAILED 로 적는다. 이미 끝난 줄이면 거짓이다. 끝 사건의 detail 은 그 오류 코드다. */
    public boolean failWithout(Long executionId, String errorCode) {
        boolean finished = finishOnce(executionId, row -> failLocked(row, errorCode));
        if (finished) {
            settleSteer(executionId, null);
        }
        return finished;
    }


    /**
     * 이 호출이 적은 줄이 대화 turn 의 루트면 그 turn 의 steer 말풍선을 끝난 방식대로 정리한다(ADR-20261116 / run-steer). 다른 쪽이 이미
     * 적은 줄은 그쪽이 정리했다. 자식 줄은 말풍선이 없다. 정리는 실패해도 예외를 올리지 않는다.
     */
    private void settleSteer(Long executionId, RunResult result) {
        executionRepository.findById(executionId)
            .filter(row -> row.id().equals(row.treeRootId()) && row.conversationId() != null)
            .ifPresent(row -> steers.settleRecovered(row.id(), row.conversationId(), result));
    }


    /**
     * 남은 실행의 종류를 정한다.
     *
     * <p>위임 실행은 부모 대화에 결과를 전하므로 먼저 구분한다.
     */
    public RecoveredRunKind kindOf(AgentExecution row) {
        if (row.delegationKey() != null) {
            return RecoveredRunKind.DELEGATION;
        }
        if (row.parentExecutionId() == null && row.conversationId() != null) {
            return RecoveredRunKind.CHAT_TURN;
        }
        return RecoveredRunKind.AUXILIARY;
    }


    /**
     * 실행 줄을 잠그고 {@code RUNNING} 일 때만 적은 뒤, 트랜잭션이 끝나고 나서 끝 사건과 알림을 낸다.
     *
     * @param write 잠근 줄을 받아 적고, 트랜잭션 뒤에 할 일을 돌려준다
     */
    private boolean finishOnce(Long executionId, Function<AgentExecution, Written> write) {
        Written written = transactions.execute(status -> {
            Written locked = executionRepository
                .lockById(executionId)
                .filter(row -> row.status() == ExecutionStatus.RUNNING)
                .map(row -> {
                    if (row.eventObservation() == EventObservation.OBSERVING) {
                        row.finishEventObservation(false);
                    }
                    return row;
                })
                .map(write)
                .orElse(null);
            if (locked != null) {
                resultDeliveries.finishByExecution(locked.row());
            }
            return locked;
        });
        if (written == null) {
            return false;
        }
        appendEndEvent(written);
        // 답에 결과물을 묶은 뒤에 알린다. 화면은 끝 사건을 받고 이력을 다시 읽는다.
        if (written.messageId() != null) {
            // 실행 줄은 대화 폴더를 만든 뒤에 생긴다. 그 시작 시각 뒤에 바뀐 HTML 은 모두 이 turn 의 것이다.
            artifacts.recordTurn(
                written.row().conversationId(),
                written.messageId(),
                written.row().startedAt());
            // 완료한 turn 만 자동 보관한다. 중지한 turn 의 파일은 완성본이라고 볼 수 없다.
            if (written.endEvent() == ExecutionEventType.RUN_COMPLETED) {
                autoVault.afterCompletedTurn(written.row().conversationId(), written.messageId());
            }
        }
        announce(written);
        return true;
    }


    private Written settleLocked(AgentExecution row, RunResult result, SessionRuntime served) {
        RecoveredRunKind kind = kindOf(row);
        if (kind == RecoveredRunKind.CHAT_TURN) {
            return settleChatTurn(row, result, served);
        }
        if (kind == RecoveredRunKind.DELEGATION) {
            return settleDelegation(row, result, served);
        }
        if (result.succeeded()) {
            AgentExecution saved = executions.completeServed(row, result, served, null);
            return new Written(saved, kind, ExecutionEventType.RUN_COMPLETED, null, null, null);
        }
        if (isCancelled(result)) {
            AgentExecution saved = executions.cancelServed(row, result, served, null);
            return new Written(
                saved, kind, ExecutionEventType.RUN_CANCELLED, null, null, null);
        }
        String code = errorCodeOf(result);
        AgentExecution saved = executions.failServed(row, result, served, code, null);
        return new Written(saved, kind, ExecutionEventType.RUN_FAILED, code, null, null);
    }


    /**
     * 대화에 적을 session 이다. {@code @} 맡김 turn(에이전트가 대화의 에이전트와 다른 루트 실행)은 새 session 으로 돌았으므로
     * 대화의 session 을 바꾸지 않게 null 이다(ADR-20261112 / mention-delegation).
     */
    private static String sessionOf(AgentExecution row, Conversation conversation, RunResult result) {
        if (row.agentId() != null && !row.agentId().equals(conversation.agentId())) {
            return null;
        }
        return blankToNull(result.sessionId());
    }


    private Written settleChatTurn(AgentExecution row, RunResult result, SessionRuntime served) {
        Conversation conversation = liveConversation(row);
        if (failsWithoutAnswer(row, result)) {
            String code = ErrorCode.EMPTY_ANSWER.name();
            AgentExecution saved = executions.failServed(row, result, served, code, null);
            ChatEvent notice = conversation == null ? null : ChatEvent.error(code, "the agent finished without an answer");
            return new Written(saved, RecoveredRunKind.CHAT_TURN, ExecutionEventType.RUN_FAILED, code, null, notice);
        }
        if (result.succeeded()) {
            AgentExecution saved = executions.completeServed(row, result, served, null);
            if (conversation == null) {
                return new Written(
                    saved, RecoveredRunKind.CHAT_TURN, ExecutionEventType.RUN_COMPLETED, null, null, null);
            }
            Long messageId = saveAnswer(saved, result.output() == null ? "" : result.output());
            conversationWriter.touchSession(conversation.id(), sessionOf(row, conversation, result), clock.instant());
            return new Written(
                saved,
                RecoveredRunKind.CHAT_TURN,
                ExecutionEventType.RUN_COMPLETED,
                null,
                messageId,
                ChatEvent.done(conversation.publicId(), messageId, saved.id()));
        }
        if (isCancelled(result)) {
            AgentExecution saved = executions.cancelServed(row, result, served, null);
            if (conversation == null) {
                return new Written(
                    saved, RecoveredRunKind.CHAT_TURN, ExecutionEventType.RUN_CANCELLED, null, null, null);
            }
            // 보통의 중지와 같은 규칙이다. 앞 프로세스가 모은 스트림 조각은 남아 있지 않아 대신 쓸 글이 없다.
            Long messageId = saveAnswer(saved, result.stoppedAnswer(row.runtime()));
            String sessionId = sessionOf(row, conversation, result);
            if (sessionId != null) {
                conversationWriter.touchSession(conversation.id(), sessionId, clock.instant());
            }
            return new Written(
                saved,
                RecoveredRunKind.CHAT_TURN,
                ExecutionEventType.RUN_CANCELLED,
                null,
                messageId,
                ChatEvent.stopped(conversation.publicId(), messageId, saved.id()));
        }
        String code = errorCodeOf(result);
        AgentExecution saved = executions.failServed(row, result, served, code, null);
        ChatEvent notice = conversation == null ? null : failureNotice(result);
        return new Written(saved, RecoveredRunKind.CHAT_TURN, ExecutionEventType.RUN_FAILED, code, null, notice);
    }


    /**
     * 사람이 연 turn 이 답 없이 성공으로 끝났는가. 보통 turn 은 한 번 다시 묻고도 비면 실패로 남긴다(answer-quality 스펙 REQ21). 여기서는 다시 물을 turn 이
     * 없어 바로 실패로 적고, 질문을 다시 시도할 수 있게 한다. 사람이 없는 실행과, 끼우지 못한 글이 돌아와 다음 차례를 여는 turn 은 보통 때처럼 성공으로 둔다.
     */
    private static boolean failsWithoutAnswer(AgentExecution row, RunResult result) {
        return result.succeededWithoutAnswer() && !row.unattended() && blankToNull(result.pendingSteer()) == null;
    }


    private Written settleDelegation(AgentExecution row, RunResult result, SessionRuntime served) {
        if (result.succeeded()) {
            AgentExecution saved = executions.completeServed(row, result, served, delegationOutput.clip(result.output()));
            return new Written(saved, RecoveredRunKind.DELEGATION, ExecutionEventType.RUN_COMPLETED, null, null, null);
        }
        if (isCancelled(result)) {
            AgentExecution saved = executions.cancelServed(row, result, served, delegationOutput.partial(result.output()));
            return new Written(saved, RecoveredRunKind.DELEGATION, ExecutionEventType.RUN_CANCELLED, null, null, null);
        }
        String code = errorCodeOf(result);
        AgentExecution saved = executions.failServed(row, result, served, code, null);
        return new Written(saved, RecoveredRunKind.DELEGATION, ExecutionEventType.RUN_FAILED, code, null, null);
    }


    /** Hermes 의 결과 없이 실패로 적는다. 사용량을 적지 않는다. */
    private Written failLocked(AgentExecution row, String errorCode) {
        RecoveredRunKind kind = kindOf(row);
        boolean turnRoot = kind == RecoveredRunKind.CHAT_TURN;
        ChatEvent notice = turnRoot && liveConversation(row) != null ? runFailed() : null;
        return new Written(
            executions.fail(row, errorCode), kind, ExecutionEventType.RUN_FAILED, errorCode, null, notice);
    }


    /** 그 실행의 대화다. 대화가 없거나 지워졌으면 null 이고, 그때는 실행 줄만 적는다. */
    private Conversation liveConversation(AgentExecution row) {
        if (row.conversationId() == null) {
            return null;
        }
        return conversations
            .findById(row.conversationId())
            .filter(conversation -> conversation.deletedAt() == null)
            .orElse(null);
    }


    /**
     * 답을 대화에 남기고 그 메시지 번호를 돌려준다. 그 실행의 메시지가 이미 있으면 남기지 않고 null 이다.
     *
     * <p>{@link RecoveredAnswerGuard} 가 막는 turn(먼저 살펴보기 turn)이면 답 대신 그 알림 줄 하나를 남기고 그 번호를
     * 돌려준다. 그 답은 검사하지 않은 글이기 때문이다. 답이 비었어도 그 줄은 남긴다. 가드가 빈 글을 주면 답도 알림 줄도 남기지 않고
     * null 이다. 사용자에게 바로 알리지 않는 자동 실행 살펴보기 turn 이다.
     *
     * <p>예약 작업이 연 turn 이면 보통 때처럼 답 끝의 알림용 요약 줄을 떼고 남긴다(알림 스펙 DECISION25).
     *
     * <p>그 밖의 turn 이 취소로 끝났고 답이 비었으면 아무것도 남기지 않고 null 이다.
     */
    private Long saveAnswer(AgentExecution row, String answer) {
        if (messages.existsByExecutionId(row.id())) {
            return null;
        }
        Long conversationId = row.conversationId();
        Instant now = clock.instant();
        Optional<String> notice = answerGuards.stream()
            .map(guard -> guard.noticeInsteadOfAnswer(row.id(), row.status()))
            .flatMap(Optional::stream)
            .findFirst();
        if (notice.isPresent() && notice.get().isEmpty()) {
            return null;
        }
        if (notice.isPresent()) {
            return messages.save(ChatMessage.fromSystem(conversationId, notice.get(), now))
                .id();
        }
        String text = isScheduledTurn(row) ? NoticeSummary.split(answer).text() : answer;
        if (row.status() == ExecutionStatus.CANCELLED && (text == null || text.isBlank())) {
            return null;
        }
        return messages.save(ChatMessage.fromAssistant(conversationId, text, row.id(), now)).id();
    }


    /**
     * 예약 작업이 연 turn 인가. 예약 발화는 끝날 때에야 실행 번호를 적어 발화 줄로는 찾지 못한다. 사람이 없는 대화 turn 은 예약 작업, 먼저 살펴보기, 결과
     * 전달뿐이고 살펴보기는 {@link RecoveredAnswerGuard} 가 먼저 가리므로, 결과 전달이 아니면 예약 작업이다.
     */
    private boolean isScheduledTurn(AgentExecution row) {
        return row.unattended() && !deliveryReads.isDeliveryTurn(row.id());
    }


    /**
     * 끝 사건을 그 실행의 마지막 순번 다음에 남긴다.
     *
     * <p>트랜잭션 밖에서 따로 저장한다. 사건은 관측용이라 저장이 실패해도 실행 줄과 메시지는 남아야 한다.
     * {@code ChatService} 와 {@code AgentRunner} 가 같은 판단을 한다.
     */
    private void appendEndEvent(Written written) {
        if (written.endEvent() == null) {
            return;
        }
        AgentExecution row = written.row();
        try {
            int sequence = executionEvents.lastSequence(row.id()) + 1;
            executionEvents.save(eventRecorder.record(row, written.endEvent(), written.detail(), sequence));
        } catch (RuntimeException ex) {
            log.warn("다시 정한 실행의 끝 사건을 남기지 못했다 executionId={}", row.id(), ex);
        }
    }


    /** 화면과 부모 대화에 끝났음을 알린다. 알리지 못해도 실행 줄은 이미 적혔으므로 로그만 남긴다. */
    private void announce(Written written) {
        AgentExecution row = written.row();
        try {
            if (written.notice() != null) {
                hub.publish(row.conversationId(), written.notice());
            }
            if (written.kind() == RecoveredRunKind.DELEGATION && row.conversationId() != null) {
                events.publishEvent(new DelegationFinished(row.conversationId(), row.id()));
            }
        } catch (RuntimeException ex) {
            log.warn("다시 정한 실행이 끝났음을 알리지 못했다 executionId={}", row.id(), ex);
        }
    }


    /** 보통 turn 이 실패했을 때 화면에 내는 오류와 같은 코드와 글이다. */
    private static ChatEvent failureNotice(RunResult result) {
        if (result.quotaExhausted()) {
            return ChatEvent.error(ErrorCode.MODEL_QUOTA_EXHAUSTED.name(), "the usage limit of the chosen model is reached");
        }
        return result.providerBlocked()
            ? ChatEvent.error(ErrorCode.PROVIDER_BLOCKED.name(), "every account of the chosen provider is blocked")
            : runFailed();
    }


    private static ChatEvent runFailed() {
        return ChatEvent.error(ErrorCode.HERMES_RUN_FAILED.name(), "the agent run did not complete");
    }


    private static boolean isCancelled(RunResult result) {
        return result.outcome() == RunOutcome.CANCELLED;
    }


    /** 보통 turn 이 실패한 실행 줄에 적는 것과 같은 오류 코드다. */
    private static String errorCodeOf(RunResult result) {
        if (result.providerBlocked()) {
            return ErrorCode.PROVIDER_BLOCKED.name();
        }
        return result.statusLabel() == null ? "UNKNOWN" : result.statusLabel().toUpperCase();
    }


    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }


    /**
     * 트랜잭션에서 적은 것과 그 뒤에 할 일이다.
     *
     * @param row 적은 실행 줄
     * @param endEvent 남길 끝 사건
     * @param detail 끝 사건의 detail. 실패면 오류 코드다
     * @param messageId 저장한 답 메시지. 저장하지 않았으면 null
     * @param notice 대화 단위 SSE 로 낼 사건. 내지 않으면 null
     */
    private record Written(
        AgentExecution row,
        RecoveredRunKind kind,
        ExecutionEventType endEvent,
        String detail,
        Long messageId,
        ChatEvent notice) {
    }
}
