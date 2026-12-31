package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.turn.application.dto.AnswerSaved;
import com.bifos.assistant.chat.reply.domain.NoticeSummary;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.chat.turn.application.dto.PendingTurn;
import com.bifos.assistant.chat.turn.application.dto.Routed;
import com.bifos.assistant.chat.turn.application.dto.SequenceCounter;
import com.bifos.assistant.chat.turn.application.dto.TaskStepsGuide;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.domain.AskFormat;
import com.bifos.assistant.chat.turn.application.port.CheckTurn;
import com.bifos.assistant.chat.artifact.application.ArtifactAutoVault;
import com.bifos.assistant.chat.artifact.application.ArtifactService;
import com.bifos.assistant.chat.conversation.application.ConversationSessions;
import com.bifos.assistant.chat.conversation.application.ConversationWriter;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.starter.application.StarterSuggestionService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.turn.application.dto.CheckAnswer;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.context.application.TurnDate;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunImage;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.dto.ExecutionContextSnapshot;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.application.ExecutionDeliveryWriter;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.responsetime.application.ResponseTimeRecorder;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;
import org.springframework.context.ApplicationEventPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** turn 의 명령과 실행 줄을 만들고 답과 종료 상태를 남긴다. */
@Component
@Slf4j
@RequiredArgsConstructor
class ChatTurnLifecycle {
    static final String SESSION_LOST_NOTICE = "에이전트가 앞 대화를 불러오지 못해 앞 내용을 이어받지 못했어요.";

    private final ConversationWriter conversationWriter;
    private final ConversationSessions sessions;
    private final ChatMessageRepository messages;
    private final ExecutionQuestions executionQuestions;
    private final ExecutionRecorder executions;
    private final ExecutionDeliveryWriter executionMarks;
    private final StarterSuggestionService starterSuggestions;
    private final ArtifactService artifacts;
    private final ArtifactAutoVault autoVault;
    private final Clock clock;
    private final TurnDate turnDate;
    private final ResultDeliveryRecorder resultDeliveries;
    private final ChatRunEvents chatRunEvents;
    private final AgentRuntimes runtimes;
    private final OpenWorkInstructions openWork;
    private final ResponseTimeRecorder responseTimes;
    private final TransactionTemplate transactions;
    private final AnswerSiteNotices siteNotices;
    private final ApplicationEventPublisher events;


    /**
     * 대화가 고른 값으로 명령과 실행 줄을 만든다. 사용자 메시지는 이미 저장돼 있다.
     *
     * <p>provider 와 모델은 앞에서 이미 정한 값이다. 고르지 않은 effort 만 null 로 보내 profile 의 설정값으로 돌게 둔다.
     *
     * <p>보낼 session 을 명령보다 먼저 정한다. 실행 줄에는 그 대화의 루트 session 을 적는다. 압축 교체 뒤에는
     * 보내는 session 과 적는 session 이 다르다(ADR-031).
     */
    PendingTurn begin(
        CurrentUser user,
        Routed routed,
        String text,
        List<RunImage> images,
        AssembledContext context,
        ExecutionContextSnapshot snapshot,
        ModelChoice choice,
        ModelTier modelTier,
        TurnIntent intent,
        Instant requestReceivedAt,
        Consumer<ChatEvent> onEvent) {
        Conversation conversation = routed.conversation();
        Agent agent = routed.agent();
        RunSession session = sessions.ensure(conversation);
        // 런타임을 바꾼 대화는 다른 런타임이 정한 세션 번호를 갖고 있다. 이어 가지 못하는 런타임이면 새 번호로 바꾼다
        if (!runtimes.continuesSession(agent.runtimeTarget(), session.runtimeSessionId())) {
            session = sessions.renew(conversation);
        }
        RunCommand command = new RunCommand(
            agent.runtimeTarget(),
            text,
            turnInstructions(user, context, intent),
            session.runtimeSessionId(),
            choice.provider(),
            choice.model(),
            choice.reasoningEffort(),
            images);
        AgentExecution execution = executions.start(
            user,
            conversation.executionConversation(),
            agent,
            null,
            null,
            snapshot,
            choice,
            null,
            session.correlationSessionId(),
            null,
            modelTier,
            requestReceivedAt);
        PendingTurn pending = new PendingTurn(
            user,
            conversation,
            agent,
            command,
            execution,
            new SequenceCounter(),
            new StringBuilder(),
            intent,
            onEvent);
        if (intent instanceof TurnIntent.DelegationResults results) {
            attachDeliveryExecution(results, pending);
        }
        // 사람이 없는 실행은 Hermes 에 보내기 전에 적는다. 도구 판정이 도는 중에 이 값을 읽는다.
        if (TurnIntent.unattended(intent)) {
            try {
                executionMarks.markUnattended(execution.id());
            } catch (RuntimeException ex) {
                chatRunEvents.failBeforeRun(pending, ex);
                throw ex;
            }
        }
        return pending;
    }


