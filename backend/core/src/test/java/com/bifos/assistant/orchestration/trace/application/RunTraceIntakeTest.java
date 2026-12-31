package com.bifos.assistant.orchestration.trace.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.orchestration.trace.application.dto.ModelTraceRecord;
import com.bifos.assistant.orchestration.trace.application.dto.PluginCallEnded;
import com.bifos.assistant.orchestration.trace.application.dto.ToolCallSucceeded;
import com.bifos.assistant.orchestration.trace.application.dto.ToolTraceRecord;
import com.bifos.assistant.orchestration.trace.application.port.PluginSecretArguments;
import com.bifos.assistant.orchestration.trace.application.port.ToolFieldNames;
import com.bifos.assistant.orchestration.trace.domain.entity.HermesSessionBinding;
import com.bifos.assistant.orchestration.trace.infra.repository.HermesSessionBindingRepository;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.application.ModelTraceWriter;
import com.bifos.assistant.usage.execution.application.ToolTraceWriter;
import com.bifos.assistant.usage.execution.application.dto.ToolTrace;
import com.bifos.assistant.usage.execution.application.port.ExecutionConnectorCalls;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.ModelCallExtras;
import com.bifos.assistant.usage.execution.domain.ModelTraceFacts;
import com.bifos.assistant.usage.execution.infra.repository.RunningExecutionRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;

class RunTraceIntakeTest {
    private static final String PROFILE = "dad";
    private static final Instant STARTED = Instant.parse("2026-11-24T00:00:10Z");

