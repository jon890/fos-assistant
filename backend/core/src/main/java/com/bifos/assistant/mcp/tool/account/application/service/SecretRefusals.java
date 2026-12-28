package com.bifos.assistant.mcp.tool.account.application.service;

import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.account.application.support.AccountTurns;
import com.bifos.assistant.memory.domain.MemorySecrets;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 비밀값이 든 기억 쓰기를 거절하는 글을 고른다. 계좌번호 때문이면 {@code account_save} 를 알린다. 그 도구가 받지 않는 실행에는 없는 길을 알리지 않는다
 * (docs/features/memory/account-numbers/design.md 의 「기억과의 경계」).
 */
@Component
@RequiredArgsConstructor
public class SecretRefusals {
    static final String ACCOUNT = "status=secret_refused. 계좌번호는 기억이 아니라 저장한 계좌에 둔다. 저장하지 않았다. "
        + "사용자가 이번 메시지에 그 번호를 직접 적었으면 account_save 를 부른다. 기억하거나 저장해 달라고 했으면 asked 를 true 로, 말하기만 했으면 false 로 준다. "
        + "직접 적지 않은 번호면 저장하지 않고 까닭을 말한다. 계좌번호 말고 남길 사실이 있으면 번호를 빼고 다시 부른다.";

    private final AccountTurns turns;


    /** @param texts 거절된 쓰기의 글. null 은 건너뛴다 */
    public String textFor(McpCaller caller, String... texts) {
        return MemorySecrets.onlyAccount(texts) && turns.typed(caller).isPresent() ? ACCOUNT : McpToolService.SECRET_REFUSED;
    }
}
