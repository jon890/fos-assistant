package com.bifos.assistant.mcp.tool.memory.application;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryMerges;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.port.EmbeddingUnavailableException;
import com.bifos.assistant.memory.config.MemoryEmbeddingProperties;
import com.bifos.assistant.memory.application.dto.MemorySearchCursor;
import com.bifos.assistant.memory.application.dto.MemorySearchPage;
import com.bifos.assistant.memory.application.MemoryRelevance;
import com.bifos.assistant.memory.application.QueryEmbedder;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.usage.execution.application.dto.ContextSourceRef;
import com.bifos.assistant.testsupport.ApplicationSettings;
import com.bifos.assistant.usage.execution.application.ExecutionContextSourceWriter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.memory.domain.MemoryKinds;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.LongStream;
import com.bifos.assistant.memory.application.dto.MemorySearchItem;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemoryReadArguments;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemorySearchArguments;
import com.bifos.assistant.mcp.tool.memory.application.service.McpMemorySearchTool;

/** 기억을 찾고 읽는 도구가 넘기는 질문 벡터, 결과의 시각, 로그를 본다. 권한과 커서는 {@code McpMemorySearchToolTest} 가 본다. */
class McpMemoryReadToolTest {
    private static final QueryEmbedder DISABLED = new QueryEmbedder(ApplicationSettings.of(MemoryEmbeddingProperties.class), null);

    private final CurrentUser user = new CurrentUser(7L, "user@example.com", "사용자", 1L, UserRole.MEMBER);
    private final MemoryService memories = mock(MemoryService.class);
    private final AgentExecution parent = mock(AgentExecution.class);
    private McpCaller caller;
    private ListAppender<ILoggingEvent> logs;


    @BeforeEach
    void captureLogs() {
        when(parent.id()).thenReturn(42L);
        when(memories.accessOf(any(), any())).thenReturn(MemoryAccess.none());
        caller = new McpCaller(user, parent, new McpCallContext("fos-root", "fos-root", "call_1"));
        logs = new ListAppender<>();
        logs.start();
        logger().addAppender(logs);
    }


    @AfterEach
    void stopCapturingLogs() {
        logger().detachAppender(logs);
    }


    @Test
    @DisplayName("기억 검색은 질문 임베딩을 먼저 만들어 넘기고 임베딩이 실패하면 빈 벡터로 키워드 검색을 한다")
    void embedsQuestionBeforeSearchAndFallsBackOnFailure() {
        MemoryEmbeddingProperties enabled = new MemoryEmbeddingProperties("http://embedding.test", "test-model", Duration.ofMillis(400), Duration.ofSeconds(30), 16, 16, 4_000, Duration.ofSeconds(60));
        when(memories.searchFor(any(), any(), any(), anyInt(), any(), any()))
            .thenReturn(new MemorySearchPage(List.of(), null, MemoryRelevance.SEARCH_HYBRID));
        MemorySearchCursor cursor = MemorySearchCursor.first("바퀴 언제 바꿨지");

        toolWith(new QueryEmbedder(enabled, (inputs, timeout) -> List.of(new float[] {1f, 0f})))
            .call(caller, new MemorySearchArguments("바퀴 언제 바꿨지", null, 10, null));
        toolWith(new QueryEmbedder(enabled, (inputs, timeout) -> {
            throw new EmbeddingUnavailableException("fake failure");
        })).call(caller, new MemorySearchArguments("바퀴 언제 바꿨지", null, 10, null));

        ArgumentCaptor<Optional<float[]>> vectors = ArgumentCaptor.captor();
        verify(memories, times(2)).searchFor(any(), any(), eq("바퀴 언제 바꿨지"), eq(10), eq(cursor), vectors.capture());
        assertThat(vectors.getAllValues().get(0)).hasValueSatisfying(vector -> assertThat(vector).containsExactly(1f, 0f));
        assertThat(vectors.getAllValues().get(1)).isEmpty();
    }


