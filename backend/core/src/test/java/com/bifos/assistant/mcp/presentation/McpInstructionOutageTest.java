package com.bifos.assistant.mcp.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.mcp.application.McpApprovalResumeTool;
import com.bifos.assistant.mcp.application.McpCallerResolver;
import com.bifos.assistant.mcp.application.McpToolCatalog;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import com.bifos.assistant.mcp.registry.application.McpToolRegistry;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.file.application.McpFileSpacePut;
import com.bifos.assistant.mcp.tool.knowledge.application.LinkedRecordWrites;
import com.bifos.assistant.mcp.toollist.application.McpToolListSessions;
import com.bifos.assistant.mcp.toollist.config.McpToolListProperties;
import com.bifos.assistant.orchestration.subtask.application.WorkMembership;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 도구 설명을 DB 에서 읽지 못해도 도구의 결과와 실패 안내가 비서에게 닿는지 본다. 답이 사라지면 비서가 이미 한 일을 다시 한다. */
class McpInstructionOutageTest {

    private static final String OUTAGE_DETAIL = "DB 를 읽지 못한다";

    private final JsonMapper json = JsonMapper.builder().build();
    private final McpFileSpacePut filePut = mock(McpFileSpacePut.class);
    private boolean down;
    private McpController controller;
    private String session;


    @BeforeEach
    void setUp() {
        InstructionSet stored = InstructionTestSupport.sets().current();
        InstructionSets sets = mock(InstructionSets.class);
        when(sets.current()).thenAnswer(call -> {
            if (down) {
                throw new DataAccessResourceFailureException(OUTAGE_DETAIL);
            }
            return stored;
        });
        McpToolRegistry registry = TestToolCatalogs.registryReading(sets, filePut);
        McpToolCatalog catalog = TestToolCatalogs.catalog(registry);
        McpToolService tools = mock(McpToolService.class, CALLS_REAL_METHODS);
        doAnswer(call -> catalog.rulesOf(call.getArgument(0))).when(tools).rulesOf(any());
        doAnswer(call -> catalog.tools()).when(tools).tools();
        McpToolListSessions sessions = new McpToolListSessions(catalog, Clock.systemUTC(), new McpToolListProperties(Duration.ofMinutes(1), 10));
        session = sessions.open();
        McpCallerResolver callers = mock(McpCallerResolver.class);
        when(callers.resolve(any(), any(), any())).thenReturn(new McpCaller(
            new CurrentUser(7L, "owner@example.com", "주인", 1L, UserRole.MEMBER), mock(AgentExecution.class), new McpCallContext("root", "root", "call_1")));
        controller = new McpController(tools, mock(WorkMembership.class), callers, mock(McpApprovalResumeTool.class), mock(LinkedRecordWrites.class),
            mock(McpBrowserTabCalls.class), mock(McpPaymentCalls.class), registry, mock(ProactiveCheckGuard.class), mock(PurchaseCandidates.class),
            mock(PurchaseRequests.class), TestToolCatalogs.server(), sessions, json);
    }


    @Test
    @DisplayName("지시문을 읽지 못하면 도구 목록은 HTTP 200 과 MCP 내부 오류로 답하고 로그에는 예외 종류만 남긴다")
    void listReturnsInternalErrorDuringOutage() {
        down = true;
        Logger root = (Logger)LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        var logs = new ListAppender<ILoggingEvent>();
        logs.start();
        root.addAppender(logs);
        ResponseEntity<?> response;
        try {
            response = controller.handle(null, session, new McpPrincipal(1L, "profile", "hash"), "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}");
        } finally {
            root.detachAppender(logs);
            logs.stop();
        }

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = json.valueToTree(response.getBody());
        assertThat(body).isEqualTo(json.readTree("{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":-32603,\"message\":\"Internal error\"}}"));
        assertThat(logs.list).filteredOn(event -> event.getLevel() == Level.WARN).singleElement()
            .satisfies(event -> assertThat(event.getFormattedMessage()).contains("DataAccessResourceFailureException"));
        assertThat(logs.list).allSatisfy(event -> {
            assertThat(event.getFormattedMessage()).doesNotContain(OUTAGE_DETAIL);
            assertThat(event.getThrowableProxy()).isNull();
        });
    }


    @Test
    @DisplayName("지시문을 읽지 못하는 동안 저장 도구가 실패해도 저장됐는지 확인되지 않았다는 안내를 준다")
    void failureGuideSurvivesOutage() {
        down = true;

        JsonNode body = json.readTree(text(json.valueToTree(call("memory_remember", "{\"title\":\"제목\",\"content\":\"본문\"}"))));

        assertThat(body.path("saved").asString()).isEqualTo("unknown");
        assertThat(body.path("reason").asString()).isEqualTo("server_error");
    }


    @Test
    @DisplayName("도구가 성공한 뒤 지시문을 읽지 못하면 알림만 건너뛰고 결과를 그대로 주며, 다시 읽히면 다음 요청에 알린다")
    void successSurvivesOutageAfterCall() {
        when(filePut.call(any(), any())).thenAnswer(call -> {
            down = true;
            return McpToolResult.text("넣었다");
        }).thenReturn(McpToolResult.text("또 넣었다"));

        assertThat(text(json.valueToTree(call("file_space_put", "{\"path\":\"a.md\",\"title\":\"제목\"}")))).isEqualTo("넣었다");

        down = false;
        assertThat((String)call("file_space_put", "{\"path\":\"b.md\",\"title\":\"제목\"}")).contains("notifications/tools/list_changed", "또 넣었다");
    }


    private static String text(JsonNode answer) {
        return answer.at("/result/content/0/text").asString();
    }


    private Object call(String name, String arguments) {
        return controller.handle(null, session, new McpPrincipal(1L, "profile", "hash"),
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"" + name + "\",\"arguments\":" + arguments + "}}").getBody();
    }
}