    private final HermesSessionBindingRepository bindings = mock(HermesSessionBindingRepository.class);
    private final RunningExecutionRepository executions = mock(RunningExecutionRepository.class);
    private final AgentConnectorBindings connectorBindings = mock(AgentConnectorBindings.class);
    private final ExecutionConnectorCalls connectorCalls = mock(ExecutionConnectorCalls.class);
    private final ToolTraceWriter writer = mock(ToolTraceWriter.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final LoginJudgeExecutions judges = mock(LoginJudgeExecutions.class);
    private final ModelTraceWriter modelTraces = mock(ModelTraceWriter.class);
    private final PluginSecretArguments secretArguments = mock(PluginSecretArguments.class);
    private final ToolFieldNames toolFields = mock(ToolFieldNames.class);
    private final RunTraceIntake intake = new RunTraceIntake(bindings, executions, connectorBindings, connectorCalls, writer, events, judges, modelTraces,
        secretArguments, toolFields);
    private final AgentExecution execution = mock(AgentExecution.class);


    @BeforeEach
    void setUp() {
        when(execution.id()).thenReturn(7L);
        when(execution.agentId()).thenReturn(3L);
        when(execution.treeRootId()).thenReturn(7L);
        when(connectorBindings.connectorToolPrefixes(3L)).thenReturn(Set.of("mcp__mail__"));
        when(bindings.findByProfileNameAndSessionId(anyString(), anyString())).thenReturn(Optional.empty());
        when(executions.findRunningAt(eq(PROFILE), eq("root-1"), any(), any(), any())).thenReturn(List.of(execution));
    }


    @Test
    @DisplayName("실패한 일반 도구의 오류 글을 가린 요약과 받은 그대로의 오류 종류로 넘긴다")
    void redactsErrorOfPlainTool() {
        String token = "sk-" + "b".repeat(40);

        int accepted = intake.receive(PROFILE, List.of(failed("terminal", "인증 실패 " + token, "PermissionError")));

        ToolTrace trace = captured();
        assertThat(accepted).isEqualTo(1);
        assertThat(trace.errorType()).isEqualTo("PermissionError");
        assertThat(trace.errorSummary()).startsWith("인증 실패").doesNotContain(token);
        assertThat(trace.durationMs()).isEqualTo(1_200L);
        assertThat(trace.toolName()).isEqualTo("terminal");
    }


    @Test
    @DisplayName("플러그인 도구와 플러그인 호출 뒤 도구는 원문 대신 가린 까닭과 오류 종류를 넘긴다")
    void keepsOnlyErrorTypeAfterConnector() {
        intake.receive(PROFILE, List.of(failed("mcp__mail__read", "메일 본문", "tool_error")));
        assertThat(captured().errorSummary()).isEqualTo(ToolDetailRedactor.CONNECTOR_ERROR_HIDDEN);

        when(connectorCalls.calledBefore(7L, STARTED)).thenReturn(true);
        intake.receive(PROFILE, List.of(failed("terminal", "파일 없음", "tool_error")));
        ArgumentCaptor<ToolTrace> traces = ArgumentCaptor.forClass(ToolTrace.class);
        verify(writer, times(2)).receive(eq(7L), eq("call_1"), traces.capture());
        assertThat(traces.getAllValues()).extracting(ToolTrace::errorSummary)
            .containsExactly(ToolDetailRedactor.CONNECTOR_ERROR_HIDDEN, "[플러그인 호출 뒤 오류 글 가림: 5자]")
            .noneMatch(summary -> summary.contains("메일 본문") || summary.contains("파일 없음"));
        assertThat(traces.getAllValues()).extracting(ToolTrace::errorType).containsOnly("tool_error");
    }


    @Test
    @DisplayName("실패한 플러그인 도구의 인자는 통째로 가리지 않고 비밀번호 칸, 카드 번호, 식별자만 가린 값으로 넘긴다")
    void redactsArgumentsOfFailedPluginTool() {
        when(secretArguments.of("mcp__mail__send")).thenReturn(Optional.of(Set.of()));
        String id = "0f8fad5b-d9cb-469f-a165-70867728950e";
        String args = "{\"to\":\"합성받는이\",\"password\":\"합성비밀\",\"card\":\"4111-1111-1111-1111\",\"draftId\":\"" + id + "\"}";

        intake.receive(PROFILE, List.of(failedWith("mcp__mail__send", args)));

        ToolTrace trace = captured();
        assertThat(trace.failedArguments())
            .contains("합성받는이", "\"password\":\"[가림]\"", "\"card\":\"[가림]\"", "[항목 1]")
            .doesNotContain("합성비밀", "4111", id);
        assertThat(trace.errorSummary()).isEqualTo(ToolDetailRedactor.CONNECTOR_ERROR_HIDDEN);
    }


    @Test
    @DisplayName("플러그인이 비밀 인자를 선언한 도구의 실패는 인자의 모양이 맞든 틀리든 값을 실행 기록과 WARN 로그 어디에도 남기지 않는다")
    void hidesDeclaredSecretArgumentsInRecordAndLog() {
        when(secretArguments.of("mcp__mail__submit")).thenReturn(Optional.of(Set.of("approvalNumber")));

        Map<String, String> expectedByArgs = Map.of(
            "{\"transactions\":[{\"merchant\":\"지어낸 가게\",\"approvalNumber\":\"00112233\"}]}",
            "{\"transactions\":[{\"merchant\":\"[가림]\",\"approvalNumber\":\"[가림]\"}]}",
            "{\"transactions[0].approvalNumber\":\"00112233\"}",
            "{\"transactions[0].approvalNumber\":\"[가림]\"}",
            "{\"approvalNumbers\":[\"00112233\"]}",
            "{\"approvalNumbers\":[\"[가림]\"]}",
            "{\"columns\":[\"approvalNumber\"],\"rows\":[[\"00112233\"]]}",
            "{\"columns\":[\"[가림]\"],\"rows\":[[\"[가림]\"]]}");

        expectedByArgs.forEach((args, expected) -> {
            List<String> logs = warnLogs(() -> intake.receive(PROFILE, List.of(failedWith("mcp__mail__submit", args))));

            assertThat(captured().failedArguments()).as(args).isEqualTo(expected);
            assertThat(logs).as(args).singleElement().asString().contains(expected).doesNotContain("00112233", "지어낸 가게");
        });
    }


    @Test
    @DisplayName("선언을 찾지 못한 플러그인 도구, 뗀 플러그인의 도구, 중계 도구의 실패는 인자와 오류 글을 통째로 가린다")
    void hidesAllArgumentsWithoutDeclaration() {
        when(secretArguments.of(anyString())).thenReturn(Optional.empty());

        for (String tool : List.of("mcp__mail__submit", "mcp__detached__submit", "tool_call")) {
            List<String> logs = warnLogs(() -> intake.receive(PROFILE, List.of(new ToolTraceRecord("root-1", "root-1", "call_1", tool, 1_200L,
                true, "tool_error", "Invalid input: received 00112233", STARTED, null,
                "{\"merchant\":\"지어낸 가게\",\"approvalNumber\":\"00112233\"}", false))));

            assertThat(captured().failedArguments()).as(tool).isEqualTo(ToolDetailRedactor.UNDECLARED_ARGUMENTS_HIDDEN);
            assertThat(captured().errorSummary()).as(tool).isEqualTo(ToolDetailRedactor.CONNECTOR_ERROR_HIDDEN);
            assertThat(logs).as(tool).singleElement().asString()
                .contains(ToolDetailRedactor.UNDECLARED_ARGUMENTS_HIDDEN).doesNotContain("00112233", "지어낸 가게");
        }
    }


    @Test
    @DisplayName("Control Plane 자신의 MCP 도구는 플러그인 선언을 찾지 않고 지금 규칙으로 가린다")
    void keepsArgumentsOfControlPlaneTool() {
        intake.receive(PROFILE, List.of(failedWith("mcp__fos_assistant__agent_list", "{\"query\":\"합성검색\"}")));

        assertThat(captured().failedArguments()).isEqualTo("{\"query\":\"합성검색\"}");
        verify(secretArguments, never()).of(anyString());
    }


    @Test
    @DisplayName("플러그인 호출 뒤에 실패한 일반 도구의 인자도 길이만 남기지 않고 가린 값으로 넘긴다")
    void redactsArgumentsAfterConnector() {
        when(connectorCalls.calledBefore(7L, STARTED)).thenReturn(true);

        intake.receive(PROFILE, List.of(failedWith("terminal", "{\"command\":\"ls 합성경로\"}")));

        assertThat(captured().failedArguments()).isEqualTo("{\"command\":\"ls 합성경로\"}");
    }


    @Test
    @DisplayName("내용을 남기지 않는 도구가 실패하면 그 도구가 선언한 칸 이름만 넘기고, 이름 자리에 온 영어 소문자 낱말도 글 없이 세기만 한다")
    void keepsOnlyDeclaredNamesOfWithheldTool() {
        String tool = "mcp__fos_assistant__browser_simple_auth_request";
        when(toolFields.of(tool)).thenReturn(Set.of("name", "method"));

        intake.receive(PROFILE, List.of(failedWith(tool, "{\"name\":\"합성이름\",\"hanbit\":{\"phone\":\"합성번호\"},\"합성값\":1}")));

        assertThat(captured().failedArguments()).isEqualTo(ToolDetailRedactor.WITHHELD_ARGUMENTS_HIDDEN + " 칸: name 모르는 칸 2개");
    }


    @Test
    @DisplayName("단일 위임의 실패 기록은 보조 브리프와 인자의 값 대신 선언한 이름과 오류 종류만 남긴다")
    void hidesDelegationBriefFailure() {
        String tool = "mcp__fos_assistant__agent_delegate";
        when(toolFields.of(tool)).thenReturn(Set.of("agent_code", "task", "brief"));
        intake.receive(PROFILE, List.of(new ToolTraceRecord("root-1", "root-1", "call_1", tool, 1_200L, true,
            "tool_error", "합성 브리프 오류 원문", STARTED, null,
            "{\"agent_code\":\"worker\",\"task\":\"합성 지시 원문\",\"brief\":{\"goal\":\"합성 브리프 원문\"},\"secret_field\":\"합성 값\"}", false)));

        ToolTrace trace = captured();
        assertThat(trace.failedArguments()).isEqualTo(ToolDetailRedactor.WITHHELD_ARGUMENTS_HIDDEN + " 칸: agent_code, task, brief 모르는 칸 1개");
        assertThat(trace.errorSummary()).isEqualTo(ToolDetailRedactor.WITHHELD_ERROR_HIDDEN);
        assertThat(trace.errorType()).isEqualTo("tool_error");
    }


    @Test
    @DisplayName("내용을 남기지 않는 도구의 선언을 찾지 못하면 칸 이름을 하나도 넘기지 않고 수만 넘긴다")
    void keepsNoNamesWhenWithheldToolIsNotFound() {
        String tool = "mcp__fos_assistant__browser_simple_auth_request";
        when(toolFields.of(tool)).thenReturn(Set.of());

        intake.receive(PROFILE, List.of(failedWith(tool, "{\"name\":\"합성이름\",\"method\":\"합성값\"}")));

        assertThat(captured().failedArguments()).isEqualTo(ToolDetailRedactor.WITHHELD_ARGUMENTS_HIDDEN + " 모르는 칸 2개");
    }


    @Test
    @DisplayName("WARN 로그에 넣는 글은 여러 줄 오류의 줄바꿈을 공백으로 바꿔 한 줄로 만든다")
    void flattensLineBreaksForWarnLog() {
        assertThat(RunTraceIntake.oneLine("첫 줄\n둘째 줄\r\n셋째 줄")).isEqualTo("첫 줄 둘째 줄 셋째 줄");
        assertThat(RunTraceIntake.oneLine(null)).isNull();
    }


    @ParameterizedTest
    @CsvSource({"mcp__fos_assistant__task_create,start_text", "mcp__fos_assistant__task_update,start_text",
        "mcp__fos_assistant__task_create,startText",
        "mcp__fos_assistant__task_create,instruction", "mcp__fos_assistant__task_update,instruction", "task_update,instruction"})
    @DisplayName("실패한 예약 작업 도구의 지시문과 시작 글은 WARN 로그와 저장할 인자에서 가리고 이름과 시각은 남긴다")
    void hidesTextOfFailedTaskTool(String tool, String field) {
        List<String> logs = warnLogs(() -> intake.receive(PROFILE, List.of(failedWith(tool,
            "{\"title\":\"주간 알림\",\"cron\":\"*/10 * * * *\",\"" + field + "\":\"합성 시작 글\"}"))));

        assertThat(captured().failedArguments())
            .contains("주간 알림", "*/10 * * * *", "\"" + field + "\":\"[가림]\"").doesNotContain("합성 시작 글");
        assertThat(logs).singleElement().asString().contains("주간 알림").doesNotContain("합성 시작 글");
    }


    @ParameterizedTest
    @ValueSource(strings = {"mcp__fos_assistant__task_create", "mcp__fos_assistant__task_update"})
    @DisplayName("실패한 예약 작업 도구가 옮긴 사용자의 글도 WARN 로그와 저장할 인자에서 배열째 가리고 이름과 시각은 남긴다")
    void hidesQuotesOfFailedTaskTool(String tool) {
        List<String> logs = warnLogs(() -> intake.receive(PROFILE, List.of(failedWith(tool,
            "{\"task\":\"주간 알림\",\"cron\":\"*/10 * * * *\",\"instruction\":\"합성 지시문\",\"request_quotes\":[\"합성 인용 하나\",\"합성 인용 둘\"]}"))));

        assertThat(captured().failedArguments())
            .contains("주간 알림", "*/10 * * * *", "\"instruction\":\"[가림]\"", "\"request_quotes\":\"[가림]\"")
            .doesNotContain("합성 지시문", "합성 인용");
        assertThat(logs).singleElement().asString().contains("주간 알림").doesNotContain("합성 지시문", "합성 인용");
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "{\"name\":\"mcp__fos_assistant__task_create\",\"arguments\":{\"title\":\"주간 알림\",\"start_text\":\"합성 시작 글\"}}",
        "{\"name\":\"mcp__fos_assistant__task_create\",\"arguments\":\"{\\\"title\\\":\\\"주간 알림\\\",\\\"start_text\\\":\\\"합성 시작 글\\\"}\"}"})
    @DisplayName("중계 도구로 부른 예약 작업 도구가 실패하면 안쪽 인자를 모두 가려 시작 글이 남지 않는다")
    void hidesStartTextBehindBridgeTool(String arguments) {
        intake.receive(PROFILE, List.of(failedWith(ExecutionEvent.BRIDGE_TOOL, arguments)));

        assertThat(captured().failedArguments()).isEqualTo(ToolDetailRedactor.UNDECLARED_ARGUMENTS_HIDDEN);
    }


