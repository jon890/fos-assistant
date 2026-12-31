package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.dto.OpenableConversationLabel;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.runtime.application.dto.BrowserWaitDetail;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.chat.reply.domain.NoticeSummary;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.PendingTurn;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.port.CheckTurn;
import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.port.ConnectorToolNames;
import com.bifos.assistant.usage.execution.application.port.ExecutionConnectorCalls;
import com.bifos.assistant.usage.execution.application.ExecutionEventRecorder;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.EventObservation;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.usage.execution.application.LostRunRelease;
import com.bifos.assistant.usage.execution.application.LiveRunEvents;
import com.bifos.assistant.usage.execution.application.dto.LiveRunRegistration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Hermes 실행을 제출하고 사건 스트림과 최종 결과를 읽는다. */
@Component
@Slf4j
@RequiredArgsConstructor
class ChatRunEvents {

    /** 답이 빈 turn 에 다시 묻는 글이다. 이미 실행한 동작이 되풀이되지 않게 도구를 다시 부르지 말라고 함께 적는다. */
    static final String ASK_AGAIN_INPUT = "방금 한 일을 사용자에게 답해 줘. 같은 도구를 다시 부르지 말고, 지금까지 한 일과 그 결과를 글로 답한다. "
        + "도구가 거절됐거나 실패했으면 그 사실과 사용자가 다음에 할 수 있는 일을 알려 준다.";

    /** 다시 묻는 run 의 시작 사건에 적는 글이다. 실행 기록에서 다시 물은 turn 을 센다. */
    static final String ASK_AGAIN_EVENT = "EMPTY_ANSWER_RETRY";

    private final AgentConnectorBindings connectorBindings;
    private final ExecutionConnectorCalls connectorCalls;
    private final ConnectorToolNames connectorToolNames;
    private final AgentRuntimes runtimes;
    private final BrowserToolSites browserSites;
    private final ConversationAccess conversations;
    private final LostRunRelease lostRunRelease;
    private final LiveProperties<HermesProperties> hermesProperties;
    private final ExecutionRecorder executions;
    private final ExecutionEventRecorder eventRecorder;
    private final LiveRunEvents liveEvents;
    private final ExecutionEventRepository executionEvents;
    private final TurnCancellation turns;
    private final UserExecutionLimiter limiter;
    private final BackgroundTasks backgroundTasks;
    private final DeployIntake intake;
    private final TurnResponseTimes responseTimes;
    private final TurnSteers steers;


    /** 제출 준비 중 중지 요청이 들어오면 Hermes 를 부르지 않고 null 을 돌려준다. */
    String submit(PendingTurn pending) {
        boolean sent = false;
        try {
            // 마지막 그물이다. 끊길 일이 없다고 답한 뒤의 제출은 세 갈래에서 빠진 자리다(무중단 배포 설계).
            intake.checkSubmit("chat-turn");
            lostRunRelease.beforeSubmit(pending.command());
            if (turns.shouldStopBeforeSubmit(pending.execution().id())) {
                return null;
            }
            executions.markSubmitted(pending.execution());
            responseTimes.submitted(pending);
            executions.beginEventObservation(pending.execution());
            sent = true;
            String runId = runtimes.of(pending.command().target()).submit(pending.command());
            executions.attachRunId(pending.execution(), runId);
            append(pending, ExecutionEventType.RUN_STARTED, null);
            turns.trackRootRun(
                pending.execution().id(),
                pending.command().target(),
                runId);
            return runId;
        } catch (RuntimeException ex) {
            // Hermes 가 받은 뒤의 저장 실패는 원격 실행이 돌고 있을 수 있어 닫지 않는다. 다음 기동의 정리가 결과를 물어 닫는다
            if (!sent) {
                // 제출 시각을 저장한 뒤 막혔을 수 있다. 실패로 닫는 저장이 그 시각을 지운다
                pending.execution().undoSubmitted();
            }
            if (!sent || ex instanceof ApiException) {
                failBeforeRun(pending, ex);
            }
            throw ex;
        }
    }


    /**
     * Hermes 에 보내기 전에 막힌 실행을 실패로 닫는다. 닫지 않으면 다음 기동까지 {@code RUNNING} 으로 남아 사용자의 실행 자리를 차지한다. 이미 끝난 줄은 그대로 둔다.
     *
     * <p>예외를 올리지 않는다. 닫지 못한 까닭은 {@code cause} 에 붙이고, 부르는 쪽이 {@code cause} 를 그대로 올린다.
     */
    void failBeforeRun(PendingTurn pending, RuntimeException cause) {
        failBeforeRun(pending, cause, cause instanceof ApiException api ? api.code().name() : ErrorCode.INTERNAL_ERROR.name());
    }