    /**
     * 먼저 살펴보기 turn 의 실행 줄을 살펴보기에 잇는다.
     *
     * <p>잇지 못하면 실행 줄을 실패로 적고 던진다. 잇지 않은 채 보내면 그 실행이 살펴보기 트리로 판정되지 않아 읽기 경계 밖에서
     * 돈다.
     */
    void startCheck(CheckTurn check, PendingTurn pending) {
        try {
            check.started(pending.execution().id(), pending.conversation().hermesRootSessionId());
        } catch (RuntimeException ex) {
            chatRunEvents.failBeforeRun(pending, ex);
            throw ex;
        }
    }


    /**
     * 자동 turn 의 실행을 전달 시도에 잇는다(ADR-075). 기억 쓰기가 금지된 결과 답은 이 연결로 도구를 막으므로, 연결을 확인한 뒤에만 시작한다.
     */
    private void attachDeliveryExecution(TurnIntent.DelegationResults results, PendingTurn pending) {
        Long executionId = pending.execution().id();
        try {
            boolean attached = resultDeliveries.attachExecution(results.attempt(), executionId);
            if (!attached && results.memoryReadOnly()) {
                throw new ApiException(ErrorCode.INTERNAL_ERROR, "could not attach read-only result delivery");
            }
        } catch (RuntimeException ex) {
            if (results.memoryReadOnly()) {
                chatRunEvents.failBeforeRun(pending, ex);
                throw ex;
            }
            log.warn("전달 시도에 실행 줄을 잇지 못했다 attempt={} executionId={}", results.attempt(), executionId, ex);
        }
    }


    ChatTurn finish(PendingTurn pending, RunResult result, ModelChoice requested) {
        Instant now = clock.instant();
        pending.conversation().rememberSession(result.sessionId(), now);
        conversationWriter.touchSession(
            pending.conversation().id(),
            result.sessionId() == null || result.sessionId().isBlank() ? null : result.sessionId(),
            now);

        String answer = result.output() == null ? "" : result.output();
        if (pending.intent() instanceof TurnIntent.ProactiveCheck proactive) {
            // 살펴보기 줄은 답을 남긴 뒤에야 끝난다. 그 사이 죽으면 ProactiveCheckRecovery 가 실패로 닫고 알리므로 답과 묶지 않는다
            AgentExecution execution = executions.complete(pending.execution(), pending.agent(), result, requested);
            chatRunEvents.append(pending, ExecutionEventType.RUN_COMPLETED, null);
            publishNotice(pending, saveSessionLost(pending, result));
            return finishCheck(pending, proactive.check(), execution.id(), answer);
        }
        // 답 끝의 알림용 요약 줄은 어느 turn 이든 대화에 남기지 않는다. 알림 본문으로 넘기는 것은 예약 작업뿐이다(알림 스펙 DECISION25)
        NoticeSummary notice = NoticeSummary.ofFinished(answer);
        Finished finished = saveAnswer(pending, result, requested, notice.text());
        chatRunEvents.append(pending, ExecutionEventType.RUN_COMPLETED, null);
        publishNotice(pending, finished.notice());
        starterSuggestions.refreshIfStale(pending.user(), pending.agent(), pending.execution().quotaScope() == QuotaScope.EVALUATION);
        return new ChatTurn(
            pending.conversation().id(),
            pending.conversation().publicId(),
            pending.execution().id(),
            finished.text(),
            finished.message().id(),
            false,
            pending.intent() instanceof TurnIntent.Scheduled ? notice.summary() : null);
    }