    @Test
    @DisplayName("읽지 못한 예약 작업 도구의 인자는 시작 글이 남지 않게 통째로 가리고, 다른 도구의 같은 이름 칸은 그대로 둔다")
    void hidesUnreadableStartTextOnly() {
        intake.receive(PROFILE, List.of(failedWith("mcp__fos_assistant__task_create", "{\"start_text\":\"합성 시작 글")));
        assertThat(captured().failedArguments()).isEqualTo("[가림]");

        intake.receive(PROFILE, List.of(failedWith("terminal", "{\"start_text\":\"보통 글\"}")));
        assertThat(captured().failedArguments()).contains("보통 글");
    }


    @Test
    @DisplayName("성공한 도구 기록은 인자가 와도 넘기지 않는다")
    void dropsArgumentsOfSuccessfulTool() {
        intake.receive(PROFILE, List.of(new ToolTraceRecord(
            "root-1", "root-1", "call_1", "terminal", 1_200L, false, null, null, STARTED, null, "{\"command\":\"ls\"}", false)));

        ToolTrace trace = captured();
        assertThat(trace.failedArguments()).isNull();
        assertThat(trace.errorSummary()).isNull();
    }


    @Test
    @DisplayName("plugin 이 Control Plane 의 막힘 표시와 같은 오류 종류를 보내면 다른 이름으로 바꿔 넘긴다")
    void renamesErrorTypeThatMatchesBlockedMark() {
        intake.receive(PROFILE, List.of(failed("terminal", "실패", " " + ExecutionEvent.BLOCKED_ERROR_TYPE + " ")));

        assertThat(captured().errorType()).isEqualTo("plugin_" + ExecutionEvent.BLOCKED_ERROR_TYPE);
    }