    /** 오류 코드를 따로 정해 {@link #failBeforeRun(PendingTurn, RuntimeException)} 처럼 닫는다. */
    void failBeforeRun(PendingTurn pending, RuntimeException cause, String code) {
        if (pending.execution().status() != ExecutionStatus.RUNNING) {
            return;
        }
        try {
            executions.fail(pending.execution(), code);
            append(pending, ExecutionEventType.RUN_FAILED, code);
        } catch (RuntimeException failure) {
            // 줄이 RUNNING 으로 남아 다음 기동의 정리가 닫는다
            cause.addSuppressed(failure);
        }
    }


    /**
     * 사람이 연 turn 의 첫 run 이 성공했는데 답 글이 비면 같은 세션에 한 번 다시 묻는다(answer-quality 스펙 REQ21, DECISION46부터
     * DECISION50). 다시 묻는 run 은 같은 실행 줄과 사건 번호에 이어 붙고 대화에는 메시지를 남기지 않는다. 결과는 두 run 을 합친 것이다.
     * 예약 작업, 먼저 살펴보기, 사람이 없는 트리의 결과 전달은 지금 경로를 따른다.
     *
     * @param onEvent 화면으로 흘릴 곳. 한 번에 받는 경로면 null 이다
     * @throws ApiException 다시 물어도 답이 비었다. 실행은 {@link ErrorCode#EMPTY_ANSWER} 실패로 남는다
     */
    RunResult askAgainIfEmpty(TurnHandle handle, PendingTurn pending, ModelChoice choice, RunResult first, Consumer<ChatEvent> onEvent) {
        if (!asksAgain(handle, pending, first) || first.pendingSteer() != null && !first.pendingSteer().isBlank()) {
            // 끼워 넣지 못하고 돌아온 글은 다음 차례를 열어 답을 받는다. 다시 물으면 두 run 의 돌아온 글이 섞여 이미 넣은 글이 다시 갈 수 있다
            return first;
        }
        log.info("empty answer, asking once more executionId={}", pending.execution().id());
        // 다시 묻는 run 에는 글을 끼우지 않는다. 그 사이 온 글은 거절과 같이 대기열로 가 다음 차례가 된다
        steers.nextRunStarting(handle);
        RunCommand command = pending.command();
        String session = first.sessionId() == null || first.sessionId().isBlank() ? command.sessionId() : first.sessionId();
        PendingTurn again = new PendingTurn(
            pending.user(), pending.conversation(), pending.agent(),
            new RunCommand(command.target(), ASK_AGAIN_INPUT, command.instructions(), session, command.provider(), command.model(),
                command.reasoningEffort()),
            pending.execution(), pending.counter(), pending.streamed(), pending.intent(), pending.onEvent());
        // 끝난 첫 run 에는 중지를 보내지 않는다
        turns.untrackRun(pending.execution().id(), first.runId());
        String runId = null;
        RunResult merged;
        try {
            // 제출 시각과 응답 시간의 제출 시각은 첫 run 의 것을 둔다. 재기동 뒤 대조가 도는 run 을 보도록 run 번호는 새 run 으로 바꾼다
            try {
                intake.checkSubmit("chat-turn");
                // 첫 run 의 사건을 다 보지 못했으면 그 표시를 남긴다. 다시 묻는 run 만 끝까지 봐도 실행 전체를 다 본 것으로 두지 않는다
                if (again.execution().eventObservation() != EventObservation.INCOMPLETE) {
                    executions.beginEventObservation(again.execution());
                }
                lostRunRelease.beforeSubmit(again.command());
                runId = runtimes.of(command.target()).submit(again.command());
            } catch (ApiException ex) {
                // 제출하지 못해도 실행 줄을 실패로 닫고 첫 run 의 사용량을 남긴다
                executions.fail(pending.execution(), pending.agent(), first, choice, ex.code().name());
                append(pending, ExecutionEventType.RUN_FAILED, ex.code().name());
                throw ex;
            }
            executions.attachRunId(again.execution(), runId);
            append(again, ExecutionEventType.RUN_STARTED, ASK_AGAIN_EVENT);
            turns.trackRootRun(again.execution().id(), command.target(), runId);
            relay(again, runId, handle, onEvent);
            RunResult second = awaitCompletion(again, runId, first, choice);
            steers.runEnded(handle, second);
            merged = first.followedBy(second);
        } finally {
            turns.untrackRun(pending.execution().id(), runId);
        }
        return merged;
    }


