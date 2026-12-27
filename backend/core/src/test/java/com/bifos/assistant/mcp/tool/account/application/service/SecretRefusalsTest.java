package com.bifos.assistant.mcp.tool.account.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.account.application.support.AccountTurns;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 기억 쓰기를 거절하는 글이 그 실행이 부를 수 있는 도구만 가리키는지 본다. 번호는 모두 지어낸 것이다. */
class SecretRefusalsTest {
    private static final String ACCOUNT = "환불 계좌는 가짜은행 110-000-004821";

    private final AccountTurns turns = mock(AccountTurns.class);
    private final SecretRefusals refusals = new SecretRefusals(turns);
    private final McpCaller caller = mock(McpCaller.class);


    @Test
    @DisplayName("사람이 직접 쓴 글에 답하는 실행이 계좌번호를 기억에 남기려 하면 account_save 를 알리고 번호는 되비추지 않는다")
    void pointsToAccountSave() {
        when(turns.typed(any())).thenReturn(Optional.of(ACCOUNT));

        assertThat(refusals.textFor(caller, "환불 계좌", null, ACCOUNT)).startsWith("status=secret_refused.").contains("account_save", "asked").doesNotContain("4821");
    }


    @Test
    @DisplayName("하위 작업과 예약 작업처럼 계좌 도구를 부르지 못하는 실행에는 그 도구를 알리지 않는다")
    void hidesToolFromOtherRuns() {
        when(turns.typed(any())).thenReturn(Optional.empty());

        assertThat(refusals.textFor(caller, ACCOUNT)).isEqualTo(McpToolService.SECRET_REFUSED).doesNotContain("account_save");
    }


    @Test
    @DisplayName("카드 번호나 비밀번호가 있으면 계좌번호가 함께 있어도 지금처럼 거절만 한다")
    void keepsRefusingOtherSecrets() {
        when(turns.typed(any())).thenReturn(Optional.of(ACCOUNT));

        assertThat(refusals.textFor(caller, "카드 4111 1111 1111 1111")).isEqualTo(McpToolService.SECRET_REFUSED);
        assertThat(refusals.textFor(caller, ACCOUNT, "비밀번호는 abcd1234")).isEqualTo(McpToolService.SECRET_REFUSED);
    }
}
