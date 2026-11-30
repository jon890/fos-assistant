package com.bifos.assistant.acp.infra;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.acp.config.AcpProperties;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunOutcome;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.runtime.domain.type.TokenSource;
import com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks;
import com.bifos.assistant.testsupport.FakeAcpAgent;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** ACP 응답에 토큰이 없는 ZeroClaw 의 실행이 비용 기록 파일에서 토큰과 모델을 읽는지, 읽지 못하면 그렇다고 표시하는지 본다. */
class AcpUsageLedgerTest {

    private static final RuntimeTarget DAD = new RuntimeTarget(RuntimeKind.ZEROCLAW, null, "user-1");

    @TempDir
    Path root;

    private final FakeAcpAgent agent = new FakeAcpAgent();
    private AcpAgentRuntime runtime;


    @AfterEach
    void stop() {
        runtime.shutdown();
    }


    @Test
    @DisplayName("prompt 뒤에 이 세션이 쌓은 비용 기록만 더해 토큰과 마지막 모델을 남긴다")
    void sumsOnlyThisSessionsNewRecords() throws IOException {
        Path ledger = ledgerOf("user-1");
        append(ledger, record("old-session", "gpt-old", 1000, 1000, 0));
        runtime = zeroclaw(root.resolve("{unit}/costs.jsonl").toString());
        agent.scenario(turn -> {
            String session = turn.params().path("sessionId").asString();
            append(ledger, record(session, "gpt-first", 100, 10, 40));
            append(ledger, record("someone-else", "gpt-other", 7, 7, 0));
            append(ledger, record(session, "gpt-second", 50, 5, 0));
            return turn.end("end_turn");
        });

        RunResult result = run();

        assertThat(result.tokenSource()).isEqualTo(TokenSource.REPORTED);
        assertThat(result.usage()).isEqualTo(new TokenUsage(150L, 40L, 15L, 165L));
        assertThat(result.runtime()).isEqualTo(new SessionRuntime("gpt-second", "test-provider"));
    }


    @Test
    @DisplayName("prompt 의 답에 사용량이 있으면 비용 기록을 읽지 않고 그 값을 쓴다")
    void prefersUsageInThePromptResponse() {
        runtime = zeroclaw(root.resolve("{unit}/costs.jsonl").toString());
        agent.scenario(turn -> {
            ObjectNode response = (ObjectNode)turn.end("end_turn");
            response.putObject("usage").put("inputTokens", 12).put("outputTokens", 3);
            return response;
        });

        RunResult result = run();

        assertThat(result.tokenSource()).isEqualTo(TokenSource.REPORTED);
        assertThat(result.usage().inputTokens()).isEqualTo(12L);
        assertThat(result.runtime()).isEqualTo(new SessionRuntime("test-model", "test-provider"));
    }


    @Test
    @DisplayName("비용 기록 파일이 없거나 자리가 설정에 없으면 토큰을 비우고 읽지 못했다고 표시한다")
    void marksReadFailureWhenTheLedgerIsMissing() {
        runtime = zeroclaw(root.resolve("{unit}/costs.jsonl").toString());
        RunResult missingFile = run();
        runtime.shutdown();
        runtime = zeroclaw(null);
        RunResult unset = run();

        assertThat(List.of(missingFile, unset)).allSatisfy(result -> {
            assertThat(result.outcome()).isEqualTo(RunOutcome.SUCCEEDED);
            assertThat(result.tokenSource()).isEqualTo(TokenSource.READ_FAILED);
            assertThat(result.usage().inputTokens()).isNull();
            assertThat(result.runtime().model()).isEqualTo("test-model");
        });
    }


    @Test
    @DisplayName("이 세션의 기록 줄 모양이 다르거나 성공한 실행의 기록이 없으면 읽지 못했다고 표시한다")
    void marksReadFailureWhenTheShapeChanged() throws IOException {
        Path ledger = ledgerOf("user-1");
        append(ledger, record("old-session", "gpt-old", 1, 1, 0));
        runtime = zeroclaw(root.resolve("{unit}/costs.jsonl").toString());
        agent.scenario(turn -> {
            String session = turn.params().path("sessionId").asString();
            append(ledger, "{\"conversation_id\":\"" + session + "\",\"usage\":{\"prompt_tokens\":5}}");
            return turn.end("end_turn");
        });
        RunResult changed = run();
        agent.scenario(turn -> turn.end("end_turn"));
        RunResult none = run();

        assertThat(changed.tokenSource()).isEqualTo(TokenSource.READ_FAILED);
        assertThat(changed.usage().inputTokens()).isNull();
        assertThat(none.tokenSource()).isEqualTo(TokenSource.READ_FAILED);
    }


    @Test
    @DisplayName("취소된 실행은 기록이 없어도 읽지 못한 것으로 보지 않는다")
    void cancelledRunWithoutRecordsIsNotAFailure() throws IOException {
        append(ledgerOf("user-1"), record("old-session", "gpt-old", 1, 1, 0));
        runtime = zeroclaw(root.resolve("{unit}/costs.jsonl").toString());
        agent.scenario(turn -> turn.end("cancelled"));

        RunResult result = run();

        assertThat(result.outcome()).isEqualTo(RunOutcome.CANCELLED);
        assertThat(result.tokenSource()).isEqualTo(TokenSource.REPORTED);
        assertThat(result.usage().inputTokens()).isNull();
    }


    @Test
    @DisplayName("사용량 기록이 없는 ACP 런타임은 답에 토큰이 없으면 런타임이 주지 않는다고 표시한다")
    void runtimeWithoutLedgerMarksUsageUnavailable() {
        runtime = new AcpAgentRuntime(
            RuntimeKind.ZEROCLAW, properties(null), agent, new VirtualThreadBackgroundTasks(), JsonMapper.builder().build(),
            null) {
        };

        RunResult result = run();

        assertThat(result.tokenSource()).isEqualTo(TokenSource.UNAVAILABLE);
        assertThat(result.usage().inputTokens()).isNull();
    }


    private RunResult run() {
        RunCommand command = new RunCommand(DAD, "질문", null, null, null, null, null);
        return runtime.awaitCompletion(command, runtime.submit(command));
    }


    private Path ledgerOf(String unit) throws IOException {
        Path dir = Files.createDirectories(root.resolve(unit));
        return dir.resolve("costs.jsonl");
    }


    /** ZeroClaw 0.9.0 의 {@code CostRecord} 한 줄 모양이다. */
    private static String record(String conversationId, String model, long input, long output, long cached) {
        String cachedField = cached == 0 ? "" : ",\"cached_input_tokens\":" + cached;
        return "{\"id\":\"r\",\"usage\":{\"model\":\"" + model + "\",\"input_tokens\":" + input + ",\"output_tokens\":"
            + output + cachedField + ",\"total_tokens\":" + (input + output)
            + ",\"cost_usd\":0.0,\"timestamp\":\"2026-11-30T00:00:00Z\"},\"session_id\":\"daemon\",\"conversation_id\":\""
            + conversationId + "\"}";
    }


    private static void append(Path file, String line) {
        try {
            Files.writeString(file, line + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }


    private AcpAgentRuntime zeroclaw(String usageFile) {
        return new ZeroclawAgentRuntime(
            properties(usageFile), agent, new VirtualThreadBackgroundTasks(), JsonMapper.builder().build());
    }


    private static AcpProperties properties(String usageFile) {
        return new AcpProperties(
            true, Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(5),
            Map.of(RuntimeKind.ZEROCLAW, new AcpProperties.Launch(
                List.of("fake"), "/work/{unit}", "test-model", "test-provider", false, usageFile)));
    }
}
