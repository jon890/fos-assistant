package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.dto.HermesRunEvent;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.memory.application.McpMemoryReadTool;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemoryReadArguments;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.organize.application.service.MemoryOrganizeRunner;
import com.bifos.assistant.proactive.organize.config.MemoryOrganizeProperties;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.OverridableLiveProperties;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

/**
 * 기억이 많은 사용자의 하루 정리가 상한에 걸려도 남은 문서부터 이어지는지 본다(docs/features/memory/memory-capture-rules/design.md 의 「끝내지 못한 정리 이어
 * 가기」). 대역 모델은 도는 실행의 이름으로 실제 {@code memory_read} 도구를 부른다. 모든 값은 합성이다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class MemoryOrganizeResumeTest extends ProactiveTestSupport {

    /** application.yml 의 max-tool-calls 다. */
    private static final int MAX_TOOL_CALLS = 40;
    private static final int DOCUMENTS = 80;

    @Autowired
    MemoryOrganizeRunner runner;

    @Autowired
    LiveProperties<MemoryOrganizeProperties> properties;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    HermesRunEventStream eventStream;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    MemoryService memoryService;

    @Autowired
    McpMemoryReadTool readTool;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository events;

    private CurrentUser user;
    private int toolCalls;


    @BeforeEach
    void prepareOrganize() {
        OverridableLiveProperties.during(properties, new MemoryOrganizeProperties(true));
        when(connector.readToolGuard(anyString())).thenReturn(true);
        user = newUser();
        primaries.make(user, newAgent(user));
        toolCalls = 0;
    }


    @Test
    @DisplayName("문서가 80개인 사용자의 정리는 모든 문서를 아직 보지 않은 문서로 받고, 여러 번호를 한 번에 읽어 도구 상한 안에서 끝난다")
    void finishesEightyDocumentsWithinLimit() throws Exception {
        List<Long> all = documents(DOCUMENTS);
        List<String> results = new ArrayList<>();
        stub().willAnswer(command -> {
            for (int from = 0; from < all.size(); from += MemoryReadArguments.MAX_IDS) {
                results.add(read(all.subList(from, Math.min(from + MemoryReadArguments.MAX_IDS, all.size()))));
            }
            return result("completed");
        });

        tick();

        assertThat(toolCalls).as("80개를 읽는 데 쓴 도구 호출").isEqualTo(4).isLessThan(MAX_TOOL_CALLS);
        assertThat(String.join("\n", results)).contains(all.stream().map(id -> "[기억 " + id + "]").toList());
        assertThat(organizeChecks()).singleElement().satisfies(check -> assertThat(check.status()).isEqualTo(CheckStatus.SUCCEEDED));
        assertThat(section(lastInput(), "아직 보지 않은 문서", "앞 실행이 본 문서")).startsWith(" 80개").contains(lines(all));
        assertThat(section(lastInput(), "앞 실행이 본 문서", "남은 제안")).startsWith(" 0개");
    }


    @Test
    @DisplayName("상한에 걸린 정리는 끝내지 못한 까닭을 실행 줄에도 남기고, 같은 밤의 다음 실행이 읽지 않은 문서와 읽은 뒤 바뀐 문서부터 이어 한다")
    void resumesFromUnreadAndChangedDocuments() throws Exception {
        List<Long> all = documents(6);
        stopAtToolLimit(() -> {
            read(all.subList(0, 3));
            read(all.subList(3, 4));
        });

        tick();

        ProactiveCheck stopped = organizeChecks().getFirst();
        assertThat(stopped.status()).isEqualTo(CheckStatus.STOPPED);
        assertThat(stopped.errorCode()).isEqualTo("CHECK_TOOL_LIMIT");
        AgentExecution root = executions.findById(stopped.rootExecutionId()).orElseThrow();
        assertThat(root.errorCode()).as("까닭 없는 취소로 남지 않는다").isEqualTo("CHECK_TOOL_LIMIT");
        assertThat(root.status()).as("멈춘 뒤 늦게 온 도구 호출은 계속 거절한다").isEqualTo(ExecutionStatus.CANCELLED);

        clock.set(clock.instant().plusSeconds(60));
        jdbc.update("UPDATE memory SET updated_at = ? WHERE id = ?", Timestamp.from(clock.instant()), all.get(1));
        clock.set(clock.instant().plusSeconds(60));
        finishes();
        tick();

        assertThat(organizeChecks()).extracting(ProactiveCheck::status).containsExactly(CheckStatus.STOPPED, CheckStatus.SUCCEEDED);
        assertThat(section(lastInput(), "아직 보지 않은 문서", "앞 실행이 본 문서"))
            .as("바뀐 문서, 모델이 결과를 받았는지 모르는 마지막 호출의 문서, 읽지 않은 문서")
            .startsWith(" 4개").contains(lines(List.of(all.get(1), all.get(3), all.get(4), all.get(5))));
        assertThat(section(lastInput(), "앞 실행이 본 문서", "남은 제안")).startsWith(" 2개").contains(lines(List.of(all.get(0), all.get(2))));

        clock.set(clock.instant().plus(Duration.ofDays(1)));
        tick();
        assertThat(section(lastInput(), "아직 보지 않은 문서", "앞 실행이 본 문서")).as("성공한 다음 날은 처음부터 본다").startsWith(" 6개");
    }


    @Test
    @DisplayName("문서 목록은 요약이 있는 문서에 요약을 한 줄로 함께 주어 본문을 읽지 않고도 정리할 문서를 고르게 하고, 요약이 없으면 제목만 준다")
    void listsSummaries() throws Exception {
        Long brief = memoryService.create(user, MemoryScope.USER, "합성 산책", "아침마다\n걷는다", false).id();
        Long lengthy = memoryService.create(user, MemoryScope.USER, "합성 긴 글", "가".repeat(Memory.SUMMARY_MAX + 1), false).id();
        finishes();

        tick();

        assertThat(section(lastInput(), "아직 보지 않은 문서", "앞 실행이 본 문서").lines())
            .anyMatch(line -> line.startsWith("- 번호 " + brief + ",") && line.endsWith("제목: 합성 산책, 요약: 아침마다 걷는다"))
            .anyMatch(line -> line.startsWith("- 번호 " + lengthy + ",") && line.endsWith("제목: 합성 긴 글"));
    }


    @Test
    @DisplayName("상한에 걸렸는데 새로 읽은 문서가 없으면 같은 밤에 다시 열지 않고 다음 날 연다")
    void doesNotRepeatWithoutProgress() throws Exception {
        documents(3);
        stopAtToolLimit(() -> {
        });

        tick();
        tick();
        tick();
        assertThat(organizeChecks()).hasSize(1);

        clock.set(clock.instant().plus(Duration.ofDays(1)));
        tick();
        assertThat(organizeChecks()).hasSize(2);
    }


    @Test
    @DisplayName("모든 문서를 한 번에 읽고 합치다 상한에 멈춘 정리는, 읽기 뒤에 다른 도구를 불렀으므로 읽은 것으로 세고 같은 밤에 이어 연다")
    void resumesAfterSingleReadFollowedByMerge() throws Exception {
        List<Long> all = documents(3);
        stopAtToolLimit(() -> {
            read(all);
            toolEvent(1, ExecutionEventType.TOOL_STARTED, "memory_read", "call_" + toolCalls);
            toolEvent(2, ExecutionEventType.TOOL_COMPLETED, "memory_read", "call_" + toolCalls);
            toolEvent(3, ExecutionEventType.TOOL_STARTED, "memory_remember", "call_merge");
        });
        tick();
        assertThat(organizeChecks()).singleElement().satisfies(check -> assertThat(check.status()).isEqualTo(CheckStatus.STOPPED));

        finishes();
        tick();

        assertThat(organizeChecks()).extracting(ProactiveCheck::status).containsExactly(CheckStatus.STOPPED, CheckStatus.SUCCEEDED);
        assertThat(section(lastInput(), "아직 보지 않은 문서", "앞 실행이 본 문서")).startsWith(" 0개");
        assertThat(section(lastInput(), "앞 실행이 본 문서", "남은 제안")).startsWith(" 3개").contains(lines(all));
    }


    @Test
    @DisplayName("한 번에 함께 부른 도구는 읽기가 끝나기 전에 시작했으므로, 결과를 받지 못하고 멈춘 읽기를 읽은 것으로 세지 않는다")
    void doesNotCountReadWithoutLaterCall() throws Exception {
        List<Long> all = documents(3);
        stopAtToolLimit(() -> {
            read(all);
            toolEvent(1, ExecutionEventType.TOOL_STARTED, "memory_read", "call_" + toolCalls);
            toolEvent(2, ExecutionEventType.TOOL_STARTED, "memory_search", "call_together");
            toolEvent(3, ExecutionEventType.TOOL_COMPLETED, "memory_read", "call_" + toolCalls);
        });
        tick();
        tick();
        assertThat(organizeChecks()).hasSize(1);

        clock.set(clock.instant().plus(Duration.ofDays(1)));
        finishes();
        tick();
        assertThat(section(lastInput(), "아직 보지 않은 문서", "앞 실행이 본 문서")).startsWith(" 3개");
    }


    @Test
    @DisplayName("문서가 목록 상한보다 많으면 상한까지만 싣고 싣지 못한 수를 한 줄로 알린다")
    void capsListedDocuments() throws Exception {
        documents(203);
        finishes();

        tick();

        String unread = section(lastInput(), "아직 보지 않은 문서", "앞 실행이 본 문서");
        assertThat(unread).startsWith(" 203개").contains("목록에 싣지 못한 문서가 3개 더 있다");
        assertThat(unread.lines().filter(line -> line.startsWith("- 번호 "))).hasSize(200);
    }


    @Test
    @DisplayName("201개 중 첫 문서를 읽고 멈추면 다음 목록에는 빠졌던 마지막 문서까지 200개가 번호순으로 나온다")
    void listsOverflowAfterProgress() throws Exception {
        List<Long> all = documents(201);
        stopAtToolLimit(() -> {
            read(all.subList(0, 1));
            read(all.subList(1, 2));
        });

        tick();

        String unread = section(lastInput(), "아직 보지 않은 문서", "앞 실행이 본 문서");
        assertThat(unread).startsWith(" 201개").contains("목록에 싣지 못한 문서가 1개 더 있다");
        assertThat(listedIds(unread)).containsExactlyElementsOf(all.subList(0, 200));

        finishes();
        tick();

        String remaining = section(lastInput(), "아직 보지 않은 문서", "앞 실행이 본 문서");
        assertThat(remaining).startsWith(" 200개").doesNotContain("목록에 싣지 못한 문서");
        assertThat(listedIds(remaining)).containsExactlyElementsOf(all.subList(1, 201));
    }


    @Test
    @DisplayName("긴 본문 묶음에서 빠진 번호는 다음 실행에서 다시 읽고 후속 도구를 부른 뒤에야 읽은 목록에 들어간다")
    void countsOmittedDocumentOnlyAfterRetry() throws Exception {
        String lastBody = "나".repeat(2_000);
        List<Long> all = IntStream.rangeClosed(1, 20)
            .mapToObj(i -> memoryService.create(user, MemoryScope.USER, "합성 긴 문서 " + i, i == 20 ? lastBody : "가".repeat(2_000), false).id())
            .toList();
        List<String> results = new ArrayList<>();
        stopAtToolLimit(() -> results.add(readThenSearch(all)));
        tick();
        assertThat(results).hasSize(1);
        assertThat(results.getFirst()).contains("글이 길어 싣지 못한 번호: " + all.getLast() + ".").doesNotContain(lastBody);

        stopAtToolLimit(() -> results.add(readThenSearch(List.of(all.getLast()))));
        tick();
        assertThat(listedIds(section(lastInput(), "아직 보지 않은 문서", "앞 실행이 본 문서"))).containsExactly(all.getLast());
        assertThat(results).hasSize(2);
        assertThat(results.getLast()).contains(lastBody);

        finishes();
        tick();
        assertThat(listedIds(section(lastInput(), "앞 실행이 본 문서", "남은 제안"))).containsExactlyElementsOf(all);
    }


    @Test
    @DisplayName("같은 밤에 세 번 멈추면 다음 날까지 진행을 유지하되 읽은 시각과 수정 시각이 같은 문서는 다시 확인한다")
    void rechecksConcurrentEditAfterNightlyAttempts() throws Exception {
        List<Long> all = documents(5);
        for (List<Long> batch : List.of(all.subList(0, 1), all.subList(1, 2), all.subList(2, 4))) {
            stopAtToolLimit(() -> readThenSearch(batch));
            tick();
        }
        jdbc.update("UPDATE memory SET updated_at = ? WHERE id = ?", Timestamp.from(clock.instant()), all.get(2));
        finishes();
        tick();
        assertThat(organizeChecks()).extracting(ProactiveCheck::status).containsExactly(CheckStatus.STOPPED, CheckStatus.STOPPED, CheckStatus.STOPPED);

        clock.set(clock.instant().plus(Duration.ofDays(1)));
        tick();

        assertThat(listedIds(section(lastInput(), "아직 보지 않은 문서", "앞 실행이 본 문서"))).containsExactly(all.get(2), all.get(4));
        assertThat(listedIds(section(lastInput(), "앞 실행이 본 문서", "남은 제안"))).containsExactly(all.get(0), all.get(1), all.get(3));
    }


    @Test
    @DisplayName("모델 한도로 실패한 날은 다시 열지 않고, 다음 날 읽지 않은 문서부터 이어 한다")
    void waitsForNextDayAfterModelQuota() throws Exception {
        List<Long> all = documents(3);
        stub().beforeAwait(() -> {
            read(all.subList(0, 2));
            read(all.subList(2, 3));
            // 제출한 뒤 도는 중에 한도가 찬다
            stub().willFail(new ApiException(ErrorCode.MODEL_QUOTA_EXHAUSTED, "quota exhausted (429)"));
        });
        stub().willAnswer(command -> result("completed"));

        for (int attempt = 0; attempt < 4; attempt++) {
            tick();
        }
        assertThat(organizeChecks()).singleElement()
            .satisfies(check -> assertThat(check.errorCode()).isEqualTo(ErrorCode.MODEL_QUOTA_EXHAUSTED.name()));

        clock.set(clock.instant().plus(Duration.ofDays(1)));
        stub().reset();
        finishes();
        tick();
        assertThat(organizeChecks()).hasSize(2);
        assertThat(section(lastInput(), "아직 보지 않은 문서", "앞 실행이 본 문서")).startsWith(" 1개").contains("번호 " + all.get(2) + ",");
    }


    private String readThenSearch(List<Long> ids) {
        String result = read(ids);
        toolEvent(1, ExecutionEventType.TOOL_STARTED, "memory_read", "call_" + toolCalls);
        toolEvent(2, ExecutionEventType.TOOL_COMPLETED, "memory_read", "call_" + toolCalls);
        toolEvent(3, ExecutionEventType.TOOL_STARTED, "memory_search", "call_search");
        return result;
    }


    private static List<Long> listedIds(String section) {
        return section.lines().filter(line -> line.startsWith("- 번호 "))
            .map(line -> Long.valueOf(line.substring("- 번호 ".length(), line.indexOf(','))))
            .toList();
    }


    /** 도구 호출이 상한을 넘게 하고, 멈추기를 받은 뒤 {@code reads} 의 읽기를 남긴 채 취소로 끝낸다. */
    private void stopAtToolLimit(Runnable reads) {
        CountDownLatch stopReceived = new CountDownLatch(1);
        stub().onStop(runId -> stopReceived.countDown());
        stub().beforeAwait(() -> {
            await(stopReceived);
            reads.run();
        });
        stub().willAnswer(command -> result("cancelled"));
        streams(MAX_TOOL_CALLS + 1);
    }


    private void finishes() {
        stub().beforeAwait(() -> {
        });
        stub().willAnswer(command -> result("completed"));
        streams(0);
    }


    private void streams(int count) {
        doAnswer(invocation -> {
            Consumer<HermesRunEvent> onEvent = invocation.getArgument(3);
            IntStream.range(0, count).forEach(i -> onEvent.accept(new HermesRunEvent("tool.started", null, "memory_read", "read-" + i, null, null)));
            return null;
        }).when(eventStream).open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));
    }


    /** 도는 정리 실행의 이름으로 번호들을 한 번에 읽는다. */
    private String read(List<Long> ids) {
        clock.set(clock.instant().plusSeconds(1));
        ProactiveCheck check = organizeChecks().getLast();
        AgentExecution root = executions.findById(check.rootExecutionId()).orElseThrow();
        ArrayNode numbers = JsonMapper.shared().createArrayNode();
        ids.forEach(numbers::add);
        toolCalls++;
        return readTool.call(
            new McpCaller(user, root, new McpCallContext("fos-root", "fos-root", "call_" + toolCalls)).organizing(check.organizeCollections()),
            new MemoryReadArguments(JsonMapper.shared().createObjectNode().set("ids", numbers))).text();
    }


    /** 도는 정리 실행의 도구 사건을 남긴다. 상한을 넘기는 사건과 순서 번호가 겹치지 않게 뒤쪽 번호를 쓴다. */
    private void toolEvent(int order, ExecutionEventType type, String tool, String callId) {
        events.save(ExecutionEvent.builder()
            .executionId(organizeChecks().getLast().rootExecutionId())
            .sequence(1_000 + order)
            .eventType(type)
            .toolName(tool)
            .toolCallId(callId)
            .occurredAt(clock.instant())
            .build());
    }


    private List<Long> documents(int count) {
        return IntStream.rangeClosed(1, count)
            .mapToObj(i -> memoryService.create(user, MemoryScope.USER, "합성 문서 " + i, "합성 본문 " + i, false))
            .map(Memory::id)
            .toList();
    }


    private static List<String> lines(List<Long> ids) {
        return ids.stream().map(id -> "- 번호 " + id + ",").toList();
    }


    private static String section(String input, String from, String to) {
        String after = input.substring(input.indexOf("\n" + from) + from.length() + 1);
        return after.substring(0, after.indexOf("\n" + to));
    }


    private String lastInput() {
        HermesRunCommand sent = stub().received().getLast();
        return sent.input();
    }


    private void tick() throws InterruptedException {
        runner.runFor(List.of(users.findById(user.id()).orElseThrow()));
        awaitIdle();
    }


    private List<ProactiveCheck> organizeChecks() {
        return checks.findAll().stream()
            .filter(row -> row.userId().equals(user.id()) && row.trigger() == CheckTrigger.MEMORY_ORGANIZE)
            .toList();
    }


    private static HermesRunResult result(String status) {
        return HermesRunResult.of("run-" + UUID.randomUUID(), null, status, "정리했다", "model", "provider", TokenUsage.empty());
    }


    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}
