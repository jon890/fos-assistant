package com.bifos.assistant.mcp.tool.account.application.service;

import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountsView;
import com.bifos.assistant.browser.bankaccount.application.service.BankAccounts;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.registry.domain.NoArguments;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountItem;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountListReply;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountSaveReply;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountSaveStatus;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 저장한 계좌의 이름표와 뒤 네 자리를 주는 MCP 도구 {@code account_list} 다. 규칙은 docs/features/memory/account-numbers/design.md 의 「비서 도구」 가 갖는다.
 *
 * <p>번호를 풀지 않는다. 카드의 화면이 들어올 때까지 {@link McpToolRule#OFF} 로 비서에게 주지 않는다.
 */
@Component
@RequiredArgsConstructor
public class McpAccountListTool implements McpTool<NoArguments> {
    /** 두 계좌 도구의 결과에 붙는 안내다. */
    static final String LAST4_ONLY = "답에는 별명과 뒤 네 자리만 적고 번호 전체를 옮겨 적지 않는다.";
    static final String NOT_READABLE = "지금은 저장한 계좌를 열지 못했다.";

    private final BankAccounts accounts;


    @Override
    public McpToolName name() {
        return McpToolName.ACCOUNT_LIST;
    }


    @Override
    public int order() {
        return 442;
    }


    @Override
    public String lead() {
        return "List the user's saved bank accounts by nickname and last four digits.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY, McpToolRule.OFF);
    }


    @Override
    public Class<NoArguments> arguments() {
        return NoArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, NoArguments arguments) {
        BankAccountsView saved = accounts.list(caller.user().id());
        if (!saved.readable()) {
            return McpToolResult.failed(new AccountSaveReply(AccountSaveStatus.UNAVAILABLE, NOT_READABLE, null), ToolFailureText.askUser(NOT_READABLE));
        }
        return McpToolResult.external(new AccountListReply(saved.accounts().stream().map(AccountItem::of).toList()), LAST4_ONLY);
    }
}
