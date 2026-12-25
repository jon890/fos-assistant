package com.bifos.assistant.acp.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.acp.config.AcpProperties;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.runtime.application.dto.RunImage;
import com.bifos.assistant.runtime.application.dto.RunLookup;
import com.bifos.assistant.runtime.application.dto.RunOutcome;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.FakeAcpAgent;
import com.bifos.assistant.testsupport.ApplicationSettings;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** ACP 구현이 스펙 REQ4 부터 REQ12 까지의 동작을 가짜 런타임에 어떻게 보내고 받는지 본다. */
class AcpAgentRuntimeTest {

    private static final RuntimeTarget DAD = new RuntimeTarget(RuntimeKind.ACP, null, "user-1");
    private static final RuntimeTarget MOM = new RuntimeTarget(RuntimeKind.ACP, null, "user-2");
    private static final RunImage PHOTO = new RunImage("[사진 1]", "data:image/png;base64,QUJD");

    private final FakeAcpAgent agent = new FakeAcpAgent();
    private AcpAgentRuntime runtime = runtime(Duration.ofSeconds(5), false);


    @AfterEach
    void stop() {
        runtime.shutdown();
    }


    @Test
    @DisplayName("답 조각을 모아 성공 결과로 내고 설정의 모델과 런타임이 알린 토큰을 남긴다")
    void completesWithOutputModelAndUsage() {
        agent.scenario(turn -> {
            turn.chunk("안녕").chunk("하세요");
            ObjectNode response = (ObjectNode)turn.end("end_turn");
            response.putObject("usage").put("inputTokens", 12).put("outputTokens", 3);
            return response;
        });

        RunResult result = run(command(DAD, "인사해 줘", null, null));

        assertThat(result.outcome()).isEqualTo(RunOutcome.SUCCEEDED);
        assertThat(result.output()).isEqualTo("안녕하세요");
        assertThat(result.runtime()).isEqualTo(new SessionRuntime("test-model", "test-provider"));
        assertThat(result.usage().inputTokens()).isEqualTo(12L);
        assertThat(result.usage().outputTokens()).isEqualTo(3L);
        assertThat(result.sessionLost()).isFalse();
    }


    @Test
    @DisplayName("사용량을 알리지 않는 런타임의 토큰은 비워 둔다")
    void leavesUsageEmptyWhenRuntimeOmitsIt() {
        RunResult result = run(command(DAD, "질문", null, null));

        assertThat(result.usage().inputTokens()).isNull();
        assertThat(result.usage().totalTokens()).isNull();
    }


    @Test
    @DisplayName("지침은 세션의 첫 메시지와 지침이 바뀐 메시지 앞에만 붙는다")
    void prependsInstructionsOnFirstAndChangedTurns() {
        RunResult first = run(command(DAD, "첫 질문", "공통 답변 지침과 요약 구역", null));
        run(command(DAD, "둘째 질문", "공통 답변 지침과 요약 구역", first.sessionId()));
        run(command(DAD, "셋째 질문", "바뀐 요약 구역", first.sessionId()));

        assertThat(promptTexts()).containsExactly(
            AcpUnit.INSTRUCTIONS_LABEL + "공통 답변 지침과 요약 구역" + AcpUnit.MESSAGE_LABEL + "첫 질문",
            "둘째 질문",
            AcpUnit.INSTRUCTIONS_LABEL + "바뀐 요약 구역" + AcpUnit.MESSAGE_LABEL + "셋째 질문");
    }


    @Test
    @DisplayName("결과의 세션 번호로 보낸 다음 turn 은 같은 세션으로 가고 세션을 새로 만들지 않는다")
    void continuesSameSession() {
        RunResult first = run(command(DAD, "첫 질문", null, "fos-control-plane-session"));
        RunResult second = run(command(DAD, "둘째 질문", null, first.sessionId()));

        assertThat(first.sessionId()).startsWith(RunCommand.RUNTIME_SESSION_PREFIX);
        assertThat(second.sessionId()).isEqualTo(first.sessionId());
        assertThat(agent.received("session/new")).hasSize(1);
        assertThat(agent.received("session/new").getFirst().path("cwd").asString()).isEqualTo("/work/user-1");
        assertThat(agent.received("session/load")).isEmpty();
        assertThat(first.sessionLost()).isFalse();
    }