    /**
     * 실행의 완료와 답을 한 트랜잭션에서 적는다. 따로 적으면 그 사이 프로세스가 죽을 때 답이 사라지고, 기동 정리는 {@code RUNNING} 줄만 보므로 찾지 못한다.
     *
     * <p>응답 시간의 답 저장 시각과 처음 켠 사이트의 유지 안내 줄도 함께 적는다(응답 시간 추이 설계, login-keep 설계 「답 끝 안내 줄」). 저장하지 못하면
     * 실행이 {@code RUNNING} 으로 남지 않게 실패로 적고 예외를 그대로 올린다.
     */
    private Finished saveAnswer(PendingTurn pending, RunResult result, ModelChoice requested, String answer) {
        try {
            return executions.completeWith(pending.execution(), pending.agent(), result, requested, execution -> {
                Long executionId = execution.id();
                ChatMessage lost = saveSessionLost(pending, result);
                String text = siteNotices.append(pending.user().id(), pending.intent(), executionId, answer);
                ChatMessage message = messages.save(answerMessage(pending, text, executionId));
                responseTimes.answered(executionId, clock.instant());
                events.publishEvent(new AnswerSaved(executionId, execution.userId(), execution.conversationId()));
                return new Finished(lost, message, text);
            });
        } catch (RuntimeException ex) {
            try {
                executions.fail(pending.execution(), pending.agent(), result, requested, ErrorCode.INTERNAL_ERROR.name());
                chatRunEvents.append(pending, ExecutionEventType.RUN_FAILED, ErrorCode.INTERNAL_ERROR.name());
            } catch (RuntimeException failure) {
                // 줄이 RUNNING 으로 남아 다음 기동의 정리가 Hermes 에 물어 답을 다시 적는다
                ex.addSuppressed(failure);
            }
            throw ex;
        }
    }


    /** 런타임이 앞 세션을 불러오지 못해 새 세션으로 돌았으면 답 앞에 알림 줄을 남긴다(docs/features/platform/runtime-abstraction/spec.md DECISION21). 아니면 null 이다. */
    private ChatMessage saveSessionLost(PendingTurn pending, RunResult result) {
        return result.sessionLost()
            ? messages.save(ChatMessage.fromSystem(pending.conversation().id(), SESSION_LOST_NOTICE, clock.instant()))
            : null;
    }


    /** 저장한 알림 줄을 화면에 낸다. 커밋한 뒤에 부른다. */
    private static void publishNotice(PendingTurn pending, ChatMessage notice) {
        if (notice != null) {
            pending.onEvent().accept(ChatEvent.system(pending.conversation().publicId(), notice.id(), notice.content()));
        }
    }


    /**
     * 먼저 살펴보기 turn 의 답을 {@code check} 가 바꾼 글로 남긴다. 알림 줄이면 {@code system} 사건을 낸다.
     *
     * <p>추천 질문 갱신을 띄우지 않는다. 사용자의 질문이 없는 turn 이다.
     */
    ChatTurn finishCheck(PendingTurn pending, CheckTurn check, Long executionId, String output) {
        CheckAnswer checked = check.answer(executionId, output);
        Conversation conversation = pending.conversation();
        if (checked.omit()) {
            return new ChatTurn(conversation.id(), conversation.publicId(), executionId, "", null, false);
        }
        ChatMessage message;
        if (checked.notice()) {
            message = messages.save(ChatMessage.fromSystem(conversation.id(), checked.text(), clock.instant()));
            pending.onEvent().accept(ChatEvent.system(conversation.publicId(), message.id(), message.content()));
            return new ChatTurn(conversation.id(), conversation.publicId(), executionId, checked.text(), message.id(), false);
        }
        // 답 줄로 남기면 처음 켠 사이트의 유지 안내를 붙이고 같은 트랜잭션에서 보인 사이트를 적는다. 알림 줄에는 붙이지 않는다(login-keep 설계 DECISION17)
        String[] text = new String[1];
        message = transactions.execute(status -> {
            text[0] = siteNotices.append(pending.user().id(), pending.intent(), executionId, checked.text());
            return messages.save(answerMessage(pending, text[0], executionId));
        });
        return new ChatTurn(conversation.id(), conversation.publicId(), executionId, text[0], message.id(), false);
    }


