package com.bifos.assistant.mcp.tool.account.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * {@code account_save} 와 {@code account_card} 의 결과다.
 *
 * @param message 하지 못한 까닭. 했거나 이미 있으면 null 이다
 * @param account 저장했거나 카드에 보인 계좌. 하지 못했거나 아직 저장하지 않은 계좌면 null 이다
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AccountSaveReply(AccountSaveStatus status, @Nullable String message, @Nullable AccountItem account) {
}
