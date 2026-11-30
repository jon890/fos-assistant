package com.bifos.assistant.acp.infra;

import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.runtime.application.dto.RunOutcome;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.runtime.domain.type.TokenSource;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;

/**
 * ACP 의 prompt 한 번이다. 런타임이 보낸 {@code session/update} 를 중립 사건으로 옮겨 쌓고, 끝나면 결과를 낸다.
 *
 * <p>사건은 처음부터 다시 읽을 수 있게 쌓아 둔다. ACP 는 사건이 연결 하나로 오므로, 부르는 쪽이 스트림을 열기 전에 온 사건도
 * 놓치지 않게 한다. 도구 내용은 원문으로 쌓고 읽는 쪽에 낼 때 가린다.
 */
@Slf4j
final class AcpRun {

    /** 자동으로 거절한 권한 요청을 도구 끝 사건의 내용으로 남기는 글이다. */
    static final String PERMISSION_DENIED = "권한 요청을 자동으로 거절했다";

    private static final int TOOL_NAME_LIMIT = 128;
    private static final int ERROR_LIMIT = 200;

    final String runId;
    private final String sessionId;
    private final boolean sessionLost;
    private final SessionRuntime runtime;
    private final Supplier<AcpUsageReading> ledger;
    private final List<RunEvent> events = new ArrayList<>();
    private final StringBuilder output = new StringBuilder();
    private final Map<String, String> toolNames = new HashMap<>();
    private final Map<String, Long> toolStartedAt = new HashMap<>();
    private final Set<String> completedTools = new HashSet<>();
    final CompletableFuture<RunResult> result = new CompletableFuture<>();
    /** 제출한 시각이다. 사건 읽기와 결과 기다리기가 이 시각부터 한도를 센다. */
    final long startedAt = System.nanoTime();
    private CompletableFuture<Void> added = new CompletableFuture<>();
    private Runnable cancel = () -> {
    };


    /**
     * @param sessionId 결과에 적을 세션 번호. 다음 turn 이 이 값으로 이어 간다
     * @param sessionLost 이어 가려던 세션을 불러오지 못해 새 세션으로 도는가
     * @param runtime 실행 기록에 적을 모델과 provider. 모르면 null
     * @param ledger prompt 의 답에 사용량이 없을 때 런타임의 사용량 기록에서 이 실행의 몫을 읽는다. 기록이 없는 런타임이면 null
     */
    AcpRun(
        String runId, String sessionId, boolean sessionLost, SessionRuntime runtime,
        Supplier<AcpUsageReading> ledger) {
        this.runId = runId;
        this.sessionId = sessionId;
        this.sessionLost = sessionLost;
        this.runtime = runtime;
        this.ledger = ledger;
    }


    boolean finished() {
        return result.isDone();
    }


    synchronized void onCancel(Runnable cancel) {
        this.cancel = cancel;
    }


    /**
     * 런타임에 멈추라고 보낸다. 끝난 실행이면 아무것도 하지 않는다. {@code error} 가 있으면 한도를 넘긴 실행이라 실패로 먼저 끝낸다.
     * 먼저 끝내야 런타임의 취소 답이 이 실행을 취소로 바꾸지 않는다.
     */
    void abandon(String error) {
        Runnable send;
        synchronized (this) {
            if (finished()) {
                return;
            }
            send = cancel;
            if (error != null) {
                end(RunOutcome.FAILED, "failed", RunEventKind.RUN_FAILED, error, null);
            }
        }
        send.run();
    }


    /** {@code session/update} 하나를 받는다. 옮길 종류가 없는 것은 버린다. */
    synchronized void update(JsonNode update) {
        if (finished()) {
            return;
        }
        switch (update.path("sessionUpdate").asString("")) {
            case "agent_message_chunk" -> {
                String text = update.path("content").path("text").asString("");
                if (!text.isEmpty()) {
                    output.append(text);
                    add(event(RunEventKind.MESSAGE_DELTA, text, null, null, null, null, null));
                }
            }
            case "tool_call" -> {
                startTool(update);
                completeTool(update, null);
            }
            case "tool_call_update" -> completeTool(update, null);
            default -> {
            }
        }
    }


    /** 런타임이 물은 권한을 거절했다고 남긴다. 그 도구 호출은 실패로 끝난 것으로 적는다. */
    synchronized void permissionDenied(JsonNode toolCall) {
        if (finished()) {
            return;
        }
        startTool(toolCall);
        completeTool(toolCall, PERMISSION_DENIED);
    }