    /**
     * {@link #askAgainIfEmpty} 뒤에도 답이 비었으면 실행을 {@link ErrorCode#EMPTY_ANSWER} 실패로 남기고 예외를 던진다. 두 run 의 결과를 {@link TurnSteers} 에
     * 알린 뒤에 부른다. 끼워 넣은 글이 돌아와 다시 묻지 않은 turn 은 지금 경로로 둔다.
     *
     * @throws ApiException 다시 물어도 답이 비었다
     */
    void failIfStillEmpty(TurnHandle handle, PendingTurn pending, ModelChoice choice, RunResult result) {
        if (!asksAgain(handle, pending, result) || result.pendingSteer() != null && !result.pendingSteer().isBlank()) {
            return;
        }
        executions.fail(pending.execution(), pending.agent(), result, choice, ErrorCode.EMPTY_ANSWER.name());
        append(pending, ExecutionEventType.RUN_FAILED, ErrorCode.EMPTY_ANSWER.name());
        throw new ApiException(ErrorCode.EMPTY_ANSWER, "the agent finished twice without an answer");
    }


    /** 사람이 연 turn 이 중지 없이 성공했는데 답 글이 비었는가. */
    private boolean asksAgain(TurnHandle handle, PendingTurn pending, RunResult result) {
        return result.succeededWithoutAnswer() && !TurnIntent.unattended(pending.intent()) && !turns.isStopConfirmed(handle);
    }


    /**
     * Hermes 사건 스트림이 닫히거나 중지 유예가 끝날 때까지 읽는다.
     *
     * @param onEvent 사건을 화면으로 흘릴 곳. null 이면 한 번에 받는 경로라 실행 기록에만 남기고 답 조각 시각도 적지 않는다.
     * 이 경로는 스트림을 기다리는 시간에도 {@code hermes.run-timeout} 상한을 두고, 넘으면 스트림을 닫은 채 결과 조회로 넘어간다
     */
    void relay(PendingTurn pending, String runId, TurnHandle handle, Consumer<ChatEvent> onEvent) {
        // 일부 HTTP 스트림은 다른 스레드의 close 중에도 readLine 을 놓지 않는다.
        // 중지 유예 시간이 지나면 요청 스레드를 먼저 풀어 상태 조회와 stopped 사건으로 진행한다.
        CompletableFuture<Void> streamDone = new CompletableFuture<>();
        AtomicBoolean terminalSeen = new AtomicBoolean();
        ToolDetailScope detailScope = toolDetailScope(pending.agent())
            .withTreeHistory(
                at -> connectorCalls.calledBefore(pending.execution().treeRootId(), at));
        Consumer<RunEvent> receive = raw -> {
            // 브라우저 도구의 끝 사건에 서버가 본 사이트 이름만 둔다(agent-browser 「PR4 도구 줄의 사이트 이름」)
            RunEvent event = browserSites.withSite(pending.execution().id(), raw);
            steers.observed(handle, event);
            synchronized (pending) {
                if (!handle.cancelled().get() || !turns.isStopConfirmed(handle)) {
                    if (event.kind().terminal()) {
                        terminalSeen.set(true);
                    }
                    countSubagent(handle, event);
                    if (onEvent == null) {
                        append(pending, event);
                    } else {
                        forward(pending, event, onEvent);
                    }
                }
            }
        };
        backgroundTasks.start("turn-event-stream-" + runId, () -> {
            // Control Plane 이 막은 도구 호출도 같은 곳으로 받아 번호와 저장, 중계를 런타임 사건과 같게 한다
            try (LiveRunRegistration ignored = liveEvents.open(pending.execution().id(), receive)) {
                runtimes.of(pending.command().target()).openEvents(
                    pending.command().target(),
                    runId,
                    receive,
                    stream -> turns.attachStream(handle, stream),
                    detailScope);
            } catch (ApiException ex) {
                synchronized (pending) {
                    executions.finishEventObservation(pending.execution(), false);
                }
                log.warn("Hermes event stream ended before final status runId={}", runId, ex);
            } catch (RuntimeException ex) {
                synchronized (pending) {
                    executions.finishEventObservation(pending.execution(), false);
                }
                // 사건은 관측용이다. 읽다가 예기치 못한 오류가 나도 가려진 스레드 오류로 두지 않고 남긴다
                log.warn("Hermes event stream failed runId={}", runId, ex);
            } finally {
                synchronized (pending) {
                    executions.finishEventObservation(pending.execution(), terminalSeen.get());
                }
                steers.observationEnded(handle);
                turns.detachStream(handle);
                streamDone.complete(null);
            }
        });
        if (onEvent == null) {
            turns.awaitStreamOrGrace(
                handle, streamDone, hermesProperties.current().runTimeout());
        } else {
            turns.awaitStreamOrGrace(handle, streamDone);
        }
        synchronized (pending) {
            if (!streamDone.isDone()) {
                executions.finishEventObservation(pending.execution(), false);
            }
        }
    }