    @Test
    @DisplayName("로그인 판단 실행의 도구 이름과 실패 여부만 판단 줄에 남기고 원문을 넘기지 않는다")
    void recordsMinimalJudgeToolTrace() {
        when(judges.judgeSession(eq(PROFILE), eq("root-1"), anyString())).thenReturn(true);
        when(judges.judgeExecutionId(PROFILE, "root-1", "root-1")).thenReturn(Optional.of(7L));
        when(judges.recordTool(7L, "root-1", "call_1", "terminal", true, 1_200L)).thenReturn(true);

        int accepted = intake.receive(PROFILE, List.of(failedWith("terminal", "가상의 민감한 입력")));

        assertThat(accepted).isEqualTo(1);
        verify(judges).recordTool(7L, "root-1", "call_1", "terminal", true, 1_200L);
        verify(writer, never()).receive(any(), any(), any());
    }


    @Test
    @DisplayName("로그인 판단 실행의 모델 왕복에는 입력과 답 없이 사용량과 시각을 기록한다")
    void recordsJudgeModelTrace() {
        ModelTraceRecord root = new ModelTraceRecord("root-1", Instant.parse("2026-12-08T00:00:00Z"),
            new ModelTraceFacts("root-1", "a".repeat(64), "b".repeat(64), false, 1, null, 1_500L, 1_200L, 80L, 0L, ModelCallExtras.UNKNOWN,
                Instant.parse("2026-12-08T00:00:01.500Z")));
        when(modelTraces.receive(anyLong(), any(), eq(false))).thenReturn(true);
        when(judges.judgeSession(PROFILE, "root-1", "root-1")).thenReturn(true);
        when(judges.judgeExecutionId(PROFILE, "root-1", "root-1")).thenReturn(Optional.of(7L));

        assertThat(intake.receiveModelTrace(PROFILE, List.of(root))).isEqualTo(1);
        verify(modelTraces).receive(7L, root.facts(), false);
    }