    @Test
    @DisplayName("기억 검색은 고친 시각을 UTC 가 아니라 서비스 시간대로 준다")
    void searchGivesServiceTime() {
        when(memories.searchFor(any(), any(), any(), anyInt(), any(), any())).thenReturn(new MemorySearchPage(
            List.of(new MemorySearchItem(3L, "바퀴", 2, Instant.parse("2026-12-13T13:40:00Z"), List.of("career"))), null, MemoryRelevance.SEARCH_KEYWORD));

        assertThat(toolWith(DISABLED).call(caller, new MemorySearchArguments("바퀴", null, 10, null)).text())
            .contains("2026-12-13T22:40+09:00", "\"kinds\":[\"career\"]").doesNotContain("13:40");
    }


    @Test
    @DisplayName("키워드만으로 매긴 검색의 다음 페이지는 질문을 임베딩하지 않는다")
    void skipsQueryEmbeddingForKeywordContinuation() {
        MemoryEmbeddingProperties enabled = new MemoryEmbeddingProperties("http://embedding.test", "test-model", Duration.ofMillis(400), Duration.ofSeconds(30), 16, 16, 4_000, Duration.ofSeconds(60));
        when(memories.searchFor(any(), any(), any(), anyInt(), any(), any()))
            .thenReturn(new MemorySearchPage(List.of(), null, MemoryRelevance.SEARCH_KEYWORD));
        List<String> embedded = new ArrayList<>();
        MemorySearchCursor keywordNext = new MemorySearchCursor(MemorySearchCursor.fingerprintOf("바퀴"), 10, false);

        toolWith(new QueryEmbedder(enabled, (inputs, timeout) -> {
            embedded.addAll(inputs);
            return List.of(new float[] {1f});
        })).call(caller, new MemorySearchArguments("바퀴", null, 10, keywordNext.encode()));

        assertThat(embedded).isEmpty();
        verify(memories).searchFor(any(), any(), eq("바퀴"), eq(10), eq(keywordNext), eq(Optional.empty()));
    }


    @Test
    @DisplayName("Memory 를 읽으면 부모 실행의 사용자로 읽고 실행 번호를 로그에 남긴다")
    void memoryReadUsesParentRunUserAndLogsRunId() {
        Memory memory = mock(Memory.class);
        when(memories.contentOf(memory)).thenReturn("본문");
        when(memory.kinds()).thenReturn(MemoryKinds.NONE);
        when(memories.bodyFor(eq(user), any(), eq(5L))).thenReturn(memory);

        assertThat(readTool().call(caller, new MemoryReadArguments(JsonMapper.shared().createObjectNode().put("id", 5))).error()).isFalse();

        assertThat(logs.list)
            .singleElement()
            .extracting(ILoggingEvent::getFormattedMessage)
            .isEqualTo("memory read userId=7 memoryId=5 executionId=42");
    }


    @Test
    @DisplayName("지문을 묻으면 본문만으로 만든 지문 줄을 종류 줄 뒤에 붙이고 덧붙인 글은 해시하지 않는다")
    void fingerprintLineUsesBodyOnly() {
        Memory memory = mock(Memory.class);
        when(memories.contentOf(memory)).thenReturn("본문");
        when(memory.kinds()).thenReturn(MemoryKinds.ofKnownKeys(List.of("role-preference")));
        when(memories.bodyFor(eq(user), any(), eq(5L))).thenReturn(memory);
        KnowledgeDocuments knowledge = mock(KnowledgeDocuments.class);
        when(knowledge.appendixOf(any(), any(), eq(memory))).thenReturn("\n덧붙임");

        String text = new McpMemoryReadTool(memories, knowledge, mock(ExecutionContextSourceWriter.class))
            .call(caller, new MemoryReadArguments(JsonMapper.shared().createObjectNode().put("id", 5).put("fingerprint", true)))
            .text();

        assertThat(text).isEqualTo("본문\n덧붙임\n\n[지금 종류(kinds): role-preference. 이 줄은 본문이 아니다]"
            + "\n\n[지문(fingerprint): 9118bb57091cfe7374e011b9979c8fc8-25d5abac. 이 줄은 본문이 아니다]");
    }