    /**
     * 실행 기록에서 내용을 통째로 가릴 도구다. 붙은 커넥터 서버의 도구를 가린다(ADR-20261204 / connector-binding). 호출 이력은 relay 에서 트리 전체를 대상으로 붙인다.
     */
    ToolDetailScope toolDetailScope(Agent agent) {
        return ToolDetailScope.prefixes(connectorBindings.connectorToolPrefixes(agent.id()));
    }


    RunResult awaitCompletion(PendingTurn pending, String runId) {
        return awaitCompletion(pending, runId, null, null);
    }


    /**
     * {@link #awaitCompletion(PendingTurn, String)} 와 같고, 실패하면 {@code before} 가 있을 때 그 결과의 사용량과 모델을 실행 줄에 남긴다. 다시 묻는
     * run 이 실패해도 첫 run 의 사용량이 빠지지 않게 한다.
     */
    private RunResult awaitCompletion(PendingTurn pending, String runId, RunResult before, ModelChoice choice) {
        try {
            return runtimes.of(pending.command().target())
                .awaitCompletion(pending.command(), runId, TurnIntent.runWait(pending.intent()));
        } catch (ApiException ex) {
            // Hermes 에서 끝났는지 모르는 run 은 끝날 때까지 사용자 자리를 쥔다(ADR-069).
            limiter.holdUntilRemoteEnds(
                pending.user().id(),
                pending.execution().id(),
                pending.command().target(),
                runId,
                false);
            if (before == null) {
                executions.fail(pending.execution(), ex.code().name());
            } else {
                // 첫 run 의 사용량은 남기되 실행 줄의 run 번호는 잃었을 수 있는 다시 묻는 run 으로 둔다
                executions.fail(pending.execution(), pending.agent(), before.withRunId(runId), choice, ex.code().name());
            }
            append(pending, ExecutionEventType.RUN_FAILED, ex.code().name());
            throw ex;
        }
    }


    /**
     * 화면으로 보낼 답 조각이다. 답 끝의 알림용 요약 줄은 저장할 때 떼므로 흘릴 때도 보내지 않는다(알림 스펙 DECISION25).
     */
    private static String visibleDelta(PendingTurn pending, String before) {
        String sent = NoticeSummary.visibleWhileStreaming(before);
        String visible = NoticeSummary.visibleWhileStreaming(pending.streamed().toString());
        return visible.startsWith(sent) ? visible.substring(sent.length()) : "";
    }