    @Test
    @DisplayName("프로세스가 다시 뜬 뒤에는 세션을 불러와 잇고, 되풀이해 온 앞 대화는 답에 섞지 않는다")
    void loadsSessionAfterProcessRestart() {
        RunResult first = run(command(DAD, "첫 질문", null, null));
        agent.killAll();

        RunResult second = run(command(DAD, "둘째 질문", null, first.sessionId()));

        assertThat(agent.launchedUnits()).containsExactly("user-1", "user-1");
        assertThat(agent.received("session/load")).hasSize(1);
        assertThat(second.sessionId()).isEqualTo(first.sessionId());
        assertThat(second.sessionLost()).isFalse();
        assertThat(second.output()).isEqualTo("답");
    }


    @Test
    @DisplayName("세션을 불러오지 못하면 새 세션으로 돌고 이어받지 못했다고 알린다")
    void startsNewSessionWhenLoadFails() {
        RunResult first = run(command(DAD, "첫 질문", null, null));
        agent.killAll();
        agent.forgetSessions();

        RunResult second = run(command(DAD, "둘째 질문", null, first.sessionId()));

        assertThat(second.outcome()).isEqualTo(RunOutcome.SUCCEEDED);
        assertThat(second.sessionId()).isNotEqualTo(first.sessionId());
        assertThat(second.sessionLost()).isTrue();
    }


    @Test
    @DisplayName("중지하면 런타임에 취소를 보내고 실행이 취소로 끝난 뒤 같은 세션에 다음 메시지를 보낸다")
    void cancelsRunAndAcceptsNextTurn() {
        agent.scenario(turn -> turn.chunk("쓰는 중").awaitCancel().end("cancelled"));
        RunCommand command = command(DAD, "긴 글 써 줘", null, null);
        String runId = runtime.submit(command);
        assertThat(runtime.lookupRun(DAD, runId).state()).isEqualTo(RunLookup.State.RUNNING);

        runtime.stop(DAD, runId);
        RunResult stopped = runtime.awaitCompletion(command, runId);

        assertThat(stopped.outcome()).isEqualTo(RunOutcome.CANCELLED);
        assertThat(stopped.output()).isEqualTo("쓰는 중");
        assertThat(agent.received("session/cancel")).hasSize(1);
        assertThat(runtime.lookupRun(DAD, runId).state()).isEqualTo(RunLookup.State.FINISHED);

        agent.scenario(turn -> turn.chunk("다음 답").end("end_turn"));
        assertThat(run(command(DAD, "다음 질문", null, stopped.sessionId())).output()).isEqualTo("다음 답");
    }


    @Test
    @DisplayName("웹 검색을 도구 시작과 끝 사건으로 옮기고 검색어를 내용에 남긴다")
    void reportsWebSearchAsToolEvents() {
        agent.scenario(turn -> turn
            .toolCall("call-1", "web_search_tool", "rust latest stable")
            .toolDone("call-1", "completed")
            .chunk("1.90 입니다")
            .end("end_turn"));
        String runId = runtime.submit(command(DAD, "최신 버전 알려 줘", null, null));

        List<RunEvent> events = events(runId);

        assertThat(events).extracting(RunEvent::kind).containsExactly(
            RunEventKind.TOOL_STARTED, RunEventKind.TOOL_COMPLETED, RunEventKind.MESSAGE_DELTA, RunEventKind.RUN_COMPLETED);
        assertThat(events.get(0).toolName()).isEqualTo("web_search_tool");
        assertThat(events.get(0).detail()).contains("rust latest stable");
        assertThat(events.get(0).toolCallId()).isEqualTo("call-1");
        assertThat(events.get(1).failed()).isFalse();
    }


