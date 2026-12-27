package com.bifos.assistant.mcp.tool.account.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.bankaccount.application.service.BankAccounts;
import com.bifos.assistant.chat.turn.application.TurnQuestions;
import com.bifos.assistant.mcp.application.McpApprovalResumeTool;
import com.bifos.assistant.mcp.application.McpCallerResolver;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import com.bifos.assistant.mcp.presentation.McpAskCalls;
import com.bifos.assistant.mcp.presentation.McpBrowserTabCalls;
import com.bifos.assistant.mcp.presentation.McpController;
import com.bifos.assistant.mcp.presentation.McpPaymentCalls;
import com.bifos.assistant.mcp.presentation.McpTaskCalls;
import com.bifos.assistant.mcp.registry.application.McpToolRegistry;
import com.bifos.assistant.mcp.tool.account.application.port.AccountCards;
import com.bifos.assistant.mcp.tool.account.application.support.AccountTurns;
import com.bifos.assistant.mcp.tool.knowledge.application.LinkedRecordWrites;
import com.bifos.assistant.mcp.toollist.application.McpToolListSessions;
import com.bifos.assistant.orchestration.subtask.application.WorkMembership;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.info.BuildProperties;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 카드의 화면이 들어올 때까지 계좌 도구를 비서에게 주지 않는다(docs/features/memory/account-numbers/design.md 의 「PR 나눔」). */
class McpAccountToolsOffTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final BankAccounts accounts = mock(BankAccounts.class);
    private final TurnQuestions questions = mock(TurnQuestions.class);
    private final AccountTurns turns = new AccountTurns(questions);
    private final AccountCards cards = mock(AccountCards.class);
    private final McpToolRegistry registry = TestToolCatalogs.registry(new McpAccountListTool(accounts), new McpAccountSaveTool(accounts, cards, turns),
        new McpAccountCardTool(accounts, cards, turns));


    @ParameterizedTest
    @EnumSource(value = McpToolName.class, names = {"ACCOUNT_LIST", "ACCOUNT_SAVE", "ACCOUNT_CARD"})
    @DisplayName("켜지 않은 계좌 도구는 목록에 없고, 이름을 알고 불러도 없는 도구로 답하며 저장소에 닿지 않는다")
    void neitherListsNorCalls(McpToolName tool) {
        McpToolService tools = mock(McpToolService.class, CALLS_REAL_METHODS);
        TestToolCatalogs.answerRules(tools);
        McpCallerResolver callers = mock(McpCallerResolver.class);
        when(callers.resolve(any(), any(), any())).thenThrow(new AssertionError("요청자를 정하기 전에 거절해야 한다"));
        var controller = new McpController(tools, mock(WorkMembership.class), callers, mock(McpApprovalResumeTool.class),
            mock(McpTaskCalls.class), mock(LinkedRecordWrites.class), mock(McpBrowserTabCalls.class), mock(McpAskCalls.class), mock(McpPaymentCalls.class), registry,
            mock(ProactiveCheckGuard.class), mock(PurchaseCandidates.class), mock(PurchaseRequests.class), mock(BuildProperties.class), mock(McpToolListSessions.class), json);
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", tool.wire()).putObject("arguments");

        JsonNode answer = json.valueToTree(controller.handle(null, null, new McpPrincipal(1L, "profile", "hash"), request).getBody());

        assertThat(registry.definitions()).extracting(definition -> definition.name()).isNotEmpty().doesNotContain(tool);
        assertThat(registry.find(tool)).isEmpty();
        assertThat(answer.toString()).contains("Method not found");
        verifyNoInteractions(accounts, cards, questions);
    }
}
