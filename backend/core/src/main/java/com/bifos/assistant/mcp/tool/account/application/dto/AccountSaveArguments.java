package com.bifos.assistant.mcp.tool.account.application.dto;

import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountInput;
import com.bifos.assistant.browser.bankaccount.domain.type.AccountOwner;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * {@code account_save} 의 인자다. 번호 전체를 받는 칸은 없다. 이름표에 번호를 적었는지는 저장이 본다.
 *
 * @param accountId 고칠 계좌. 새 계좌면 null. 이것만 주면 그 계좌의 새 번호를 넣는 카드를 띄운다
 * @param numberTail 사용자가 이번 메시지에 적은 번호의 뒤 네 자리. 번호를 적지 않았으면 null
 * @param holder 예금주. 빈 글이면 비우고, 길이는 저장이 본다. 주지 않았으면 null
 * @param asked 저장하거나 고쳐 달라고 했으면 참. 거짓이면 저장하지 않고, 부탁한 일이 끝난 뒤 저장할지 묻는 카드를 보인다
 */
public record AccountSaveArguments(
    @ToolField(name = "account_id", value = "고칠 계좌. account_list 가 준 값이다", maxLength = 8) @Nullable String accountId,
    @ToolField(name = "number_tail", value = "사용자가 이번 메시지에 적은 번호의 뒤 네 자리", pattern = "[0-9]{4}") @Nullable String numberTail,
    @ToolField(value = "SELF 는 이 사람, FAMILY 는 가족, OTHER 는 자주 보내는 곳", ignoreCase = true) @Nullable AccountOwner owner,
    @ToolField(value = "예금주. 빈 글이면 비운다", maxLength = BankAccountInput.MAX_LABEL, asGiven = true) @Nullable String holder,
    @ToolField(value = "은행", maxLength = BankAccountInput.MAX_LABEL) @Nullable String bank,
    @ToolField(value = "계좌마다 다른 별명", maxLength = BankAccountInput.MAX_LABEL) @Nullable String nickname,
    @ToolField("사용자가 저장하거나 고쳐 달라고 했으면 true, 번호를 말하기만 했으면 false") boolean asked) {

    public AccountSaveArguments {
        if (!asked && accountId != null) {
            throw new McpArgumentsRejected(ToolFailureText.alternative("저장한 계좌는 사용자가 고쳐 달라고 했을 때만 고친다.",
                "말만 한 번호면 account_id 를 빼고 부른다"), "edit_not_asked");
        }
        boolean needsNumber = accountId == null && numberTail != null;
        if (needsNumber && Stream.of(numberTail, owner, bank, nickname).anyMatch(value -> value == null)) {
            String next = asked
                ? "번호의 범위가 분명하면 아는 칸을 채워 다시 부른다. 범위가 모호하거나 이름표를 모르면 number_tail 을 빼고 아는 칸만 넣어 번호 입력 카드를 띄운다."
                : "문맥으로 빠진 칸을 채워 다시 부른다. 모르는 칸이 있으면 사용자에게 묻지 말고, 저장 이야기를 꺼내지 않고 부탁한 일을 한다";
            throw new McpArgumentsRejected(ToolFailureText.alternative("번호를 적은 새 계좌에는 number_tail, owner, bank, nickname 이 모두 있어야 한다.",
                next), "new_account_fields_missing");
        }
        if (accountId != null && numberTail != null && Stream.of(owner, holder, bank, nickname).anyMatch(value -> value != null)) {
            throw new McpArgumentsRejected(ToolFailureText.alternative("저장한 계좌의 번호와 이름표를 한 번에 고치지 못한다.",
                "number_tail 과 이름표를 나눠 두 번 부른다"), "change_one_thing");
        }
    }


    /** 이름표를 하나라도 주었는가. */
    public boolean labeled() {
        return Stream.of(owner, holder, bank, nickname).anyMatch(value -> value != null);
    }


    /** 이름표를 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "AccountSaveArguments[값 숨김]";
    }
}
