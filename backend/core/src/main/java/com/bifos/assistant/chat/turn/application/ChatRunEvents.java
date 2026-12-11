package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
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
import com.bifos.assistant.usage.execution.application.port.ConnectorToolNames;
import com.bifos.assistant.usage.execution.application.port.ExecutionConnectorCalls;
import com.bifos.assistant.usage.execution.application.ExecutionEventRecorder;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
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


    String submit(PendingTurn pending) {
        try {
            // 마지막 그물이다. 끊길 일이 없다고 답한 뒤의 제출은 세 갈래에서 빠진 자리다(무중단 배포 설계).
            intake.checkSubmit("chat-turn");
            executions.markSubmitted(pending.execution());
            responseTimes.submitted(pending);
            executions.beginEventObservation(pending.execution());
            lostRunRelease.beforeSubmit(pending.command());
            String runId = runtimes.of(pending.command().target()).submit(pending.command());
            executions.attachRunId(pending.execution(), runId);
            append(pending, ExecutionEventType.RUN_STARTED, null);
            turns.trackRootRun(
                pending.execution().id(),
                pending.command().target(),
                runId);
            return runId;
        } catch (ApiException ex) {
            executions.fail(pending.execution(), ex.code().name());
            append(pending, ExecutionEventType.RUN_FAILED, ex.code().name());
            throw ex;
        }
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
            executions.fail(pending.execution(), ex.code().name());
            append(pending, ExecutionEventType.RUN_FAILED, ex.code().name());
            throw ex;
        }
    }


    /**
     * 화면으로 보낼 답 조각이다. 예약 작업의 답은 끝의 알림용 요약 줄을 저장할 때 떼므로 흘릴 때도 보내지 않는다(알림 스펙 DECISION25). 그 밖의 turn 은 받은
     * 조각 그대로다.
     */
    private static String visibleDelta(PendingTurn pending, String before, String text) {
        if (!(pending.intent() instanceof TurnIntent.Scheduled)) {
            return text;
        }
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
                String delta = check == null ? visibleDelta(pending, before, event.text()) : "";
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
                if (length > 0 && length <= pending.streamed().length()) {
                    pending.streamed().setLength(pending.streamed().length() - length);
                } else {
                    length = 0;
                }
                if (check == null && (length > 0 || (event.text() != null && !event.text().isBlank()))) {
                    onEvent.accept(ChatEvent.interim(event.text(), event.alreadyStreamed(), length, event.interimId()));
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
            // 기다림 줄은 기다리는 까닭 종류와, 붙잡힌 기다림이면 그 대화의 공개 번호를 담는다(browser-single-screen 설계 「PR2 화면과 API」)
            Optional<BrowserWaitDetail> wait = browserSites.waitDetail(pending.execution().id(), event.toolCallId());
            onEvent.accept(ChatEvent.tool(
                event.toolName(), event.detail(), ChatEvent.COMPLETED, event.durationMs(), event.failed(),
                connectorToolNames.nameOf(event.toolName()), event.blocked())
                .withDetailKind(wait.map(BrowserWaitDetail::kind).orElse(null), wait.map(BrowserWaitDetail::conversationId)
                    .flatMap(held -> conversations.openablePublicId(pending.execution().userId(), held)).orElse(null)));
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
