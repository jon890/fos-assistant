package com.bifos.assistant.mcp.tool.account.application.dto;

import java.util.List;

/** {@code account_list} 의 결과다. */
public record AccountListReply(List<AccountItem> accounts) {
}
