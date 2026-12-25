package com.bifos.assistant.mcp.application;

import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import static org.assertj.core.api.Assertions.assertThat;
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
import com.bifos.assistant.agent.application.AgentCapabilitiesReader;
import com.bifos.assistant.agent.application.dto.AgentCapabilities;
import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactWriteRequest;
import com.bifos.assistant.chat.artifact.application.ArtifactWriteService;
import com.bifos.assistant.chat.attachment.application.SentTextAttachments;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.port.EmbeddingUnavailableException;
import com.bifos.assistant.memory.config.MemoryEmbeddingProperties;
import com.bifos.assistant.memory.application.dto.MemorySearchCursor;
import com.bifos.assistant.memory.application.dto.MemorySearchPage;
import com.bifos.assistant.memory.application.MemoryRelevance;
import com.bifos.assistant.memory.application.QueryEmbedder;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.work.application.DelegationWaiter;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.ApplicationSettings;
import com.bifos.assistant.usage.execution.application.ExecutionContextSourceWriter;
import com.bifos.assistant.usage.execution.application.ExecutionDeliveryWriter;
import com.bifos.assistant.usage.execution.application.ExecutionOutputs;
import com.bifos.assistant.usage.execution.application.ExecutionProgress;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkLine;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.orchestration.work.application.dto.WorkWait;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.memory.domain.MemoryKinds;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import com.bifos.assistant.memory.application.dto.MemorySearchItem;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

class McpToolServiceTest {
    private final CurrentUser user = new CurrentUser(7L, "user@example.com", "사용자", 1L, UserRole.MEMBER);
    private final ArtifactWriteRequest request = new ArtifactWriteRequest(
        UUID.randomUUID(), "image.png", null, "https://images.example.com/a.png?private=value", null, null);
    private final ArtifactWriteService artifacts = mock(ArtifactWriteService.class);
    private final MemoryService memories = mock(MemoryService.class);
    private final McpToolService tools = new McpToolService(
        memories,
        new QueryEmbedder(ApplicationSettings.of(MemoryEmbeddingProperties.class), null),
        artifacts,
        mock(AgentDelegationService.class),
        mock(SentTextAttachments.class),
        mock(DelegationWaiter.class),
        mock(AgentCapabilitiesReader.class),
        mock(ExecutionDeliveryWriter.class),
        mock(ExecutionOutputs.class),
        mock(ExecutionContextSourceWriter.class),
        mock(AgentRepository.class),
        mock(AgentConnectorBindings.class),
        mock(McpFollowUpTools.class),
        mock(McpToolCatalog.class),
        mock(KnowledgeDocuments.class, invocation -> ""),
        Clock.systemUTC(), new ServiceTimeProperties("Asia/Seoul"), mock(ExecutionProgress.class));
    private final AgentExecution parent = mock(AgentExecution.class);
    private McpCaller caller;
    private ListAppender<ILoggingEvent> logs;


    @Test
    @DisplayName("자동 답이 먼저 받은 실패는 도구에서 까닭을 중복 전달하지 않고 다음 차례에 결과가 온다고 알린다")
    void alreadyDeliveredFailureComesInLaterTurn() {
        WorkDelegations works = mock(WorkDelegations.class);
        DelegationWaiter waiter = mock(DelegationWaiter.class);
        McpWorkTools workTools = new McpWorkTools(tools, works, null, waiter, null, null, null, Clock.systemUTC(), null, null, null, null);
        when(parent.profileName()).thenReturn("assistant");
        when(works.kindOf(parent)).thenReturn(WorkOrigin.WORK);
        when(works.createSingle(eq(user), eq(parent), any(), eq("worker"), eq("조회"), eq(null), eq(Map.of())))
            .thenReturn(WorkCreated.saved(1L, List.of(1L)));
        WorkLine failure = new WorkLine(1L, 1L, "조회", "worker", SubtaskStatus.FAILED, List.of(), null, null, null, false);
        when(waiter.awaitWork(parent, 1L)).thenReturn(new WorkWait(List.of(failure), true, true, false, false));

        var response = workTools.delegate(caller, "worker", "조회", false, true, null);

        assertThat(response.toString()).contains("다음 차례에 따로 온다").doesNotContain("한 번만 다시 맡기거나 직접");
    }