    @Test
    @DisplayName("지문 인자가 없거나 거짓이면 지문 줄을 붙이지 않는다")
    void fingerprintAbsentOrFalseOmitsLine() {
        Memory memory = mock(Memory.class);
        when(memories.contentOf(memory)).thenReturn("본문");
        when(memory.kinds()).thenReturn(MemoryKinds.NONE);
        when(memories.bodyFor(eq(user), any(), eq(5L))).thenReturn(memory);

        assertThat(readTool().call(caller, new MemoryReadArguments(JsonMapper.shared().createObjectNode().put("id", 5))).text()).isEqualTo("본문");
        assertThat(readTool().call(caller, new MemoryReadArguments(JsonMapper.shared().createObjectNode().put("id", 5).put("fingerprint", false))).text())
            .isEqualTo("본문");
    }


    @Test
    @DisplayName("지문 인자가 불리언이 아니면 기억 읽기 인자를 거절한다")
    void rejectsNonBooleanFingerprint() {
        JsonNode text = JsonMapper.shared().createObjectNode().put("id", 5).put("fingerprint", "yes");
        JsonNode number = JsonMapper.shared().createObjectNode().put("id", 5).put("fingerprint", 1);

        assertThatThrownBy(() -> new MemoryReadArguments(text)).isInstanceOf(McpArgumentsRejected.class);
        assertThatThrownBy(() -> new MemoryReadArguments(number)).isInstanceOf(McpArgumentsRejected.class);
    }


    @Test
    @DisplayName("여러 번호를 한 번에 읽으면 번호 줄로 나눠 싣고 읽을 수 없는 번호를 알리며, 본문을 낸 번호만 읽은 기록을 남긴다")
    void readsSeveralIdsAtOnce() {
        ExecutionContextSourceWriter writer = mock(ExecutionContextSourceWriter.class);
        body(5L, "첫 본문");
        body(6L, "둘째 본문");
        when(memories.bodyFor(eq(user), any(), eq(9L))).thenThrow(new ApiException(ErrorCode.MEMORY_NOT_FOUND, "memory not found"));

        McpToolResult result = readTool(writer).call(caller, idsOf(5, 9, 6, 5));

        assertThat(result.error()).isFalse();
        assertThat(result.text()).isEqualTo("[기억 5]\n첫 본문\n\n[기억 6]\n둘째 본문\n\n[읽을 수 없는 번호: 9]");
        assertThat(recorded(writer, 2)).containsExactly("memory:5", "memory:6");
    }


    @Test
    @DisplayName("글자 수 상한을 넘길 기억부터는 싣지 않고 다시 부를 번호로 알리며 읽은 기록을 남기지 않는다. 첫 기억은 길어도 싣는다")
    void leavesOutMemoriesOverLimitWithoutRecord() {
        ExecutionContextSourceWriter writer = mock(ExecutionContextSourceWriter.class);
        body(5L, "가".repeat(McpMemoryReadTool.MAX_CHARS));
        body(6L, "둘째 본문");
        body(7L, "셋째 본문");

        String text = readTool(writer).call(caller, idsOf(5, 6, 7)).text();

        assertThat(text).contains("[기억 5]", "[글이 길어 싣지 못한 번호: 6, 7. 아직 읽지 않았다.").doesNotContain("둘째 본문", "셋째 본문");
        assertThat(recorded(writer, 1)).containsExactly("memory:5");
    }


