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
 * @param accountId 이름표를 고칠 계좌. 새 계좌면 null
 * @param holder 예금주. 빈 글이면 비우고, 길이는 저장이 본다. 주지 않았으면 null
 * @param numberTail 사용자가 이번 메시지에 적은 번호의 뒤 네 자리. 새 계좌에 꼭 있다
 */
public record AccountSaveArguments(
    @ToolField(name = "account_id", value = "이름표를 고칠 계좌. account_list 가 준 값이다", maxLength = 8) @Nullable String accountId,
    @ToolField(name = "number_tail", value = "사용자가 이번 메시지에 적은 번호의 뒤 네 자리", pattern = "[0-9]{4}") @Nullable String numberTail,
    @ToolField(value = "SELF 는 이 사람, FAMILY 는 가족, OTHER 는 자주 보내는 곳", ignoreCase = true) @Nullable AccountOwner owner,
    @ToolField(value = "예금주. 빈 글이면 비운다", maxLength = BankAccountInput.MAX_LABEL, asGiven = true) @Nullable String holder,
    @ToolField(value = "은행", maxLength = BankAccountInput.MAX_LABEL) @Nullable String bank,
    @ToolField(value = "계좌마다 다른 별명", maxLength = BankAccountInput.MAX_LABEL) @Nullable String nickname) {

    public AccountSaveArguments {
        if (accountId == null && Stream.of(numberTail, owner, bank, nickname).anyMatch(value -> value == null)) {
            throw new McpArgumentsRejected(ToolFailureText.alternative("새 계좌에는 number_tail, owner, bank, nickname 이 모두 있어야 한다.",
                "빠진 칸을 채워 다시 부른다. 모르는 값은 사용자에게 묻는다"), "new_account_fields_missing");
        }
        if (accountId != null && (numberTail != null || Stream.of(owner, holder, bank, nickname).allMatch(value -> value == null))) {
            throw new McpArgumentsRejected(ToolFailureText.alternative("account_id 를 주면 이름표만 고친다. 번호는 바꾸지 못한다.",
                "number_tail 을 빼고 고칠 이름표를 주어 다시 부른다"), "labels_only");
        }
    }


    /** 이름표를 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "AccountSaveArguments[값 숨김]";
    }
}
