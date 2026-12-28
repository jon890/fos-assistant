package com.bifos.assistant.mcp.tool.account.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountView;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountsView;
import com.bifos.assistant.browser.bankaccount.application.service.BankAccounts;
import com.bifos.assistant.browser.bankaccount.domain.type.AccountOwner;
import com.bifos.assistant.chat.turn.application.TurnQuestions;
import com.bifos.assistant.mcp.application.McpApprovalResumeTool;
import com.bifos.assistant.mcp.application.McpCallerResolver;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import com.bifos.assistant.mcp.presentation.McpBrowserTabCalls;
import com.bifos.assistant.mcp.presentation.McpController;
import com.bifos.assistant.mcp.presentation.McpPaymentCalls;
import com.bifos.assistant.mcp.registry.application.McpToolRegistry;
import com.bifos.assistant.mcp.tool.account.application.port.AccountCards;
import com.bifos.assistant.mcp.tool.account.application.support.AccountTurns;
import com.bifos.assistant.mcp.tool.knowledge.application.LinkedRecordWrites;
import com.bifos.assistant.mcp.toollist.application.McpToolListSessions;
import com.bifos.assistant.orchestration.subtask.application.WorkMembership;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.info.BuildProperties;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 계좌 도구를 어느 실행이 받는지 MCP 요청의 입구에서 본다(docs/features/memory/account-numbers/design.md 의 「비서 도구」). 이름과 번호는 모두 지어낸 것이다.
 */
class McpAccountToolsAccessTest {
    private static final String SAVE = "{\"asked\":true,\"number_tail\":\"4821\",\"owner\":\"SELF\",\"bank\":\"가짜은행\",\"nickname\":\"생활비\"}";
    private static final CurrentUser USER = new CurrentUser(1L, "owner@example.com", "가", 1L, UserRole.MEMBER);

    private final JsonMapper json = JsonMapper.builder().build();
    private final BankAccounts accounts = mock(BankAccounts.class);
    private final TurnQuestions questions = mock(TurnQuestions.class);
    private final AccountTurns turns = new AccountTurns(questions);
    private final AccountCards cards = mock(AccountCards.class);
    private final McpToolRegistry registry = TestToolCatalogs.registry(new McpAccountListTool(accounts), new McpAccountSaveTool(accounts, cards, turns),
        new McpAccountCardTool(accounts, cards, turns));
    private final McpCallerResolver callers = mock(McpCallerResolver.class);
    private final ProactiveCheckGuard checks = mock(ProactiveCheckGuard.class);
    private final AgentExecution origin = mock(AgentExecution.class);
    private McpController controller;


    @BeforeEach
    void setUp() {
        McpToolService tools = mock(McpToolService.class, CALLS_REAL_METHODS);
        TestToolCatalogs.answerRules(tools);
        when(callers.resolve(any(), any(), any())).thenReturn(new McpCaller(USER, origin, mock(McpCallContext.class), false));
        when(checks.checkOf(any())).thenReturn(Optional.empty());
        when(origin.conversationId()).thenReturn(77L);
        controller = new McpController(tools, mock(WorkMembership.class), callers, mock(McpApprovalResumeTool.class),
            mock(LinkedRecordWrites.class), mock(McpBrowserTabCalls.class), mock(McpPaymentCalls.class), registry,
            checks, mock(PurchaseCandidates.class), mock(PurchaseRequests.class), mock(BuildProperties.class), mock(McpToolListSessions.class), json);
    }


    private JsonNode call(McpToolName tool) {
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", tool.wire()).set("arguments", json.readTree(switch (tool) {
            case ACCOUNT_SAVE -> SAVE;
            case ACCOUNT_CARD -> "{\"account_id\":\"a1\",\"action\":\"SHOW\"}";
            default -> "{}";
        }));
        return json.valueToTree(controller.handle(null, null, new McpPrincipal(1L, "profile", "hash"), request).getBody()).path("result");
    }


    @Test
    @DisplayName("계좌 도구 셋이 비서가 받는 도구 목록에 있다")
    void listsTools() {
        assertThat(registry.definitions()).extracting(definition -> definition.name())
            .contains(McpToolName.ACCOUNT_LIST, McpToolName.ACCOUNT_SAVE, McpToolName.ACCOUNT_CARD);
    }


    @ParameterizedTest
    @EnumSource(value = McpToolName.class, names = {"ACCOUNT_LIST", "ACCOUNT_SAVE", "ACCOUNT_CARD"})
    @DisplayName("예약 작업과 그 작업이 맡긴 일은 계좌를 읽지도 저장하지도 못하고 카드도 띄우지 못한다")
    void refusesUnattended(McpToolName tool) {
        when(callers.withoutPerson(any())).thenReturn(true);

        JsonNode answer = call(tool);

        assertThat(answer.path("isError").asBoolean()).isTrue();
        assertThat(answer.toString()).contains("사람이 없는 예약 실행이나 그 실행에서 맡긴 일");
        verifyNoInteractions(accounts, cards, questions);
    }


    @ParameterizedTest
    @EnumSource(value = McpToolName.class, names = {"ACCOUNT_LIST", "ACCOUNT_SAVE", "ACCOUNT_CARD"})
    @DisplayName("아침 브리핑과 먼저 살펴보기는 계좌를 읽지도 저장하지도 못하고 카드도 띄우지 못한다")
    void refusesChecks(McpToolName tool) {
        when(checks.checkOf(origin)).thenReturn(Optional.of(mock(ProactiveCheck.class)));

        assertThat(call(tool).path("isError").asBoolean()).isTrue();
        verifyNoInteractions(accounts, cards, questions);
    }


    @Test
    @DisplayName("사람이 시작하지 않은 일에서 나온 실행이면 도는 중에 사용자의 글이 들어가 문턱을 지나도 계좌 목록을 읽지 못한다")
    void refusesListFromUnattendedWork() {
        when(callers.resolve(any(), any(), any())).thenReturn(new McpCaller(USER, origin, mock(McpCallContext.class), true));

        JsonNode answer = call(McpToolName.ACCOUNT_LIST);

        assertThat(answer.path("isError").asBoolean()).isTrue();
        assertThat(answer.toString()).contains("not_human_turn");
        verifyNoInteractions(accounts);
    }


    @Test
    @DisplayName("대화가 맡긴 하위 작업의 에이전트가 직접 부르면 저장한 계좌의 목록은 읽지만, 저장하거나 카드를 띄우지 못한다")
    void delegatedAgentOnlyLists() {
        when(origin.parentExecutionId()).thenReturn(5L);
        when(accounts.list(USER.id())).thenReturn(new BankAccountsView(true, true, List.of(new BankAccountView("a1", AccountOwner.SELF, "", "가짜은행", "생활비", "4821"))));

        assertThat(call(McpToolName.ACCOUNT_LIST).toString()).contains("생활비", "4821");
        for (McpToolName tool : List.of(McpToolName.ACCOUNT_SAVE, McpToolName.ACCOUNT_CARD)) {
            JsonNode answer = call(tool);
            assertThat(answer.path("isError").asBoolean()).isTrue();
            assertThat(answer.toString()).contains("not_human_turn");
        }
        verifyNoInteractions(cards, questions);
    }
}