    @Test
    @DisplayName("성공한 도구는 걸린 시간만 넘기고 오류 칸을 비운다")
    void successCarriesDurationOnly() {
        intake.receive(PROFILE, List.of(record("terminal", "call_1", false, "ignored", "ignored")));

        ToolTrace trace = captured();
        assertThat(trace.errorType()).isNull();
        assertThat(trace.errorSummary()).isNull();
        assertThat(trace.durationMs()).isEqualTo(1_200L);
    }


    @Test
    @DisplayName("호출 번호가 없거나 등록된 하위 에이전트 session 이거나 실행이 하나로 정해지지 않으면 버린다")
    void dropsUnresolvedRecords() {
        assertThat(intake.receive(PROFILE, List.of(record("read_file", "", true, "x", "y")))).isZero();

        when(bindings.findByProfileNameAndSessionId(PROFILE, "child-1")).thenReturn(Optional.of(mock(HermesSessionBinding.class)));
        ToolTraceRecord child = new ToolTraceRecord("root-1", "child-1", "call_1", "web_search", 5L, false, null, null, STARTED);
        assertThat(intake.receive(PROFILE, List.of(child))).isZero();

        when(executions.findRunningAt(eq(PROFILE), eq("root-2"), any(), any(), any()))
            .thenReturn(List.of(execution, mock(AgentExecution.class)));
        ToolTraceRecord twoRuns = new ToolTraceRecord("root-2", "root-2", "call_1", "web_search", 5L, false, null, null, STARTED);
        assertThat(intake.receive(PROFILE, List.of(twoRuns))).isZero();

        ToolTraceRecord noTime = new ToolTraceRecord("root-1", "root-1", "call_1", "web_search", 5L, false, null, null, null);
        assertThat(intake.receive(PROFILE, List.of(noTime))).isZero();

        verify(writer, never()).receive(anyLong(), anyString(), any());
    }


