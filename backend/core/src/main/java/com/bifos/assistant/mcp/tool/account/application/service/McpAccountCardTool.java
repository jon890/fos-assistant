package com.bifos.assistant.mcp.tool.account.application.service;

import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountView;
import com.bifos.assistant.browser.bankaccount.application.service.BankAccounts;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountCardAction;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountCardArguments;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountCardKind;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountSaveStatus;
import com.bifos.assistant.mcp.tool.account.application.port.AccountCards;
import com.bifos.assistant.mcp.tool.account.application.support.AccountTurns;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.error.ApiException;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 저장한 번호를 다시 보이거나 계좌를 지울 카드를 띄우는 MCP 도구 {@code account_card} 다. 규칙은 docs/features/memory/account-numbers/design.md 의 「비서 도구」 와 「카드」 가 갖는다.
 *
 * <p>카드만 띄우고 지우거나 번호를 풀지 않는다. 카드의 화면이 들어올 때까지 {@link McpToolRule#OFF} 로 비서에게 주지 않는다.
 */
@Component
@RequiredArgsConstructor
public class McpAccountCardTool implements McpTool<AccountCardArguments> {
    private final BankAccounts accounts;
    private final AccountCards cards;
    private final AccountTurns turns;


    @Override
    public McpToolName name() {
        return McpToolName.ACCOUNT_CARD;
    }


    @Override
    public int order() {
        return 446;
    }


    @Override
    public String lead() {
        return "Show the user a card to reveal or delete a saved bank account.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY, McpToolRule.OFF);
    }


    @Override
    public Class<AccountCardArguments> arguments() {
        return AccountCardArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, AccountCardArguments given) {
        if (turns.typed(caller).isEmpty()) {
            return McpAccountSaveTool.failed(AccountSaveStatus.NOT_HUMAN_TURN, AccountTurns.NOT_HUMAN_TURN);
        }
        boolean delete = given.action() == AccountCardAction.DELETE;
        try {
            BankAccountView account = accounts.get(caller.user().id(), given.accountId());
            cards.open(caller.originExecution(), delete ? AccountCardKind.DELETE : AccountCardKind.SHOW, account, null);
            return McpAccountSaveTool.done(AccountSaveStatus.CARD_OPENED, account,
                delete ? "아직 지우지 않았다. 카드에서 확인해 달라고 한다. " : "카드의 「번호 보기」 를 눌러 달라고 한다. ");
        } catch (ApiException ex) {
            return McpAccountSaveTool.refused(ex);
        }
    }
}