    /** 중지로 끝난 turn 을 적는다. 취소와 멈춘 자리까지의 답은 {@link #saveAnswer} 와 같은 까닭으로 한 트랜잭션에서 적는다. */
    ChatTurn cancel(PendingTurn pending, RunResult result, ModelChoice requested) {
        String answer;
        synchronized (pending) {
            // 결과에 쓸 답이 없으면 멈춘 자리까지의 스트림 조각을 쓴다(ADR-021).
            // 조각도 없으면 답 메시지를 남기지 않아 [다시 시도] 가 된다.
            String stopped = result == null ? null : result.stoppedAnswer(pending.command().target().kind());
            answer = stopped == null ? pending.streamed().toString() : stopped;
        }
        String stoppedNotice = null;
        if (pending.intent() instanceof TurnIntent.ProactiveCheck proactive) {
            // 검사하지 않은 답이 대화에 남지 않게 그때까지의 답 대신 멈춤 알림 줄만 남긴다.
            answer = "";
            stoppedNotice = proactive.check().stoppedNotice();
            pending.execution().stoppedBy(proactive.check().stopReason());
        }
        answer = NoticeSummary.split(answer).text();
        Finished finished = saveStopped(pending, result, requested, stoppedNotice, answer);
        synchronized (pending) {
            chatRunEvents.append(pending, ExecutionEventType.RUN_CANCELLED, null);
        }
        publishNotice(pending, finished.notice());
        ChatMessage message = finished.message();
        if (result != null
            && result.sessionId() != null
            && !result.sessionId().isBlank()) {
            Instant now = clock.instant();
            pending.conversation().rememberSession(result.sessionId(), now);
            conversationWriter.touchSession(pending.conversation().id(), result.sessionId(), now);
        }
        return new ChatTurn(
            pending.conversation().id(),
            pending.conversation().publicId(),
            pending.execution().id(),
            answer,
            message == null ? null : message.id(),
            true);
    }


    /** 저장하지 못하면 취소만 따로 적고 예외를 그대로 올린다. 멈춘 실행은 {@code RUNNING} 으로 남지 않는다. */
    private Finished saveStopped(PendingTurn pending, RunResult result, ModelChoice requested, String stoppedNotice, String answer) {
        Long conversationId = pending.conversation().id();
        try {
            return executions.cancelWith(pending.execution(), pending.agent(), result, requested, execution -> {
                ChatMessage notice = stoppedNotice == null ? null
                    : messages.save(ChatMessage.fromSystem(conversationId, stoppedNotice, clock.instant()));
                ChatMessage message = answer.isBlank() ? null : messages.save(answerMessage(pending, answer, execution.id()));
                return new Finished(notice, message, answer);
            });
        } catch (RuntimeException ex) {
            try {
                executions.cancel(pending.execution(), pending.agent(), result, requested);
                chatRunEvents.append(pending, ExecutionEventType.RUN_CANCELLED, null);
            } catch (RuntimeException failure) {
                ex.addSuppressed(failure);
            }
            throw ex;
        }
    }


    /**
     * 사람이 보낸 turn 의 실행에 질문을 잇는다(ADR-20261204 / memory-auto-save). 잇지 못해도 turn 은 잇는다. 그 실행에서 남긴 기억에는 사람이 묻지 않은 실행
     * 표시가 붙는다. 질문 없는 실행을 이어 연 turn 과 카드에서 그만둔 뒤의 마무리 turn 은 질문 대신 그 앞 실행을 서로 다른 종류로 적는다. 넘어온 말풍선
     * 여러 개로 연 turn 은 질문으로 잇지 못한 말풍선도 적는다.
     */
    void recordQuestion(Long executionId, Long questionId, TurnIntent intent) {
        try {
            if (questionId != null) {
                executionQuestions.link(executionId, questionId);
                if (intent instanceof TurnIntent.Fresh fresh) {
                    executionQuestions.carry(executionId, fresh.carriedMessageIds().stream().filter(id -> !id.equals(questionId)).toList());
                }
            } else if (intent instanceof TurnIntent.LoginContinuation(Long origin) && origin != null) {
                executionQuestions.continueFrom(executionId, origin);
            } else if (intent instanceof TurnIntent.StopReply(Long origin) && origin != null) {
                executionQuestions.stopFrom(executionId, origin);
            }
        } catch (RuntimeException ex) {
            log.warn("could not link the turn question executionId={}", executionId, ex);
        }
    }