    @Test
    @DisplayName("런타임이 묻는 권한은 거절 선택지로 답하고 거절한 요청을 실패한 도구 사건으로 남긴다")
    void deniesPermissionRequests() {
        AtomicReference<JsonNode> answer = new AtomicReference<>();
        agent.scenario(turn -> {
            answer.set(turn.askPermission("call-9", "file_write"));
            return turn.chunk("쓰지 못했어요").end("end_turn");
        });
        String runId = runtime.submit(command(DAD, "파일 써 줘", null, null));

        List<RunEvent> events = events(runId);

        assertThat(answer.get().path("outcome").path("outcome").asString()).isEqualTo("selected");
        assertThat(answer.get().path("outcome").path("optionId").asString()).isEqualTo("reject");
        RunEvent denied = events.stream().filter(event -> event.kind() == RunEventKind.TOOL_COMPLETED).findFirst().orElseThrow();
        assertThat(denied.toolName()).isEqualTo("file_write");
        assertThat(denied.failed()).isTrue();
        assertThat(denied.detail()).isEqualTo(AcpRun.PERMISSION_DENIED);
        assertThat(events.getLast().kind()).isEqualTo(RunEventKind.RUN_COMPLETED);
    }


    @Test
    @DisplayName("이미지 입력을 알리지 않는 런타임에 사진을 보내면 런타임에 보내지 않고 실패로 끝낸다")
    void failsImageRunWhenRuntimeCannotTakeImages() {
        RunResult result = run(new RunCommand(DAD, "무슨 색이야", null, null, null, null, null, List.of(PHOTO)));

        assertThat(result.outcome()).isEqualTo(RunOutcome.FAILED);
        assertThat(result.statusLabel()).isEqualTo(RunResult.IMAGE_UNSUPPORTED);
        assertThat(agent.received("session/prompt")).isEmpty();
    }


    @Test
    @DisplayName("이미지 입력을 알린 런타임에는 사진을 image 블록으로 보낸다")
    void sendsImageBlockWhenRuntimeTakesImages() {
        agent.imageCapable(true);

        run(new RunCommand(DAD, "무슨 색이야", null, null, null, null, null, List.of(PHOTO)));

        JsonNode prompt = agent.received("session/prompt").getFirst().path("prompt");
        assertThat(prompt.get(1).path("text").asString()).isEqualTo("[사진 1]");
        assertThat(prompt.get(2).path("type").asString()).isEqualTo("image");
        assertThat(prompt.get(2).path("mimeType").asString()).isEqualTo("image/png");
        assertThat(prompt.get(2).path("data").asString()).isEqualTo("QUJD");
    }


    @Test
    @DisplayName("사진을 resource 로 보내게 설정한 런타임에는 blob 으로 보낸다")
    void sendsImageAsResourceBlobWhenConfigured() {
        runtime.shutdown();
        runtime = runtime(Duration.ofSeconds(5), true);

        RunResult result = run(new RunCommand(DAD, "무슨 색이야", null, null, null, null, null, List.of(PHOTO)));

        JsonNode block = agent.received("session/prompt").getFirst().path("prompt").get(2);
        assertThat(result.outcome()).isEqualTo(RunOutcome.SUCCEEDED);
        assertThat(block.path("type").asString()).isEqualTo("resource");
        assertThat(block.path("resource").path("mimeType").asString()).isEqualTo("image/png");
        assertThat(block.path("resource").path("blob").asString()).isEqualTo("QUJD");
    }


    @Test
    @DisplayName("두 사용자의 실행은 서로 다른 프로세스와 작업 디렉터리로 간다")
    void isolatesUsersByUnit() {
        run(command(DAD, "아빠 질문", null, null));
        run(command(MOM, "엄마 질문", null, null));

        assertThat(agent.launchedUnits()).containsExactly("user-1", "user-2");
        assertThat(agent.received("session/new")).extracting(params -> params.path("cwd").asString())
            .containsExactly("/work/user-1", "/work/user-2");
    }