    @Test
    @DisplayName("맡긴 답이 결과를 바로 받으면 결제를 넘긴 일의 남은 결제 안내를 함께 준다")
    void deliveredResultCarriesRemainingPaymentNote() {
        WorkDelegations works = mock(WorkDelegations.class);
        DelegationWaiter waiter = mock(DelegationWaiter.class);
        WorkViews views = mock(WorkViews.class);
        McpWorkTools workTools = new McpWorkTools(tools, works, views, waiter, null, null, null, Clock.systemUTC(), null, null, null, null);
        when(parent.profileName()).thenReturn("fos");
        when(works.kindOf(parent)).thenReturn(WorkOrigin.WORK);
        when(works.createSingle(eq(user), eq(parent), any(), eq("worker"), eq("요금 납부"), eq(null), eq(Map.of())))
            .thenReturn(WorkCreated.saved(1L, List.of(1L)));
        WorkLine done = new WorkLine(1L, 1L, "요금 납부", "worker", SubtaskStatus.SUCCEEDED, List.of(), null, "관리비를 냈다", null, false);
        when(waiter.awaitWork(parent, 1L)).thenReturn(new WorkWait(List.of(done), true, true, false, true));
        when(views.remainingPaymentNote(1L)).thenReturn(Optional.of("남은 결제 안내"));

        assertThat(workTools.delegate(caller, "worker", "요금 납부", false, true, null).toString()).contains("관리비를 냈다", "남은 결제 안내");
    }


    @BeforeEach
    void captureLogs() {
        when(parent.id()).thenReturn(42L);
        when(memories.accessOf(any())).thenReturn(MemoryAccess.none());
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

        toolsWith(new QueryEmbedder(enabled, (inputs, timeout) -> List.of(new float[] {1f, 0f})))
            .searchMemory(caller, "바퀴 언제 바꿨지", 10, cursor);
        toolsWith(new QueryEmbedder(enabled, (inputs, timeout) -> {
            throw new EmbeddingUnavailableException("fake failure");
        })).searchMemory(caller, "바퀴 언제 바꿨지", 10, cursor);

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

        assertThat(resultText(tools.searchMemory(caller, "바퀴", 10, MemorySearchCursor.first("바퀴"))))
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

        toolsWith(new QueryEmbedder(enabled, (inputs, timeout) -> {
            embedded.addAll(inputs);
            return List.of(new float[] {1f});
        })).searchMemory(caller, "바퀴", 10, keywordNext);

        assertThat(embedded).isEmpty();
        verify(memories).searchFor(any(), any(), eq("바퀴"), eq(10), eq(keywordNext), eq(Optional.empty()));
    }


    @Test
    @DisplayName("agent list 는 소개와 붙은 서비스, 스킬을 비어 있지 않을 때만 싣는다")
    void agentListCarriesIntroductionAndCapabilitiesOnlyWhenPresent() {
        AgentDelegationService delegations = mock(AgentDelegationService.class);
        AgentCapabilitiesReader capabilities = mock(AgentCapabilitiesReader.class);
        Agent shopper = listedAgent(1L, "shop", "쇼핑 담당", "쇼핑을 맡아요");
        Agent plain = listedAgent(2L, "plain", "비서", null);
        when(delegations.list(user)).thenReturn(List.of(shopper, plain));
        when(capabilities.read(List.of(shopper, plain))).thenReturn(Map.of(
            1L, new AgentCapabilities(List.of("네이버 쇼핑"), List.of("장보기")),
            2L, AgentCapabilities.NONE));
        McpCaller caller = mock(McpCaller.class);
        when(caller.user()).thenReturn(user);
        McpToolService service = new McpToolService(
            memories, new QueryEmbedder(ApplicationSettings.of(MemoryEmbeddingProperties.class), null), artifacts, delegations, mock(SentTextAttachments.class), mock(DelegationWaiter.class), capabilities,
            mock(ExecutionDeliveryWriter.class), mock(ExecutionOutputs.class), mock(ExecutionContextSourceWriter.class),
            mock(AgentRepository.class), mock(AgentConnectorBindings.class), mock(McpFollowUpTools.class),
            mock(McpToolCatalog.class), mock(KnowledgeDocuments.class, invocation -> ""), Clock.systemUTC(), new ServiceTimeProperties("Asia/Seoul"), mock(ExecutionProgress.class));

        String text = resultText(service.listAgents(caller));

        assertThat(text).isEqualTo(
            "[{\"code\":\"shop\",\"name\":\"쇼핑 담당\",\"description\":\"쇼핑을 맡아요\","
                + "\"connectors\":[\"네이버 쇼핑\"],\"skills\":[\"장보기\"]},"
                + "{\"code\":\"plain\",\"name\":\"비서\"}]");
    }