    /** prompt 의 답이나 오류로 실행을 끝낸다. 이미 끝났으면 아무것도 하지 않는다. */
    synchronized void finish(JsonNode response, Throwable error) {
        if (finished()) {
            return;
        }
        if (error != null) {
            AcpException failure = error instanceof AcpException acp ? acp : new AcpException(error.toString(), error);
            if (failure.getCode() == null) {
                end(RunOutcome.FAILED, "interrupted", RunEventKind.RUN_INTERRUPTED, failure.getMessage(), null);
            } else {
                String label = failure.getCode() == AcpException.AUTH_REQUIRED ? RunResult.AUTH_REQUIRED : "failed";
                end(RunOutcome.FAILED, label, RunEventKind.RUN_FAILED, failure.getMessage(), null);
            }
            return;
        }
        TokenUsage usage = usageOf(response.path("usage"));
        String stopReason = response.path("stopReason").asString("");
        switch (stopReason) {
            case "end_turn" -> end(RunOutcome.SUCCEEDED, "completed", RunEventKind.RUN_COMPLETED, null, usage);
            case "cancelled" -> end(RunOutcome.CANCELLED, "cancelled", RunEventKind.RUN_CANCELLED, null, usage);
            default -> end(RunOutcome.FAILED, "failed", RunEventKind.RUN_FAILED, "stop reason: " + stopReason, usage);
        }
    }


    /** 런타임에 보내지 않고 끝낸다. 사진을 받지 못하는 런타임이 쓴다. */
    synchronized void fail(String statusLabel, String error) {
        if (!finished()) {
            end(RunOutcome.FAILED, statusLabel, RunEventKind.RUN_FAILED, error, null);
        }
    }


    /**
     * 쌓인 사건을 처음부터 끝 사건까지 낸다. 끝 사건이 오거나, 닫혔거나, 사건이 {@code silence} 동안 없거나, 실행을 시작한 지
     * {@code limit} 이 지나면 돌아온다. 런타임이 사건을 계속 보내며 끝나지 않아도 읽기가 끝나야 부르는 쪽이 한도 초과로 넘어간다.
     *
     * <p>도구 내용은 여기서 가린다. 번호표는 읽는 쪽마다 따로 둔다.
     */
    void read(
        Consumer<RunEvent> onEvent, ToolDetailScope scope, BooleanSupplier closed, Duration silence, Duration limit) {
        Map<String, String> identifiers = new LinkedHashMap<>();
        int next = 0;
        long end = startedAt + limit.toNanos();
        long deadline = Math.min(System.nanoTime() + silence.toNanos(), end);
        while (true) {
            RunEvent event;
            CompletableFuture<Void> more;
            synchronized (this) {
                event = next < events.size() ? events.get(next++) : null;
                more = added;
            }
            if (event == null) {
                // monitor 안에서 기다리면 가상 스레드가 운반 스레드를 붙잡는다. 새 사건을 알리는 future 를 밖에서 기다린다
                if (closed.getAsBoolean() || !await(more, deadline - System.nanoTime())) {
                    return;
                }
                continue;
            }
            deadline = Math.min(System.nanoTime() + silence.toNanos(), end);
            onEvent.accept(redacted(event, scope, identifiers));
            if (event.kind().terminal() || System.nanoTime() > end) {
                return;
            }
        }
    }


    /** 읽는 쪽이 닫혔는지와 새 사건을 다시 보게 깨운다. */
    synchronized void wake() {
        CompletableFuture<Void> waiting = added;
        added = new CompletableFuture<>();
        waiting.complete(null);
    }