    /** 스트림으로 온 사건을 화면으로 중계하면서 우리 이름으로도 옮겨 적는다. */
    void forward(PendingTurn pending, RunEvent event, Consumer<ChatEvent> onEvent) {
        append(pending, event);
        RunEventKind kind = event.kind();
        CheckTurn check = pending.intent() instanceof TurnIntent.ProactiveCheck proactive ? proactive.check() : null;
        if (kind == RunEventKind.MESSAGE_DELTA && event.text() != null) {
            executions.markFirstDelta(pending.execution());
            synchronized (pending) {
                String before = pending.streamed().toString();
                pending.streamed().append(event.text());
                // 살펴보기의 답은 결과 블록의 JSON 이 섞인 글이라 흘리지 않는다. 검사해 그린 글만 남긴다.
                String delta = check == null ? visibleDelta(pending, before) : "";
                if (!delta.isEmpty()) {
                    onEvent.accept(ChatEvent.delta(delta));
                    if (!delta.isBlank()) {
                        responseTimes.streamed(pending);
                    }
                }
            }
        } else if (kind == RunEventKind.MESSAGE_INTERIM) {
            synchronized (pending) {
                int length = Boolean.TRUE.equals(event.alreadyStreamed()) && event.streamedPrefixLength() != null
                    ? event.streamedPrefixLength() : 0;
                // 파서가 직전 구간의 출처를 확인한 경우만 중지 시 저장하는 답에서 뺀다.
                // 화면은 받은 글에서 지우므로, 보내지 않은 요약 줄을 뺀 길이를 알린다.
                int shown = 0;
                if (length > 0 && length <= pending.streamed().length()) {
                    int before = NoticeSummary.visibleWhileStreaming(pending.streamed().toString()).length();
                    pending.streamed().setLength(pending.streamed().length() - length);
                    shown = before - NoticeSummary.visibleWhileStreaming(pending.streamed().toString()).length();
                } else {
                    length = 0;
                }
                if (check == null && (length > 0 || (event.text() != null && !event.text().isBlank()))) {
                    onEvent.accept(ChatEvent.interim(event.text(), event.alreadyStreamed(), shown, event.interimId()));
                    responseTimes.shown(pending);
                }
                // 흐른 답 글이 모두 안내로 옮겨졌으면 첫 글자는 다음 답 조각에서 다시 잡는다(응답 시간 추이 설계)
                if (length > 0 && pending.streamed().isEmpty()) {
                    responseTimes.streamedMovedToInterim(pending);
                }
            }
        } else if (kind == RunEventKind.TOOL_STARTED) {
            onEvent.accept(ChatEvent.tool(event.toolName(), event.detail(), ChatEvent.STARTED, null, null,
                connectorToolNames.nameOf(event.toolName()), false));
            responseTimes.shown(pending);
            if (check != null) {
                check.toolStarted(pending.execution().id());
            }
        } else if (kind == RunEventKind.TOOL_COMPLETED) {
            // 기다림 줄은 기다리는 까닭 종류와, 붙잡힌 기다림이면 그 대화의 열 수 있는 공개 번호와 제목을 담는다(browser-single-screen 설계 「PR2 화면과 API」)
            Optional<BrowserWaitDetail> wait = browserSites.waitDetail(pending.execution().id(), event.toolCallId());
            Optional<OpenableConversationLabel> held = wait.filter(detail -> BrowserToolSites.HELD.equals(detail.kind()))
                .map(BrowserWaitDetail::conversationId).flatMap(id -> conversations.openableLabel(pending.execution().userId(), id));
            onEvent.accept(ChatEvent.tool(
                event.toolName(), event.detail(), ChatEvent.COMPLETED, event.durationMs(), event.failed(),
                connectorToolNames.nameOf(event.toolName()), event.blocked())
                .withDetailKind(wait.map(BrowserWaitDetail::kind).orElse(null), held.map(OpenableConversationLabel::publicId).orElse(null),
                    held.map(OpenableConversationLabel::title).orElse(null)));
        } else if (kind == RunEventKind.SUBAGENT_STARTED) {
            responseTimes.shown(pending);
            onEvent.accept(ChatEvent.subagent(
                event.subagentId(),
                event.goal() == null ? event.detail() : event.goal(),
                event.model(),
                ChatEvent.STARTED,
                null,
                null,
                null,
                null));
        } else if (kind == RunEventKind.SUBAGENT_COMPLETED) {
            onEvent.accept(ChatEvent.subagent(
                event.subagentId(),
                event.goal() == null ? event.detail() : event.goal(),
                event.model(),
                ChatEvent.COMPLETED,
                event.inputTokens(),
                event.outputTokens(),
                event.durationMs(),
                event.failed()));
        }
    }


    /** 도는 하위 에이전트의 수를 센다. steer 말풍선이 자식 안내를 붙일지 정하는 데 쓴다(ADR-20261116 / run-steer). */
    private void countSubagent(TurnHandle handle, RunEvent event) {
        if (event.kind() == RunEventKind.SUBAGENT_STARTED) {
            turns.subagentStarted(handle);
        } else if (event.kind() == RunEventKind.SUBAGENT_COMPLETED) {
            turns.subagentCompleted(handle);
        }
    }


    void append(PendingTurn pending, ExecutionEventType type, String detail) {
        store(pending, sequence -> eventRecorder.record(pending.execution(), type, detail, sequence));
    }


    void append(PendingTurn pending, RunEvent event) {
        store(pending, sequence -> eventRecorder.record(pending.execution(), event, sequence));
    }


    /**
     * 사건 하나를 저장한다.
     *
     * <p>저장이 실패해도 중계와 대화는 그대로 이어진다. 사건은 관측용이고 그것 때문에 답이 끊기면 안
     * 된다. 옮겨 적지 못한 사건과 저장에 실패한 사건은 순서를 소비하지 않아, 번호가 1부터 빈틈없이
     * 이어진다.
     */
    void store(PendingTurn pending, IntFunction<ExecutionEvent> build) {
        try {
            ExecutionEvent event = build.apply(pending.counter().peek());
            if (event == null) {
                return;
            }
            executionEvents.save(event);
            pending.counter().advance();
            eventRecorder.saved(pending.execution(), event);
        } catch (RuntimeException ex) {
            log.warn(
                "could not record an execution event executionId={}",
                pending.execution().id(),
                ex);
            executions.finishEventObservation(pending.execution(), false);
        }
    }
}