    @Test
    @DisplayName("agent list 는 플러그인이 없어진 에이전트를 빼고, 플러그인이 있는 에이전트는 떨어진 연결, 준비하는 중인 연결과 함께 싣는다")
    void agentListLeavesOutAgentsWhoseConnectorsWereRemoved() {
        AgentDelegationService delegations = mock(AgentDelegationService.class);
        AgentCapabilitiesReader capabilities = mock(AgentCapabilitiesReader.class);
        Agent shopper = listedAgent(1L, "shop", "쇼핑 담당", null);
        Agent train = listedAgent(2L, "train", "기차 담당", null);
        when(delegations.list(user)).thenReturn(List.of(shopper, train));
        when(capabilities.read(List.of(shopper, train))).thenReturn(Map.of(
            1L, new AgentCapabilities(List.of("네이버 쇼핑"), List.of(), false, List.of("예시 메모"),
                List.of(new AgentCapabilities.Preparing("예시 일정", 3), new AgentCapabilities.Preparing("예시 지도", null))),
            2L, new AgentCapabilities(List.of(), List.of(), true, List.of())));
        McpCaller caller = mock(McpCaller.class);
        when(caller.user()).thenReturn(user);
        McpToolService service = new McpToolService(
            memories, new QueryEmbedder(ApplicationSettings.of(MemoryEmbeddingProperties.class), null), artifacts, delegations, mock(SentTextAttachments.class), mock(DelegationWaiter.class), capabilities,
            mock(ExecutionDeliveryWriter.class), mock(ExecutionOutputs.class), mock(ExecutionContextSourceWriter.class),
            mock(AgentRepository.class), mock(AgentConnectorBindings.class), mock(McpFollowUpTools.class),
            mock(McpToolCatalog.class), mock(KnowledgeDocuments.class, invocation -> ""), Clock.systemUTC(), new ServiceTimeProperties("Asia/Seoul"), mock(ExecutionProgress.class));

        String text = resultText(service.listAgents(caller));

        assertThat(text).isEqualTo("[{\"code\":\"shop\",\"name\":\"쇼핑 담당\",\"connectors\":[\"네이버 쇼핑\"],\"detached_connectors\":[\"예시 메모\"],"
            + "\"preparing_connectors\":[{\"name\":\"예시 일정\",\"ready_in_minutes\":3},{\"name\":\"예시 지도\"}]}]");
    }


    private static Agent listedAgent(Long id, String code, String name, String description) {
        Agent agent = mock(Agent.class);
        when(agent.id()).thenReturn(id);
        when(agent.code()).thenReturn(code);
        when(agent.name()).thenReturn(name);
        when(agent.description()).thenReturn(description);
        return agent;
    }


    @SuppressWarnings("unchecked")
    private static String resultText(Map<String, Object> result) {
        List<Map<String, Object>> content = (List<Map<String, Object>>)result.get("content");
        return (String)content.getFirst().get("text");
    }


