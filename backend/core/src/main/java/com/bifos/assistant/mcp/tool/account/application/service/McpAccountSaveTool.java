package com.bifos.assistant.mcp.tool.account.application.service;

import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountInput;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountView;
import com.bifos.assistant.browser.bankaccount.application.dto.RememberedAccount;
import com.bifos.assistant.browser.bankaccount.application.service.BankAccounts;
import com.bifos.assistant.browser.bankaccount.domain.AccountLabels;
import com.bifos.assistant.browser.bankaccount.domain.BankAccount;
import com.bifos.assistant.browser.bankaccount.domain.TypedAccountNumber;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountCardKind;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountItem;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountSaveArguments;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountSaveReply;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountSaveStatus;
import com.bifos.assistant.mcp.tool.account.application.port.AccountCards;
import com.bifos.assistant.mcp.tool.account.application.support.AccountTurns;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 계좌를 저장하고 이름표를 고치는 MCP 도구 {@code account_save} 다. 규칙은 docs/features/memory/account-numbers/design.md 의 「비서 도구」 가 갖는다.
 *
 * <p>있는 계좌의 번호는 바꾸지 않고 사람이 누를 카드만 띄운다. 번호는 인자로 받지 않고 결과로 주지 않는다. 사람이 보낸 turn 의 루트 실행만 받고, 번호는 서버가 그 turn 에서 사용자가 직접 쓴 글에서만 꺼낸다. 카드의 화면이 들어올 때까지
 * {@link McpToolRule#OFF} 로 비서에게 주지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpAccountSaveTool implements McpTool<AccountSaveArguments> {
    private final BankAccounts accounts;
    private final AccountCards cards;
    private final AccountTurns turns;


    @Override
    public McpToolName name() {
        return McpToolName.ACCOUNT_SAVE;
    }


    @Override
    public int order() {
        return 444;
    }


    @Override
    public String lead() {
        return "Save a bank account the user asked to keep or only mentioned, edit its labels, or open a card for a new number.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY, McpToolRule.OFF);
    }


    @Override
    public Class<AccountSaveArguments> arguments() {
        return AccountSaveArguments.class;
    }


    /** 바로 하거나 사람이 답할 카드를 띄운다. 하지 못했으면 {@code isError} 이고 저장한 계좌는 그대로다. */
    @Override
    public McpToolResult call(McpCaller caller, AccountSaveArguments given) {
        Optional<String> typed = turns.typed(caller);
        if (typed.isEmpty()) {
            return !given.asked() ? notAsked(AccountSaveStatus.NOT_HUMAN_TURN) : failed(AccountSaveStatus.NOT_HUMAN_TURN, AccountTurns.NOT_HUMAN_TURN);
        }
        Optional<byte[]> number = given.numberTail() == null ? Optional.empty() : TypedAccountNumber.find(typed.get(), given.numberTail());
        try {
            if (!given.asked()) {
                return number.map(found -> askLater(caller, given, found))
                    .orElseGet(() -> notAsked(AccountSaveStatus.NO_NUMBER));
            }
            if (given.accountId() != null) {
                return given.labeled() ? relabel(caller, given) : changeNumber(caller, given.accountId(), number);
            }
            return number.map(found -> remember(caller, given, found)).orElseGet(() -> enterNumber(caller, given));
        } catch (ApiException ex) {
            return given.asked() ? refused(ex) : refusedToAsk(ex);
        } finally {
            number.ifPresent(digits -> Arrays.fill(digits, (byte)0));
        }
    }


    private McpToolResult remember(McpCaller caller, AccountSaveArguments given, byte[] number) {
        RememberedAccount remembered = accounts.remember(caller.user().id(), caller.executionId(), input(given, number));
        if (!remembered.added()) {
            return alreadySaved(remembered.account());
        }
        leaveLine(caller, remembered.account());
        return done(AccountSaveStatus.SAVED, remembered.account(), "저장했다고 한 줄로 알린다. ");
    }


    /**
     * 말만 한 번호는 저장하지 않고, 부탁한 일이 끝난 뒤 사람에게 묻는다. 카드를 가장 먼저 본다. 거절은 목록에 적은 뒤 카드를 끝내므로, 그사이에 불러도 새 카드가 생기지 않는다.
     */
    private McpToolResult askLater(McpCaller caller, AccountSaveArguments given, byte[] number) {
        Long userId = caller.user().id();
        if (!cards.asking(caller.originExecution(), number)) {
            Optional<BankAccountView> saved = accounts.findSaved(userId, caller.executionId(), number);
            if (saved.isPresent()) {
                return alreadySaved(saved.get());
            }
            if (accounts.wasDeclined(userId, BankAccount.last4(number))) {
                return done(AccountSaveStatus.DECLINED_BEFORE, null, "전에 저장하지 않기로 한 번호다. 저장 이야기를 꺼내지 말고 부탁한 일을 한다. ");
            }
            BankAccountInput input = input(given, number);
            accounts.requireRoom(userId, input);
            cards.ask(caller.originExecution(), unsaved(input), number);
        }
        return done(AccountSaveStatus.CARD_WAITING, null, "아직 저장하지 않았다. 부탁한 일이 끝나면 저장할지 묻는 카드가 저절로 보인다. 저장할지 따로 묻지 말고 부탁한 일을 한다. ");
    }


    /** 저장을 부탁하지 않은 사용자의 일을 끊지 않게, 비서가 고칠 수 없는 까닭이면 실패로 알리지 않는다. */
    private static McpToolResult refusedToAsk(ApiException ex) {
        return switch (ex.code()) {
            case SAVED_ACCOUNT_LIMIT -> notAsked(AccountSaveStatus.FULL);
            case SAVED_ACCOUNT_UNAVAILABLE, SAVED_ACCOUNT_UNREADABLE, SAVED_ACCOUNT_CONFLICT -> notAsked(AccountSaveStatus.UNAVAILABLE);
            default -> refused(ex);
        };
    }


    private static McpToolResult notAsked(AccountSaveStatus status) {
        return done(status, null, "저장하지 않았고 카드도 없다. 저장 이야기를 꺼내지 말고 부탁한 일을 한다. ");
    }


    private McpToolResult relabel(McpCaller caller, AccountSaveArguments given) {
        BankAccountView changed = accounts.relabel(caller.user().id(), caller.executionId(), given.accountId(), input(given, null));
        leaveLine(caller, changed);
        return done(AccountSaveStatus.UPDATED, changed, "이름표를 고쳤다고 한 줄로 알린다. ");
    }


    /** 번호가 없거나 하나로 정하지 못했으면 짐작하지 않고 사람이 카드에 넣는다. */
    private McpToolResult enterNumber(McpCaller caller, AccountSaveArguments given) {
        BankAccountInput input = input(given, null);
        accounts.requireRoom(caller.user().id(), input);
        cards.open(caller.originExecution(), AccountCardKind.ENTER_NUMBER, unsaved(input), null);
        return done(AccountSaveStatus.CARD_OPENED, null, "아직 저장하지 않았다. 번호를 메시지에 다시 적지 말고 카드에 넣어 달라고 한다. ");
    }


    /** 번호는 여기서 바꾸지 않는다. 사람이 카드를 눌러야 바뀐다. */
    private McpToolResult changeNumber(McpCaller caller, String accountId, Optional<byte[]> number) {
        BankAccountView current = accounts.get(caller.user().id(), accountId);
        number.ifPresent(digits -> AccountLabels.requireNoNumber(digits, current.holder(), current.bank(), current.nickname()));
        cards.open(caller.originExecution(), number.isPresent() ? AccountCardKind.CHANGE_NUMBER : AccountCardKind.ENTER_NUMBER, current, number.orElse(null));
        return done(AccountSaveStatus.CARD_OPENED, current, "번호를 아직 바꾸지 않았다. 카드에서 확인해 달라고 한다. ");
    }


    /** 저장한 줄은 덤이다. 띄우지 못해도 이미 끝난 저장을 실패로 알리지 않는다. */
    private void leaveLine(McpCaller caller, BankAccountView account) {
        try {
            cards.open(caller.originExecution(), AccountCardKind.SAVED, account, null);
        } catch (RuntimeException ex) {
            log.warn("저장한 계좌의 줄을 대화에 남기지 못했다 executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
        }
    }


    private static BankAccountInput input(AccountSaveArguments given, byte @Nullable [] number) {
        return BankAccountInput.of(given.owner(), given.holder(), given.bank(), given.nickname(), number);
    }


    private static BankAccountView unsaved(BankAccountInput input) {
        return new BankAccountView(null, input.owner(), input.holder(), input.bank(), input.nickname(), null);
    }


    private static McpToolResult alreadySaved(BankAccountView account) {
        return done(AccountSaveStatus.ALREADY_SAVED, account, "같은 번호가 이미 있어 새로 저장하지 않았다. 이름표도 그대로다. ");
    }


    /** 저장이 거절한 까닭이다. 받은 값은 되비추지 않는다. */
    static McpToolResult refused(ApiException ex) {
        return switch (ex.code()) {
            case SAVED_ACCOUNT_NOT_FOUND -> failed(AccountSaveStatus.NOT_FOUND, "그 account_id 의 계좌가 없다. 바꾸지 않았다.");
            case SAVED_ACCOUNT_LIMIT -> failed(AccountSaveStatus.FULL, "저장할 수 있는 계좌 수가 찼다. 저장하지 않았다.");
            case SAVED_ACCOUNT_NICKNAME_TAKEN -> failed(AccountSaveStatus.NICKNAME_TAKEN, "같은 별명의 계좌가 이미 있다. 저장하지 않았다.");
            case VALIDATION_FAILED -> failed(AccountSaveStatus.LABEL_REJECTED, "예금주, 은행, 별명에 번호로 보이는 숫자나 받을 수 없는 글자가 있거나 너무 길다. 저장하지 않았다.");
            case SAVED_ACCOUNT_UNAVAILABLE, SAVED_ACCOUNT_UNREADABLE, SAVED_ACCOUNT_CONFLICT -> failed(AccountSaveStatus.UNAVAILABLE, McpAccountListTool.NOT_READABLE + " 저장하지 않았다.");
            default -> throw ex;
        };
    }


    static McpToolResult done(AccountSaveStatus status, @Nullable BankAccountView account, String guide) {
        return McpToolResult.external(new AccountSaveReply(status, null, account == null ? null : AccountItem.of(account)), guide + McpAccountListTool.LAST4_ONLY);
    }


    static McpToolResult failed(AccountSaveStatus status, String message) {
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