    @Test
    @DisplayName("여러 번호를 읽다 중간에 실패하면 모델이 받지 못한 앞 번호도 읽은 기록을 남기지 않는다")
    void recordsNothingWhenLaterReadFails() {
        ExecutionContextSourceWriter writer = mock(ExecutionContextSourceWriter.class);
        body(5L, "첫 본문");
        when(memories.bodyFor(eq(user), any(), eq(6L))).thenThrow(new IllegalStateException("합성 저장소 실패"));

        assertThatThrownBy(() -> readTool(writer).call(caller, idsOf(5, 6))).isInstanceOf(IllegalStateException.class);

        verify(writer, times(0)).append(any(), any(), any());
    }


    @Test
    @DisplayName("모두 읽을 수 없는 번호면 하나를 읽지 못했을 때와 같은 실패로 답한다")
    void failsWhenNoIdIsReadable() {
        when(memories.bodyFor(any(), any(), any())).thenThrow(new ApiException(ErrorCode.MEMORY_NOT_FOUND, "memory not found"));

        McpToolResult several = readTool().call(caller, idsOf(8, 9));

        assertThat(several.error()).isTrue();
        assertThat(several.text()).isEqualTo(readTool().call(caller, idsOf(8)).text());
    }


    @Test
    @DisplayName("번호가 없거나 정수가 아니거나 스무 개를 넘으면 기억 읽기 인자를 거절한다")
    void rejectsBadIds() {
        ObjectNode empty = JsonMapper.shared().createObjectNode();
        ObjectNode text = JsonMapper.shared().createObjectNode();
        text.putArray("ids").add("5");
        ObjectNode notArray = JsonMapper.shared().createObjectNode().put("ids", 5);

        assertThatThrownBy(() -> new MemoryReadArguments(empty)).isInstanceOf(McpArgumentsRejected.class);
        assertThatThrownBy(() -> new MemoryReadArguments(text)).isInstanceOf(McpArgumentsRejected.class);
        assertThatThrownBy(() -> new MemoryReadArguments(notArray)).isInstanceOf(McpArgumentsRejected.class);
        assertThatThrownBy(() -> idsOf(LongStream.rangeClosed(1, MemoryReadArguments.MAX_IDS + 1).toArray())).isInstanceOf(McpArgumentsRejected.class);
        assertThat(idsOf(LongStream.rangeClosed(1, MemoryReadArguments.MAX_IDS).toArray()).ids()).hasSize(MemoryReadArguments.MAX_IDS);
    }


    private void body(long id, String content) {
        Memory memory = mock(Memory.class);
        when(memories.contentOf(memory)).thenReturn(content);
        when(memory.kinds()).thenReturn(MemoryKinds.NONE);
        when(memories.bodyFor(eq(user), any(), eq(id))).thenReturn(memory);
    }


    private static MemoryReadArguments idsOf(long... ids) {
        ObjectNode body = JsonMapper.shared().createObjectNode();
        ArrayNode array = body.putArray("ids");
        LongStream.of(ids).forEach(array::add);
        return new MemoryReadArguments(body);
    }


    /** 그 도구가 남긴 읽은 기록의 참조다. */
    private static List<String> recorded(ExecutionContextSourceWriter writer, int count) {
        ArgumentCaptor<ContextSourceRef> refs = ArgumentCaptor.captor();
        verify(writer, times(count)).append(eq(42L), refs.capture(), eq("call_1"));
        return refs.getAllValues().stream().map(ContextSourceRef::ref).toList();
    }


    private McpMemoryReadTool readTool(ExecutionContextSourceWriter writer) {
        return new McpMemoryReadTool(memories, mock(KnowledgeDocuments.class, invocation -> ""), writer);
    }


    private McpMemoryReadTool readTool() {
        return new McpMemoryReadTool(memories, mock(KnowledgeDocuments.class, invocation -> ""), mock(ExecutionContextSourceWriter.class));
    }


    private McpMemorySearchTool toolWith(QueryEmbedder embedder) {
        return new McpMemorySearchTool(memories, mock(MemoryMerges.class), embedder, new ServiceTimeProperties("Asia/Seoul"));
    }


    private static Logger logger() {
        return (Logger)LoggerFactory.getLogger(McpMemoryReadTool.class);
    }
}
