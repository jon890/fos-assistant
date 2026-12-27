package com.bifos.assistant.mcp.tool.account.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;

/** {@code account_card} 의 인자다. */
public record AccountCardArguments(
    @ToolField(name = "account_id", value = "account_list 가 준 계좌", maxLength = 8) String accountId,
    @ToolField(value = "SHOW 는 번호를 다시 보이는 카드, DELETE 는 지울지 확인하는 카드", ignoreCase = true) AccountCardAction action) {
}
