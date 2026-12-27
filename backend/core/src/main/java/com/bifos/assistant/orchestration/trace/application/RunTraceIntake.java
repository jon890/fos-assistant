package com.bifos.assistant.orchestration.trace.application;

import com.bifos.assistant.orchestration.trace.infra.repository.HermesSessionBindingRepository;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.orchestration.trace.application.dto.ModelTraceRecord;
import com.bifos.assistant.orchestration.trace.application.dto.PluginCallEnded;
import com.bifos.assistant.orchestration.trace.application.dto.ToolCallSucceeded;
import com.bifos.assistant.orchestration.trace.application.dto.ToolTraceRecord;
import com.bifos.assistant.orchestration.trace.application.port.PluginSecretArguments;
import com.bifos.assistant.orchestration.trace.application.port.ToolFieldNames;
import com.bifos.assistant.orchestration.trace.domain.TaskTextArguments;
import com.bifos.assistant.runtime.domain.ArgumentNames;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.runtime.domain.WithheldToolContent;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.application.ModelTraceWriter;
import com.bifos.assistant.usage.execution.application.ToolTraceWriter;
import com.bifos.assistant.usage.execution.application.dto.ToolTrace;
import com.bifos.assistant.usage.execution.application.port.ExecutionConnectorCalls;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.infra.repository.RunningExecutionRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * plugin 이 보낸 도구 기록을 그 실행의 도구 완료 줄에 옮긴다(docs/features/agent/run-trace/design.md).
 *
 * <p>실행은 {@link EventToolGuard} 와 같은 순서로 푼다. 등록된 하위 에이전트 session 이면 그 origin 실행이고, 아니면 서명한 루트
 * session 으로 도구가 시작한 시각에 돌던 그 profile 의 실행이 하나일 때 그 실행이다. 도는 실행만 찾지 않는 것은 실행이 끝난 직후
 * 도착한 기록이 같은 대화의 다음 turn 에 붙지 않게 하려는 것이다. 둘 이상이거나 없으면 버린다. 남의 실행에 붙이지 않는 것이 버리는
 * 것보다 중요하다. 이번 단계(PR1)는 등록된 하위 에이전트 session 의 기록과 호출 번호가 없는 기록(코드 실행 안의 호출)을 받기만 하고 버린다.
 * 둘 다 짝지을 사건 줄이 없어서다.
 *
 * <p>오류 글은 받을 때 그 실행의 가림 범위로 가린다. 범위는 맡긴 실행의 사건 스트림({@code ChildRunEvents.detailScope})과 같다.
 * 실패한 호출의 인자는 범위와 상관없이 비밀값, 식별자, 개인 식별 값 형식만 가린다({@link ToolDetailRedactor#redactFailedArguments}). 원문은 로그에도
 * 남기지 않는다(스펙 run-trace REQ6). 비밀 인자를 선언한 플러그인 도구는 값을 모두 가리고 칸 이름과 배열의 모양만 남긴다. 플러그인 도구의
 * 선언을 찾지 못하면 인자를 통째로 가린다(ADR-20261225 / plugin-secret-arguments). 실행에 붙인 실패는 가린 인자와 오류 요약을 WARN 한 줄로 남긴다.
 *
 * <p>호출 번호가 있는 기록은 실행을 찾기 전에 {@link PluginCallEnded} 사건으로도 낸다. 하위 에이전트 session 의 기록도 낸다. 화면 넘기기가
 * 그 플러그인의 다음 호출이 끝났는지 본다(docs/features/chat/mobile-default-chat/design.md 「플러그인 성공으로 닫기」).
 *
 * <p>성공한 MCP 도구의 기록은 호출 번호가 없어도 {@link ToolCallSucceeded} 사건으로 낸다. 연결 화면의 마지막 사용 시각이 코드 실행 안의 호출도
 * 센다(docs/features/connectors/connector/flow.md 의 「마지막 사용 시각」).
 *
 * <p>모델 왕복({@link #receiveModelTrace})도 같은 규칙으로 실행을 푼다(docs/features/admin/response-time-trends/design.md
 * 「PR2에서 모델 왕복을 보낸다」). 다만 등록된 하위 에이전트 session 의 기록은 버리지 않고, 등록의 루트가 서명한 루트와 같을 때 그 origin
 * 실행에 자식 session 의 줄로 남긴다. 등록이 없으면 루트의 보고로 되돌려 붙이지 않는다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class RunTraceIntake {

    private final HermesSessionBindingRepository bindings;
    private final RunningExecutionRepository executions;
    private final AgentConnectorBindings connectorBindings;
    private final ExecutionConnectorCalls connectorCalls;
    private final ToolTraceWriter toolTraces;
    private final ApplicationEventPublisher events;
    private final LoginJudgeExecutions judges;
    private final ModelTraceWriter modelTraces;
    private final PluginSecretArguments secretArguments;
    private final ToolFieldNames toolFields;

    /**
     * Hermes 와 Control Plane 의 시계 차이를 감안하는 폭이다. turn 경계에 걸린 기록은 후보가 둘이 되어 버려진다.
     */
    static final Duration CLOCK_TOLERANCE = Duration.ofSeconds(1);
    /** 걸린 시간을 모르는 도구가 돌았을 수 있는 가장 긴 시간으로 본다. */
    static final Duration UNKNOWN_DURATION = Duration.ofHours(1);

    /** Hermes 가 MCP 도구의 등록 이름에 붙이는 앞부분이다. */
    private static final String MCP_PREFIX = "mcp__";

    /** Control Plane 자신의 MCP 도구가 갖는 등록 이름의 앞부분이다. 플러그인 도구가 아니다. */
    private static final String CONTROL_PLANE_PREFIX = McpToolName.RUN_PREFIX;

    private static final Pattern LINE_BREAK = Pattern.compile("\\R");


    /**
     * @param profileName 토큰이 증명한 profile
     * @return 실행에 옮긴 기록의 수
     */
    public int receive(String profileName, List<ToolTraceRecord> records) {
        int accepted = 0;
        int dropped = 0;
        for (ToolTraceRecord record : records) {
            try {
                if (receive(profileName, record)) {
                    accepted++;
                } else {
                    dropped++;
                }
            } catch (RuntimeException ex) {
                dropped++;
                log.warn("도구 기록 하나를 옮기지 못했다 profile={} reason={}", profileName, ex.getClass().getSimpleName());
            }
        }
        if (dropped > 0) {
            log.info("실행에 붙이지 못한 도구 기록을 버렸다 profile={} dropped={}", profileName, dropped);
        }
        return accepted;
    }


    private boolean receive(String profileName, ToolTraceRecord record) {
        announceSuccess(profileName, record);
        if (record.toolCallId() == null || record.toolCallId().isBlank()) {
            return false;
        }
        announce(profileName, record);
        // 판단은 스트림 사건을 수집하지 않는다. 도구 이름과 성공 여부만 별도 사건으로 남긴다.
        if (judges.judgeSession(profileName, record.rootSessionId(), record.sessionId())) {
            return judges.judgeExecutionId(profileName, record.rootSessionId(), record.sessionId())
                .map(id -> judges.recordTool(id, record.sessionId(), record.toolCallId(), record.toolName(), record.failed(), record.durationMs()))
                .orElse(false);
        }
        if (bindings.findByProfileNameAndSessionId(profileName, record.sessionId()).isPresent()) {
            return false;
        }
        Optional<AgentExecution> execution = runningAt(profileName, record.rootSessionId(), record.startedAt());
        if (execution.isEmpty()) {
            return false;
        }
        ToolTrace trace = trace(execution.get(), record);
        if (record.failed()) {
            logFailure(execution.get().id(), trace);
        }
        toolTraces.receive(execution.get().id(), record.toolCallId(), trace);
        return true;
    }


    /**
     * 모델 왕복과 턴 종료 표식을 실행 사건 줄로 남긴다.
     *
     * @param profileName 토큰이 증명한 profile
     * @return 새로 저장한 기록의 수
     */
    public int receiveModelTrace(String profileName, List<ModelTraceRecord> records) {
        int accepted = 0;
        int dropped = 0;
        for (ModelTraceRecord record : records) {
            try {
                if (receiveModelTrace(profileName, record)) {
                    accepted++;
                } else {
                    dropped++;
                }
            } catch (RuntimeException ex) {
                dropped++;
                log.warn("모델 왕복 하나를 옮기지 못했다 profile={} reason={}", profileName, ex.getClass().getSimpleName());
            }
        }
        if (dropped > 0) {
            log.info("실행에 붙이지 않은 모델 왕복이 있다 profile={} dropped={}", profileName, dropped);
        }
        return accepted;
    }


    private boolean receiveModelTrace(String profileName, ModelTraceRecord record) {
        if (judges.judgeSession(profileName, record.rootSessionId(), record.sessionId())) {
            return judges.judgeExecutionId(profileName, record.rootSessionId(), record.sessionId())
                .map(id -> modelTraces.receive(id, record.facts(), !record.rootSessionId().equals(record.sessionId())))
                .orElse(false);
        }
        if (!record.rootSessionId().equals(record.sessionId())) {
            return bindings.findByProfileNameAndSessionId(profileName, record.sessionId())
                .filter(binding -> Objects.equals(binding.rootSessionId(), record.rootSessionId()))
                .map(binding -> modelTraces.receive(binding.originExecutionId(), record.facts(), true))
                .orElse(false);
        }
        Optional<AgentExecution> execution = runningAt(profileName, record.rootSessionId(), record.startedAt());
        return execution.isPresent() && modelTraces.receive(execution.get().id(), record.facts(), false);
    }


    /**
     * 실패한 도구 호출 한 줄을 표준 출력 로그에 남긴다. 로그 수집기에서 실행 번호와 도구 이름으로 찾게 하려는 것이다. 인자와 오류는 가린 값만 쓴다.
     * 여러 줄 오류 글이 로그 한 줄을 여러 줄로 가르지 않게 줄바꿈을 공백으로 바꾼다.
     */
    private static void logFailure(Long executionId, ToolTrace trace) {
        log.warn(
            "도구 호출이 실패했다 executionId={} tool={} errorType={} arguments={} error={}",
            executionId,
            oneLine(trace.toolName()),
            oneLine(trace.errorType()),
            oneLine(trace.failedArguments()),
            oneLine(trace.errorSummary()));
    }


    /** 로그 한 줄에 넣을 글의 줄바꿈을 공백으로 바꾼다. null 은 null 이다. */
    static String oneLine(String text) {
        return text == null ? null : LINE_BREAK.matcher(text).replaceAll(" ");
    }


    /** 듣는 쪽의 실패는 기록 옮기기를 막지 않는다. 예외 본문에 원격 글이 섞일 수 있어 종류만 남긴다. */
    private void announce(String profileName, ToolTraceRecord record) {
        try {
            events.publishEvent(new PluginCallEnded(
                profileName, record.rootSessionId(), record.sessionId(), record.toolCallId(), record.failed(), record.errorType(),
                record.handedOff()));
        } catch (RuntimeException ex) {
            log.warn("도구 호출의 끝을 알리지 못했다 profile={} reason={}", profileName, ex.getClass().getSimpleName());
        }
    }


    /** 성공한 MCP 도구만 알린다. 연결이나 로그인에서 멈춰 사람에게 넘긴 호출은 끝나지 않은 일이라 알리지 않는다. 듣는 쪽의 실패를 다루는 방식은 {@link #announce} 와 같다. */
    private void announceSuccess(String profileName, ToolTraceRecord record) {
        if (record.failed() || record.handedOff() || record.toolName() == null || !record.toolName().startsWith(MCP_PREFIX)) {
            return;
        }
        try {
            events.publishEvent(new ToolCallSucceeded(profileName, record.toolName(), startedAfter(record)));
        } catch (RuntimeException ex) {
            log.warn("도구 호출의 성공을 알리지 못했다 profile={} reason={}", profileName, ex.getClass().getSimpleName());
        }
    }


    /** 두 서버의 시계 차이만큼 앞당긴 시작 시각이다. 걸린 시간을 모르는 기록의 시작 시각은 사실 끝난 시각이라 더 넉넉히 앞당긴다. */
    private static Instant startedAfter(ToolTraceRecord record) {
        if (record.startedAt() == null) {
            return null;
        }
        return record.startedAt().minus(record.durationMs() == null ? UNKNOWN_DURATION : CLOCK_TOLERANCE);
    }


    private Optional<AgentExecution> runningAt(String profileName, String rootSessionId, Instant startedAt) {
        if (startedAt == null) {
            return Optional.empty();
        }
        List<AgentExecution> candidates = executions.findRunningAt(
            profileName,
            rootSessionId,
            startedAt.plus(CLOCK_TOLERANCE),
            startedAt.minus(CLOCK_TOLERANCE),
            PageRequest.of(0, 2));
        return candidates.size() == 1 ? Optional.of(candidates.get(0)) : Optional.empty();
    }


    private ToolTrace trace(AgentExecution execution, ToolTraceRecord record) {
        if (!record.failed()) {
            return new ToolTrace(record.toolName(), record.durationMs(), null, null, record.describedToolNames());
        }
        ToolDetailScope scope = ToolDetailScope.prefixes(prefixes(execution));
        // 입력 검증 오류는 받은 값을 되풀이할 수 있다. 중계 도구의 오류도 안쪽 플러그인 도구의 것일 수 있어 함께 가린다.
        boolean hidesError = bridgeTool(record.toolName()) || pluginTool(record.toolName(), scope);
        String summary = ToolDetailRedactor.redactError(
            record.errorMessage(), record.toolName(), hidesError ? ToolDetailScope.ALL : scope,
            afterConnector(execution, scope, record));
        return new ToolTrace(
            record.toolName(),
            record.durationMs(),
            errorType(record.errorType()),
            summary,
            record.describedToolNames(),
            failedArguments(record, scope));
    }


    /**
     * 실패한 호출의 가린 인자다. 저장과 WARN 로그가 이 값 하나를 함께 쓴다.
     *
     * <p>내용을 남기지 않는 Control Plane 도구는 그 도구가 선언한 칸의 이름만 남긴다.
     *
     * <p>중계 도구({@code tool_call})의 인자에는 어느 플러그인의 것인지 확인하지 못한 안쪽 인자가 들어 있어 선언을 찾지 못한 것으로 다룬다.
     */
    private String failedArguments(ToolTraceRecord record, ToolDetailScope scope) {
        String tool = record.toolName();
        boolean bridge = bridgeTool(tool);
        if (record.arguments() == null || record.arguments().isBlank() || !bridge && !pluginTool(tool, scope)) {
            if (WithheldToolContent.withholdsErrorText(tool)) {
                return ArgumentNames.withheld(record.arguments(), toolFields.of(tool));
            }
            return ToolDetailRedactor.redactFailedArguments(TaskTextArguments.mask(record.arguments(), tool), tool);
        }
        return (bridge ? Optional.<Set<String>>empty() : secretArguments.of(tool))
            .map(secrets -> ToolDetailRedactor.redactFailedArguments(record.arguments(), tool, secrets))
            .orElse(ToolDetailRedactor.UNDECLARED_ARGUMENTS_HIDDEN);
    }


    private static boolean bridgeTool(String tool) {
        return ExecutionEvent.BRIDGE_TOOL.equals(tool);
    }


    /** 플러그인 도구인가. 플러그인을 뗀 뒤에 온 기록도 가리도록 붙은 플러그인만 보지 않고 Control Plane 밖의 MCP 도구를 모두 센다. */
    private static boolean pluginTool(String tool, ToolDetailScope scope) {
        return scope.hides(tool) || tool != null && tool.startsWith(MCP_PREFIX) && !tool.startsWith(CONTROL_PLANE_PREFIX);
    }


    private Set<String> prefixes(AgentExecution execution) {
        return execution.agentId() == null ? Set.of() : connectorBindings.connectorToolPrefixes(execution.agentId());
    }


    /** 그 도구가 시작한 시각까지 트리에서 플러그인을 불렀는가. 시각을 모르면 불렀다고 본다. 조회가 실패해도 참이다. */
    private boolean afterConnector(AgentExecution execution, ToolDetailScope scope, ToolTraceRecord record) {
        if (scope.hides(record.toolName())) {
            return true;
        }
        if (record.startedAt() == null) {
            return true;
        }
        return connectorCalls.calledBefore(execution.treeRootId(), record.startedAt());
    }


    private static String errorType(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String stripped = value.strip();
        // Control Plane 이 막은 줄의 표시와 같은 값은 plugin 기록으로 받지 않는다. 실행한 뒤 실패한 줄이 막힌 줄로 보이지 않게 한다.
        if (ExecutionEvent.BLOCKED_ERROR_TYPE.equals(stripped)) {
            return "plugin_" + stripped;
        }
        return stripped.length() <= ExecutionEvent.ERROR_TYPE_LIMIT
            ? stripped
            : stripped.substring(0, ExecutionEvent.ERROR_TYPE_LIMIT);
    }
}