    @Test
    @DisplayName("걸린 시간을 모르는 성공은 시작 시각을 한 시간 앞당겨 알리고, 시각이 없는 성공은 시작 시각 없이 알린다")
    void announcesSafeStartWhenDurationIsUnknown() {
        intake.receive(PROFILE, List.of(
            new ToolTraceRecord("root-1", "root-1", "", "mcp__shop__search", null, false, null, null, STARTED),
            new ToolTraceRecord("root-1", "root-1", "", "mcp__shop__read", 5L, false, null, null, null)));

        verify(events).publishEvent(new ToolCallSucceeded(PROFILE, "mcp__shop__search", STARTED.minusSeconds(3600)));
        verify(events).publishEvent(new ToolCallSucceeded(PROFILE, "mcp__shop__read", null));
    }


    @Test
    @DisplayName("호출 번호가 있는 기록은 하위 에이전트 session 이어도 호출의 끝을 사건으로 내고, 번호 없는 기록은 내지 않는다")
    void announcesPluginCallEnd() {
        when(bindings.findByProfileNameAndSessionId(PROFILE, "child-1")).thenReturn(Optional.of(mock(HermesSessionBinding.class)));
        ToolTraceRecord child = new ToolTraceRecord("root-1", "child-1", "call_2", "mcp__shop__search", 5L, false, null, null, STARTED);

        intake.receive(PROFILE, List.of(child, record("terminal", "", false, null, null), failed("terminal", "실패", "tool_error")));

        ArgumentCaptor<PluginCallEnded> ended = ArgumentCaptor.forClass(PluginCallEnded.class);
        verify(events, times(2)).publishEvent(ended.capture());
        // 성공한 MCP 도구는 연결의 마지막 사용 시각을 적는 사건도 낸다.
        verify(events).publishEvent(new ToolCallSucceeded(PROFILE, "mcp__shop__search", STARTED.minusSeconds(1)));
        assertThat(ended.getAllValues()).containsExactly(
            new PluginCallEnded(PROFILE, "root-1", "child-1", "call_2", false, null, false),
            new PluginCallEnded(PROFILE, "root-1", "root-1", "call_1", true, "tool_error", false));
    }


    @Test
    @DisplayName("기록의 문자열 표현에 오류 글 원문이 실리지 않는다")
    void recordToStringHidesErrorMessage() {
        assertThat(failed("terminal", "합성비밀표식", "tool_error").toString()).doesNotContain("합성비밀표식");
    }


    private static List<String> warnLogs(Runnable action) {
        Logger logger = (Logger)LoggerFactory.getLogger(RunTraceIntake.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            action.run();
        } finally {
            logger.detachAppender(logs);
        }
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }


    private ToolTrace captured() {
        ArgumentCaptor<ToolTrace> trace = ArgumentCaptor.forClass(ToolTrace.class);
        verify(writer, atLeastOnce()).receive(eq(7L), eq("call_1"), trace.capture());
        return trace.getValue();
    }


    private static ToolTraceRecord failed(String tool, String message, String type) {
        return record(tool, "call_1", true, type, message);
    }


    private static ToolTraceRecord failedWith(String tool, String arguments) {
        return new ToolTraceRecord("root-1", "root-1", "call_1", tool, 1_200L, true, "tool_error", "실패", STARTED, null, arguments, false);
    }


    private static ToolTraceRecord record(String tool, String callId, boolean failed, String type, String message) {
        return new ToolTraceRecord("root-1", "root-1", callId, tool, 1_200L, failed, type, message, STARTED);
    }
}
