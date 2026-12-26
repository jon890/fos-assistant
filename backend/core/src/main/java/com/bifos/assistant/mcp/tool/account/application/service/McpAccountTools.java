package com.bifos.assistant.mcp.tool.account.application.service;

import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountInput;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountView;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountsView;
import com.bifos.assistant.browser.bankaccount.application.dto.RememberedAccount;
import com.bifos.assistant.browser.bankaccount.application.service.BankAccounts;
import com.bifos.assistant.browser.bankaccount.domain.TypedAccountNumber;
import com.bifos.assistant.chat.turn.application.TurnQuestions;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpTool;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountItem;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountListReply;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountSaveArguments;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountSaveReply;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountSaveStatus;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 저장한 계좌를 읽고 저장하는 MCP 도구 {@code account_list}, {@code account_save} 다. 규칙은 docs/features/memory/account-numbers/design.md 의
 * 「비서 도구」 가 갖는다.
 *
 * <p>번호는 인자로 받지 않고 결과로 주지 않는다. 저장은 사람이 보낸 turn 의 루트 실행만 받고, 번호는 서버가 그 turn 에서 사용자가 직접 쓴 글에서만 꺼낸다. 카드의 화면이 들어올 때까지
 * {@link McpToolRule#OFF} 로 비서에게 주지 않는다.
 */
@Slf4j
@McpToolBean
@RequiredArgsConstructor
public class McpAccountTools {
    private static final String LAST4_ONLY = "답에는 별명과 뒤 네 자리만 적고 번호 전체를 옮겨 적지 않는다.";
    private static final String NOT_READABLE = "지금은 저장한 계좌를 열지 못했다.";

    private final BankAccounts accounts;
    private final TurnQuestions questions;


    /** 요청자가 저장한 계좌의 이름표와 뒤 네 자리다. 번호를 풀지 않는다. */
    @McpTool(name = McpToolName.ACCOUNT_LIST, order = 442, lead = "List the user's saved bank accounts by nickname and last four digits.", rules = {
        McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY, McpToolRule.OFF})
    public McpToolResult list(McpCaller caller) {
        BankAccountsView saved = accounts.list(caller.user().id());
        if (!saved.readable()) {
            return failed(AccountSaveStatus.UNAVAILABLE, NOT_READABLE);
        }
        return McpToolResult.external(new AccountListReply(saved.accounts().stream().map(AccountItem::of).toList()), LAST4_ONLY);
    }


    /** 새 계좌를 바로 저장하거나 이름표를 고친다. 하지 못했으면 {@code isError} 이고 저장한 계좌는 그대로다. */
    @McpTool(name = McpToolName.ACCOUNT_SAVE, order = 444, lead = "Save a bank account number the user just typed, or edit its labels.", rules = {
        McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY, McpToolRule.OFF})
    public McpToolResult save(McpCaller caller, AccountSaveArguments given) {
        Optional<String> typed = typedInTurn(caller);
        if (typed.isEmpty()) {
            return failed(AccountSaveStatus.NOT_HUMAN_TURN, "사용자가 직접 쓴 메시지로 시작한 대화에서만 계좌를 저장하거나 고친다. 바꾸지 않았다.");
        }
        try {
            return given.accountId() == null ? remember(caller, given, typed.get()) : relabel(caller, given);
        } catch (ApiException ex) {
            return refused(ex);
        }
    }


    private McpToolResult remember(McpCaller caller, AccountSaveArguments given, String typed) {
        Optional<byte[]> number = TypedAccountNumber.find(typed, given.numberTail());
        if (number.isEmpty()) {
            return failed(AccountSaveStatus.NO_NUMBER, "이번 메시지에서 그 뒤 네 자리로 끝나는 계좌번호를 하나로 정하지 못했다. 저장하지 않았다.");
        }
        RememberedAccount remembered = accounts.remember(caller.user().id(), caller.executionId(),
            BankAccountInput.of(given.owner(), given.holder(), given.bank(), given.nickname(), number.get()));
        return remembered.added()
            ? done(AccountSaveStatus.SAVED, remembered.account(), "저장했다고 한 줄로 알린다. ")
            : done(AccountSaveStatus.ALREADY_SAVED, remembered.account(), "같은 번호가 이미 있어 새로 저장하지 않았다. 이름표도 그대로다. ");
    }


    private McpToolResult relabel(McpCaller caller, AccountSaveArguments given) {
        BankAccountView changed = accounts.relabel(caller.user().id(), caller.executionId(), given.accountId(),
            BankAccountInput.of(given.owner(), given.holder(), given.bank(), given.nickname(), null));
        return done(AccountSaveStatus.UPDATED, changed, "이름표를 고쳤다고 한 줄로 알린다. ");
    }


    /** 사람이 보낸 turn 의 루트이면 사용자가 직접 쓴 글이다. 맡긴 실행, 대화 밖 실행, 질문 없는 turn, 단추나 서버가 넣은 글뿐인 turn 은 빈 값이다. */
    private Optional<String> typedInTurn(McpCaller caller) {
        AgentExecution origin = caller.originExecution();
        if (origin.parentExecutionId() != null || origin.conversationId() == null) {
            return Optional.empty();
        }
        return questions.typedByUser(origin.id(), caller.user().id());
    }


    /** 저장이 거절한 까닭이다. 받은 값은 되비추지 않는다. */
    private static McpToolResult refused(ApiException ex) {
        return switch (ex.code()) {
            case SAVED_ACCOUNT_NOT_FOUND -> failed(AccountSaveStatus.NOT_FOUND, "그 account_id 의 계좌가 없다. 바꾸지 않았다.");
            case SAVED_ACCOUNT_LIMIT -> failed(AccountSaveStatus.FULL, "저장할 수 있는 계좌 수가 찼다. 저장하지 않았다.");
            case SAVED_ACCOUNT_NICKNAME_TAKEN -> failed(AccountSaveStatus.NICKNAME_TAKEN, "같은 별명의 계좌가 이미 있다. 저장하지 않았다.");
            case VALIDATION_FAILED -> failed(AccountSaveStatus.LABEL_REJECTED, "예금주, 은행, 별명에 번호로 보이는 숫자나 받을 수 없는 글자가 있거나 너무 길다. 저장하지 않았다.");
            case SAVED_ACCOUNT_UNAVAILABLE, SAVED_ACCOUNT_UNREADABLE, SAVED_ACCOUNT_CONFLICT -> failed(AccountSaveStatus.UNAVAILABLE, NOT_READABLE + " 저장하지 않았다.");
            default -> throw ex;
        };
    }


    private static McpToolResult done(AccountSaveStatus status, BankAccountView account, String guide) {
        return McpToolResult.external(new AccountSaveReply(status, null, AccountItem.of(account)), guide + LAST4_ONLY);
    }


    private static McpToolResult failed(AccountSaveStatus status, String message) {
        ToolFailureText next = switch (status) {
            case NICKNAME_TAKEN -> ToolFailureText.alternative(message, "account_list 로 있는 별명을 보고 다른 별명으로 다시 부른다");
            case NOT_FOUND -> ToolFailureText.alternative(message, "account_list 로 계좌를 다시 찾는다");
            case LABEL_REJECTED -> ToolFailureText.alternative(message, "이름표에서 숫자를 빼고 짧은 글로 다시 부른다");
            default -> ToolFailureText.askUser(message);
        };
        log.info("계좌 도구가 하지 않았다 status={}", status.wire());
        return McpToolResult.failed(new AccountSaveReply(status, message, null), next);
    }
}
