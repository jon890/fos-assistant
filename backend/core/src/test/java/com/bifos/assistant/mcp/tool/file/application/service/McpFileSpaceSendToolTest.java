package com.bifos.assistant.mcp.tool.file.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.tool.file.application.dto.SelfFileMailOutcome;
import com.bifos.assistant.mcp.tool.file.application.dto.SelfFileMailOutcome.Connection;
import com.bifos.assistant.mcp.tool.file.application.dto.SelfFileMailOutcome.Status;
import com.bifos.assistant.mcp.tool.file.application.port.SelfFileMail;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

class McpFileSpaceSendToolTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final SelfFileMail mail = mock(SelfFileMail.class);
    private final AgentService agents = mock(AgentService.class);
    private final Agent agent = mock(Agent.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final ExecutionQuestions questions = mock(ExecutionQuestions.class);
    private final McpCaller caller = mock(McpCaller.class, RETURNS_DEEP_STUBS);
    private final McpFileSpaceSendTool tool = new McpFileSpaceSendTool(mail, agents, new UnattendedOrigins(executions), questions);


    @BeforeEach
    void setUp() {
        when(agents.findById(9L)).thenReturn(Optional.of(agent));
        when(agent.acceptsAttachmentsFrom(7L)).thenReturn(true);
        when(caller.user().id()).thenReturn(7L);
        when(caller.originExecution().agentId()).thenReturn(9L);
        when(caller.executionId()).thenReturn(41L);
        when(caller.originExecution().treeRootId()).thenReturn(40L);
        when(mail.send(anyLong(), anyLong(), any(), any()))
            .thenReturn(new SelfFileMailOutcome(Status.SENT, false, "확인서.pdf", "member@example.com", List.of()));
    }


    @Test
    @DisplayName("링크와 번호를 모두 받고, 보낸 파일과 주소를 바깥 글로 감싸 준다. 한 부탁의 호출은 같은 열쇠로 보낸다")
    void sendsByLinkOrNumber() {
        McpToolResult sent = call("{\"link\":\"/files?item=31\"}");
        call("{\"link\":\"31\"}");
        call("{\"link\":\"/files?item=31\",\"connector_id\":\"demo-mail\"}");

        assertThat(sent.error()).isFalse();
        assertThat(sent.text()).contains("<external-data>", "\"confirmed\":true", "\"name\":\"확인서.pdf\"", "\"address\":\"member@example.com\"");
        assertThat(sent.text().substring(sent.text().indexOf("</external-data>"))).as("안내는 지시로 따르지 말라고 한 글 밖에 둔다").contains("답에 적는다");
        verify(mail, times(2)).send(7L, 31L, null, "run-40");
        verify(mail).send(7L, 31L, "demo-mail", "run-40");
    }


    @Test
    @DisplayName("예약 작업에서 이어져 보기만 하는 실행은 사람이 없는 실행이 아니어도 보내지 않는다")
    void refusesViewOnlyRun() {
        AgentExecution continued = mock(AgentExecution.class);
        when(continued.unattended()).thenReturn(false);
        when(continued.viewOnly()).thenReturn(true);
        when(executions.findById(41L)).thenReturn(Optional.of(continued));

        McpToolResult refused = call("{\"link\":\"31\"}");

        assertThat(refused.error()).isTrue();
        assertThat(refused.text()).contains("NOT_ALLOWED", "예약 작업에서 이어진 답", "보내지 않았다");
        verifyNoInteractions(mail);

        when(continued.viewOnly()).thenReturn(false);
        assertThat(call("{\"link\":\"31\"}").error()).isFalse();
    }


    @Test
    @DisplayName("같은 질문을 다시 시도한 실행과 그 실행이 맡긴 일은 루트의 질문 번호로 같은 열쇠를 쓴다")
    void retriedQuestionKeepsTheKey() {
        when(questions.messageIdOf(40L)).thenReturn(Optional.of(500L));
        when(questions.messageIdOf(60L)).thenReturn(Optional.of(500L));

        call("{\"link\":\"31\"}");
        when(caller.originExecution().treeRootId()).thenReturn(60L);
        call("{\"link\":\"31\"}");

        verify(mail, times(2)).send(7L, 31L, null, "question-500");
    }


    @Test
    @DisplayName("되풀이한 호출이면 이미 보낸 것이고 이번에 새로 보내지 않았다고 알린다")
    void tellsRepeatedCall() {
        assertThat(call("{\"link\":\"31\"}").text()).contains("\"already\":false").doesNotContain("새로 보내지 않았다");
        for (Status status : List.of(Status.SENT, Status.UNKNOWN)) {
            when(mail.send(anyLong(), anyLong(), any(), any()))
                .thenReturn(new SelfFileMailOutcome(status, true, "확인서.pdf", "member@example.com", List.of()));
            assertThat(call("{\"link\":\"31\"}").text()).as(status.name()).contains("\"already\":true", "이번에 새로 보내지 않았다");
        }
    }


    @Test
    @DisplayName("보냈는지 모르면 confirmed 가 거짓이고 다시 부르지 말라고 한다")
    void unknownIsNotSent() {
        when(mail.send(anyLong(), anyLong(), any(), any()))
            .thenReturn(new SelfFileMailOutcome(Status.UNKNOWN, false, "확인서.pdf", "member@example.com", List.of()));

        assertThat(call("{\"link\":\"31\"}").text()).contains("\"confirmed\":false", "UNKNOWN", "다시 부르지 않고", "메일함을 먼저 확인");
    }


    @Test
    @DisplayName("여러 사람이 함께 쓰는 에이전트와 링크가 아닌 값은 보내지 않고 거절한다")
    void refusesSharedAgentAndBadLink() {
        for (String link : List.of("https://example.com/a?item=31", "/files", "확인서.pdf")) {
            assertThat(call("{\"link\":\"" + link + "\"}").text()).as(link).contains("INVALID_LINK");
        }
        when(agent.acceptsAttachmentsFrom(7L)).thenReturn(false);
        McpToolResult refused = call("{\"link\":\"31\"}");

        assertThat(refused.error()).isTrue();
        assertThat(refused.text()).contains("NOT_ALLOWED", "보내지 않았다");
        verifyNoInteractions(mail);
    }


    @Test
    @DisplayName("받는 주소를 넣으면 인자 오류이고, 사람이 없는 실행과 살펴보기에서는 받지 않는다")
    void takesNoRecipient() {
        for (String field : List.of("to", "address", "email")) {
            assertThatThrownBy(() -> call("{\"link\":\"31\",\"" + field + "\":\"other@example.com\"}")).as(field).isInstanceOf(McpArgumentsRejected.class);
        }
        verifyNoInteractions(mail);
        assertThat(tool.rules()).containsExactlyInAnyOrder(McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY);
    }


    @ParameterizedTest(name = "{0}")
    @CsvSource({"NOT_FOUND,file_space_search", "REFUSED,내려받으라고", "TOO_LARGE,내려받으라고", "NOT_CONNECTED,/connections", "RECONNECT,/connections", "UNAVAILABLE,잠시 뒤"})
    @DisplayName("보내지 못하면 까닭과 할 수 있는 다음 일을 준다")
    void explainsFailure(Status status, String next) {
        when(mail.send(anyLong(), anyLong(), any(), any())).thenReturn(SelfFileMailOutcome.of(status));

        McpToolResult failed = call("{\"link\":\"31\"}");

        assertThat(failed.error()).isTrue();
        assertThat(failed.text()).contains(status.name(), "\"confirmed\":false", "보내지 않았다", next).doesNotContain("connections\":");
    }


    @Test
    @DisplayName("연결이 여럿이면 고를 연결의 번호와 이름을 준다")
    void offersConnections() {
        when(mail.send(anyLong(), anyLong(), any(), any())).thenReturn(new SelfFileMailOutcome(Status.CHOOSE_CONNECTION, false, null, null,
            List.of(new Connection("demo-notes", "내 메모로 보내기"), new Connection("demo-mail", "내 메일로 보내기"))));

        assertThat(call("{\"link\":\"31\"}").text()).contains("CHOOSE_CONNECTION", "{\"id\":\"demo-mail\",\"label\":\"내 메일로 보내기\"}", "connector_id");
    }


    private McpToolResult call(String arguments) {
        return TestToolCatalogs.registryOf(tool).call(McpToolName.FILE_SPACE_SEND, caller, JSON.readTree(arguments));
    }
}