    @Test
    @DisplayName("도는 중에 프로세스가 죽으면 실패로 끝나고 다음 제출이 프로세스를 다시 띄운다")
    void failsWhenProcessDiesAndRelaunchesOnNextSubmit() {
        CountDownLatch submitted = new CountDownLatch(1);
        agent.scenario(turn -> {
            assertThat(submitted.await(5, TimeUnit.SECONDS)).as("첫 실행 제출 완료").isTrue();
            return turn.chunk("쓰다가").die();
        });

        RunCommand command = command(DAD, "질문", null, null);
        String runId = runtime.submit(command);
        submitted.countDown();
        RunResult died = runtime.awaitCompletion(command, runId);

        assertThat(died.outcome()).isEqualTo(RunOutcome.FAILED);
        assertThat(died.statusLabel()).isEqualTo("interrupted");

        agent.scenario(turn -> turn.chunk("다시 답").end("end_turn"));
        assertThat(run(command(DAD, "다시 질문", null, died.sessionId())).output()).isEqualTo("다시 답");
        assertThat(agent.launchedUnits()).containsExactly("user-1", "user-1");
    }


    @Test
    @DisplayName("런타임이 로그인을 요구하면 AUTH REQUIRED 로 실패한다")
    void failsWithAuthRequiredWhenLoginExpired() {
        agent.scenario(turn -> {
            throw new FakeAcpAgent.Failure(AcpException.AUTH_REQUIRED, "authentication required");
        });

        RunResult result = run(command(DAD, "질문", null, null));

        assertThat(result.outcome()).isEqualTo(RunOutcome.FAILED);
        assertThat(result.statusLabel()).isEqualTo(RunResult.AUTH_REQUIRED);
    }


    @Test
    @DisplayName("한도까지 끝나지 않으면 취소를 보내고 HERMES RUN TIMEOUT 을 던지며 그 실행은 실패로 끝난다")
    void timesOutAtLimit() {
        runtime.shutdown();
        runtime = runtime(Duration.ofMillis(200), false);
        agent.scenario(turn -> turn.awaitCancel().end("cancelled"));
        RunCommand command = command(DAD, "질문", null, null);
        String runId = runtime.submit(command);

        assertThatThrownBy(() -> runtime.awaitCompletion(command, runId))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.HERMES_RUN_TIMEOUT);