    private static boolean await(CompletableFuture<Void> more, long nanos) {
        try {
            more.get(Math.max(1, nanos), TimeUnit.NANOSECONDS);
            return true;
        } catch (TimeoutException | ExecutionException ex) {
            return false;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }


    private void startTool(JsonNode toolCall) {
        String id = toolCall.path("toolCallId").asString("");
        if (toolNames.containsKey(id)) {
            return;
        }
        String name = toolCall.path("title").asString("");
        if (name.isBlank()) {
            name = toolCall.path("kind").asString("tool");
        }
        name = name.length() > TOOL_NAME_LIMIT ? name.substring(0, TOOL_NAME_LIMIT) : name;
        toolNames.put(id, name);
        toolStartedAt.put(id, System.nanoTime());
        JsonNode input = toolCall.get("rawInput");
        String detail = input == null || input.isNull() ? null : input.isString() ? input.asString() : input.toString();
        add(event(RunEventKind.TOOL_STARTED, null, name, detail, null, null, id));
    }


    /** 끝난 상태일 때만 도구 끝 사건을 한 번 낸다. {@code denied} 가 있으면 상태와 관계없이 실패로 끝낸다. */
    private void completeTool(JsonNode toolCall, String denied) {
        String id = toolCall.path("toolCallId").asString("");
        String status = toolCall.path("status").asString("");
        boolean failed = denied != null || "failed".equals(status);
        if (!failed && !"completed".equals(status) || !toolNames.containsKey(id) || !completedTools.add(id)) {
            return;
        }
        long elapsed = (System.nanoTime() - toolStartedAt.getOrDefault(id, System.nanoTime())) / 1_000_000;
        add(event(RunEventKind.TOOL_COMPLETED, null, toolNames.get(id), denied, elapsed, failed, id));
    }


    private void end(RunOutcome outcome, String statusLabel, RunEventKind terminal, String error, TokenUsage usage) {
        String cut = error != null && error.length() > ERROR_LIMIT ? error.substring(0, ERROR_LIMIT) : error;
        Counted counted = count(outcome, usage);
        add(event(terminal, null, null, null, null, null, null));
        result.complete(new RunResult(
            runId, sessionId, outcome, statusLabel, output.toString(), null, null, cut, counted.usage(),
            counted.runtime(), null, true, false, sessionLost, counted.source()));
    }


    /**
     * 실행 기록에 적을 토큰과 모델이다. prompt 의 답에 사용량이 있으면 그것을, 없으면 런타임의 사용량 기록을 읽는다.
     *
     * <p>기록을 읽지 못했거나, 성공한 실행인데 이 세션의 기록이 없으면 모양이 바뀐 것으로 보고 읽지 못했다고 표시한다. 취소나 실패는 모델을
     * 부르기 전에 끝났을 수 있어 기록이 없어도 된다.
     */
    private Counted count(RunOutcome outcome, TokenUsage reported) {
        if (reported != null) {
            return new Counted(reported, runtime, TokenSource.REPORTED);
        }
        if (ledger == null) {
            return new Counted(TokenUsage.empty(), runtime, TokenSource.UNAVAILABLE);
        }
        AcpUsageReading reading = ledger.get();
        if (reading == null || reading.calls() == 0 && outcome == RunOutcome.SUCCEEDED) {
            if (reading != null) {
                log.warn("성공한 ACP 실행의 사용량 기록이 없어 토큰을 읽지 못했다 runId={}", runId);
            }
            return new Counted(TokenUsage.empty(), runtime, TokenSource.READ_FAILED);
        }
        SessionRuntime served = reading.model() == null || runtime == null
            ? runtime : new SessionRuntime(reading.model(), runtime.provider());
        return new Counted(reading.usage(), served, TokenSource.REPORTED);
    }


    private record Counted(TokenUsage usage, SessionRuntime runtime, TokenSource source) {
    }


    private void add(RunEvent event) {
        events.add(event);
        wake();
    }


    /** ACP 의 prompt 답에 사용량이 있으면 읽는다. 표준이 아직 정하지 않은 칸이라 없는 런타임이 많다. */
    private static TokenUsage usageOf(JsonNode usage) {
        if (!usage.isObject()) {
            return null;
        }
        return new TokenUsage(
            number(usage, "inputTokens"), number(usage, "cachedReadTokens"), number(usage, "outputTokens"),
            number(usage, "totalTokens"));
    }


    private static Long number(JsonNode node, String name) {
        return node.path(name).isNumber() ? node.get(name).asLong() : null;
    }


    private static RunEvent redacted(RunEvent event, ToolDetailScope scope, Map<String, String> identifiers) {
        if (event.detail() == null) {
            return event;
        }
        String detail = ToolDetailRedactor.redact(event.detail(), event.toolName(), scope, identifiers);
        return event(event.kind(), null, event.toolName(), detail, event.durationMs(), event.failed(), event.toolCallId());
    }


    private static RunEvent event(
        RunEventKind kind, String text, String toolName, String detail, Long durationMs, Boolean failed, String toolCallId) {
        return new RunEvent(
            kind, text, toolName, detail, durationMs, failed, null, null, null, null, null, null, null, null, null, null,
            null, toolCallId);
    }
}