    private McpToolService toolsWith(QueryEmbedder embedder) {
        return new McpToolService(
            memories,
            embedder,
            artifacts,
            mock(AgentDelegationService.class),
            mock(SentTextAttachments.class),
            mock(DelegationWaiter.class),
            mock(AgentCapabilitiesReader.class),
            mock(ExecutionDeliveryWriter.class),
            mock(ExecutionOutputs.class),
            mock(ExecutionContextSourceWriter.class),
            mock(AgentRepository.class),
            mock(AgentConnectorBindings.class),
            mock(McpFollowUpTools.class),
            mock(McpToolCatalog.class),
            mock(KnowledgeDocuments.class, invocation -> ""),
            Clock.systemUTC(), new ServiceTimeProperties("Asia/Seoul"), mock(ExecutionProgress.class));
    }


    @Test
    @DisplayName("정해 둔 API 오류 문구와 코드만 남긴다")
    void keepsOnlyFixedApiErrorTextAndCode() {
        when(artifacts.write(any(), any()))
            .thenThrow(new ApiException(
                ErrorCode.INTERNAL_ERROR,
                "artifact source download timed out",
                new IllegalStateException("private=value")));

        assertThat(tools.writeArtifact(caller, request).get("isError")).isEqualTo(true);

        assertThat(logs.list).hasSize(1);
        ILoggingEvent event = logs.list.getFirst();
        assertThat(event.getFormattedMessage())
            .contains(
                "userId=7",
                "executionId=42",
                "exceptionClass=ApiException",
                "errorCode=INTERNAL_ERROR",
                "reason=artifact source download timed out")
            .doesNotContain("private=value", "image.png");
        assertThat(event.getThrowableProxy()).isNull();
    }


    @Test
    @DisplayName("알 수 없는 API 문구와 RuntimeException 문구는 로그에 남기지 않는다")
    void doesNotLogUnknownApiTextAndRuntimeExceptionText() {
        when(artifacts.write(any(), any()))
            .thenThrow(new ApiException(ErrorCode.INTERNAL_ERROR, "private=value"))
            .thenThrow(new IllegalStateException("private=value"));

        assertThat(tools.writeArtifact(caller, request).get("isError")).isEqualTo(true);
        assertThat(tools.writeArtifact(caller, request).get("isError")).isEqualTo(true);

        assertThat(logs.list).hasSize(2);
        assertThat(logs.list.get(0).getFormattedMessage())
            .contains("exceptionClass=ApiException", "errorCode=INTERNAL_ERROR", "reason=artifact write failed")
            .doesNotContain("private=value");
        assertThat(logs.list.get(1).getFormattedMessage())
            .contains(
                "exceptionClass=IllegalStateException",
                "errorCode=INTERNAL_ERROR",
                "reason=unexpected artifact write failure")
            .doesNotContain("private=value");
        assertThat(logs.list).allMatch(event -> event.getThrowableProxy() == null);
    }


    @Test
    @DisplayName("Memory 를 읽으면 부모 실행의 사용자로 읽고 실행 번호를 로그에 남긴다")
    void memoryReadUsesParentRunUserAndLogsRunId() {
        Memory memory = mock(Memory.class);
        when(memories.contentOf(memory)).thenReturn("본문");
        when(memory.kinds()).thenReturn(MemoryKinds.NONE);
        when(memories.bodyFor(eq(user), any(), eq(5L))).thenReturn(memory);

        assertThat(tools.readMemory(caller, 5L).get("isError")).isEqualTo(false);

        assertThat(logs.list)
            .singleElement()
            .extracting(ILoggingEvent::getFormattedMessage)
            .isEqualTo("memory read userId=7 memoryId=5 executionId=42");
    }


    @Test
    @DisplayName("호출 맥락 오류는 이유를 가리지 않는 한 가지 결과다")
    void callContextErrorIsOneResultRegardlessOfReason() {
        assertThat(tools.invalidContext())
            .isEqualTo(Map.of(
                "content",
                List.of(Map.of("type", "text", "text", "호출 맥락을 확인할 수 없습니다. 새 대화에서 다시 시도해 주세요.\n사용자에게 바로 알린다.")),
                "isError",
                true));
    }


    private static Logger logger() {
        return (Logger)LoggerFactory.getLogger(McpToolService.class);
    }
}