        RunLookup lookup = runtime.lookupRun(DAD, runId);
        assertThat(lookup.state()).isEqualTo(RunLookup.State.FINISHED);
        assertThat(lookup.result().outcome()).isEqualTo(RunOutcome.FAILED);
    }


    @Test
    @DisplayName("런타임이 initialize 에 답하지 않으면 한도 뒤 HERMES RUN FAILED 를 던지고 다음 제출이 다시 띄운다")
    void failsSubmitWhenRuntimeHangsOnStart() {
        runtime.shutdown();
        runtime = new AcpAgentRuntime(
            new AcpProperties(true, Duration.ofMillis(200), Duration.ofMinutes(5), Duration.ofMinutes(20), Map.of(RuntimeKind.ACP, new AcpProperties.Launch(List.of("fake"), "/work", "unknown", "unknown", false))),
            agent, new VirtualThreadBackgroundTasks(), JsonMapper.builder().build());
        agent.silentOnStart(true);

        assertThatThrownBy(() -> runtime.submit(command(DAD, "질문", null, null)))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.HERMES_RUN_FAILED);

        agent.silentOnStart(false);
        assertThat(run(command(DAD, "다시 질문", null, null)).output()).isEqualTo("답");
        assertThat(agent.launchedUnits()).containsExactly("user-1", "user-1", "user-1");
    }


    @Test
    @DisplayName("런타임이 사건을 계속 보내며 끝나지 않아도 제출한 때부터 센 한도에 사건 읽기가 끝나고 실패로 끝난다")
    void endsEventReadingAtLimitEvenWhileEventsKeepComing() {
        runtime.shutdown();
        runtime = runtime(Duration.ofMillis(300), false);
        agent.scenario(turn -> {
            for (int i = 0; i < 200; i++) {
                turn.chunk("조각");
                Thread.sleep(20);
            }
            return turn.end("end_turn");
        });
        RunCommand command = command(DAD, "질문", null, null);
        String runId = runtime.submit(command);

        List<RunEvent> events = events(runId);

        assertThat(events.getLast().kind().terminal()).isFalse();
        assertThatThrownBy(() -> runtime.awaitCompletion(command, runId))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.HERMES_RUN_TIMEOUT);
        assertThat(runtime.lookupRun(DAD, runId).result().outcome()).isEqualTo(RunOutcome.FAILED);
    }


    @Test
    @DisplayName("설정에 모델을 적지 않은 런타임의 결과는 모델을 모른다고 적어 대화가 고른 모델로 채워지지 않게 한다")
    void reportsUnknownModelWhenNotConfigured() {
        runtime.shutdown();
        runtime = new AcpAgentRuntime(
            ApplicationSettings.of(AcpProperties.class, "assistant.runtime.acp.enabled=true",
                "assistant.runtime.acp.runtimes.acp.command=fake", "assistant.runtime.acp.runtimes.acp.cwd=/work"),
            agent, new VirtualThreadBackgroundTasks(), JsonMapper.builder().build());

        assertThat(run(command(DAD, "질문", null, null)).runtime()).isEqualTo(new SessionRuntime("unknown", "unknown"));
    }


    @Test
    @DisplayName("런타임이 initialize 에 오류로 답하면 그 프로세스를 끝내고 HERMES RUN FAILED 를 던진다")
    void closesProcessWhenInitializeFails() {
        agent.failOnStart(true);

        assertThatThrownBy(() -> runtime.submit(command(DAD, "질문", null, null)))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.HERMES_RUN_FAILED);

        assertThat(agent.aliveProcesses()).isZero();
    }


    @Test
    @DisplayName("보내지 못한 실행은 런타임이 쓴 오류 글을 뺀 원인을 ApiException 에 잇고 로그에도 종류와 코드만 남긴다")
    void keepsCauseAndLogsOnlyKindOfSubmitFailure() {
        agent.failOnStart(true);

        try (AcpObservationLogs logs = new AcpObservationLogs(AcpAgentRuntime.class)) {
            Throwable thrown = catchThrowable(() -> runtime.submit(command(DAD, "질문", null, null)));

            assertThat(thrown).isInstanceOf(ApiException.class).cause().isInstanceOf(AcpRedactedFailure.class)
                .hasMessage(AcpException.class.getName() + " code=-32603");
            StringWriter printed = new StringWriter();
            thrown.printStackTrace(new PrintWriter(printed));
            assertThat(printed.toString()).contains("AcpConnection.dispatch").doesNotContain("not ready");

            assertThat(logs.messages(Level.WARN)).singleElement().asString()
                .contains("cause=AcpException(code=-32603)")
                .doesNotContain("not ready");
        }
    }


    @Test
    @DisplayName("띄우는 명령이 없는 런타임에 보내면 HERMES RUN FAILED 를 던진다")
    void failsSubmitWhenProcessCannotStart() {
        AcpAgentRuntime unconfigured = new AcpAgentRuntime(
            new AcpProperties(true, Duration.ofSeconds(60), Duration.ofMinutes(5), Duration.ofMinutes(20), Map.of()), new ProcessAcpLauncher(new VirtualThreadBackgroundTasks()),
            new VirtualThreadBackgroundTasks(), JsonMapper.builder().build());

        assertThatThrownBy(() -> unconfigured.submit(command(DAD, "질문", null, null)))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.HERMES_RUN_FAILED);
    }


    private RunResult run(RunCommand command) {
        return runtime.awaitCompletion(command, runtime.submit(command));
    }


    private List<RunEvent> events(String runId) {
        List<RunEvent> events = new ArrayList<>();
        runtime.openEvents(DAD, runId, events::add, opened -> {
        }, ToolDetailScope.NONE);
        return events;
    }


    private List<String> promptTexts() {
        return agent.received("session/prompt").stream()
            .map(params -> params.path("prompt").get(0).path("text").asString())
            .toList();
    }


    private static RunCommand command(RuntimeTarget target, String input, String instructions, String sessionId) {
        return new RunCommand(target, input, instructions, sessionId, null, null, null);
    }


    private AcpAgentRuntime runtime(Duration runTimeout, boolean imageAsResource) {
        return new AcpAgentRuntime(
            new AcpProperties(
                true, Duration.ofSeconds(5), runTimeout, runTimeout,
                Map.of(RuntimeKind.ACP, new AcpProperties.Launch(
                    List.of("fake"), "/work/{unit}", "test-model", "test-provider", imageAsResource))),
            agent, new VirtualThreadBackgroundTasks(), JsonMapper.builder().build());
    }
}
