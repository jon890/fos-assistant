package com.bifos.assistant.mcp.tool.account.application.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.bankaccount.domain.type.AccountOwner;
import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.shared.domain.type.McpToolName;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** {@code account_save} 가 받는 인자다. 이름과 번호는 모두 지어낸 것이다. */
class AccountSaveArgumentsTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("인자를 로그에 찍어도 뒤 네 자리와 이름표가 나오지 않는다")
    void hidesValues() {
        assertThat(new AccountSaveArguments(null, "4821", AccountOwner.FAMILY, "가짜이름", "가짜은행", "생활비").toString())
            .doesNotContain("4821", "가짜이름", "가짜은행", "생활비");
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "{\"number_tail\": \"110000004821\", \"owner\": \"SELF\", \"bank\": \"가짜은행\", \"nickname\": \"생활비\"}",
        "{\"number\": \"110000004821\", \"number_tail\": \"4821\", \"owner\": \"SELF\", \"bank\": \"가짜은행\", \"nickname\": \"생활비\"}",
        "{\"owner\": \"SELF\", \"bank\": \"가짜은행\", \"nickname\": \"생활비\"}",
        "{\"number_tail\": \"4821\", \"owner\": \"SELF\", \"bank\": \"가짜은행\"}",
        "{\"account_id\": \"0a1b2c3d\"}",
        "{\"account_id\": \"110000004821\", \"bank\": \"가짜은행\"}",
        "{\"account_id\": \"0a1b2c3d\", \"number_tail\": \"4821\"}"})
    @DisplayName("번호 전체를 주거나, 새 계좌의 칸이 빠졌거나, 있는 계좌의 번호를 바꾸려 하면 값을 되비추지 않고 거절한다")
    void rejectsArguments(String arguments) {
        assertThatThrownBy(() -> TestToolCatalogs.registry().call(McpToolName.ACCOUNT_SAVE, null, JSON.readTree(arguments)))
            .isInstanceOfSatisfying(McpArgumentsRejected.class, ex -> assertThat(ex.guide().text() + ex.getMessage()).doesNotContain("4821", "가짜은행"));
    }
}