    ChatMessage answerMessage(PendingTurn pending, String answer, Long executionId) {
        ChatMessage message = ChatMessage.fromAssistant(pending.conversation().id(), answer, executionId, clock.instant());
        Long continued = continuedAnswerId(pending.conversation().id(), pending.intent());
        if (continued != null) {
            message.continuing(continued);
        }
        return message;
    }


    /**
     * 로그인을 마치고 이어 가는 turn 이면 카드가 있던 답의 번호다. {@code started} 사건과 저장하는 답이 같은 번호를 쓴다.
     *
     * @return 다른 turn 이거나 그 turn 이 답 없이 끝났으면 null. 그때 이어 간 답은 따로 보인다
     */
    Long continuedAnswerId(Long conversationId, TurnIntent intent) {
        if (!(intent instanceof TurnIntent.LoginContinuation continuation) || continuation.originExecutionId() == null) {
            return null;
        }
        return messages.findFirstByConversationIdAndExecutionIdAndRoleOrderByIdDesc(
            conversationId, continuation.originExecutionId(), MessageRole.ASSISTANT)
            .map(ChatMessage::id)
            .orElse(null);
    }


    /**
     * 이 turn 이 대화 폴더에 만든 HTML 을 답에 묶고 turn 을 그대로 돌려준다.
     *
     * <p>turn 을 돌려주는 자리마다 부른다. 끝 사건을 보내는 자리에 두면 스트림이 아닌 경로가 빠진다. 묶기가
     * 실패해도 turn 은 성공으로 끝난다. 근거는 ADR-027 에 있다.
     *
     * <p>완료한 turn 이면 묶은 결과물을 요청자의 보관함에 자동으로 보관하기 시작한다. 중지한 turn 의 파일은 완성본이라고 볼 수
     * 없어 보관하지 않는다. 보관은 요청 밖에서 돌아 turn 을 기다리게 하지 않는다.
     */
    ChatTurn recorded(ChatTurn turn, Instant startedAt) {
        artifacts.recordTurn(turn.conversationId(), turn.messageId(), startedAt);
        if (!turn.cancelled()) {
            autoVault.afterCompletedTurn(turn.conversationId(), turn.messageId());
        }
        return turn;
    }


    /**
     * turn 전용 지시다. 실행 기록의 지문을 뜬 뒤에 붙는다. 질문 카드의 형식 안내, turn 종류의 지시, 사람이 보낸 turn 이면 단계가 붙은 부탁의 안내,
     * 비서의 루트 turn 이면 「지금 맡았거나 챙기는 일」 구역, 오늘 날짜 줄의 차례다.
     */
    private String turnInstructions(CurrentUser user, AssembledContext context, TurnIntent intent) {
        InstructionSet set = context.instructionSet();
        String appended = TurnIntent.appendTo(AskFormat.appendTo(context.instructions(), set), intent);
        if (intent instanceof TurnIntent.Fresh || intent instanceof TurnIntent.RetryQuestion) {
            appended = TaskStepsGuide.appendTo(appended, set);
        }
        return turnDate.appendTo(openWork.appendTo(appended, user, intent, set));
    }


    /**
     * 실행의 끝과 함께 저장한 것이다.
     *
     * @param notice 답 앞에 남긴 알림 줄. 없으면 null
     * @param message 저장한 답. 남기지 않았으면 null
     * @param text 저장한 답 글
     */
    private record Finished(ChatMessage notice, ChatMessage message, String text) {
    }
}
