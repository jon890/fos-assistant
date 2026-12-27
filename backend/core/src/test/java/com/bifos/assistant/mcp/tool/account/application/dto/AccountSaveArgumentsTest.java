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
        assertThat(new AccountSaveArguments(null, "4821", AccountOwner.FAMILY, "가짜이름", "가짜은행", "생활비", true).toString())
            .doesNotContain("4821", "가짜이름", "가짜은행", "생활비");
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "{\"asked\": true, \"number_tail\": \"110000004821\", \"owner\": \"SELF\", \"bank\": \"가짜은행\", \"nickname\": \"생활비\"}",
        "{\"asked\": true, \"number\": \"110000004821\", \"number_tail\": \"4821\", \"owner\": \"SELF\", \"bank\": \"가짜은행\", \"nickname\": \"생활비\"}",
        "{\"asked\": true, \"number_tail\": \"4821\", \"owner\": \"SELF\", \"bank\": \"가짜은행\"}",
        "{\"asked\": true, \"account_id\": \"110000004821\", \"bank\": \"가짜은행\"}",
        "{\"number_tail\": \"4821\", \"owner\": \"SELF\", \"bank\": \"가짜은행\", \"nickname\": \"생활비\"}",
        "{\"asked\": false, \"account_id\": \"0a1b2c3d\", \"bank\": \"가짜은행\"}",
        "{\"asked\": true, \"account_id\": \"0a1b2c3d\", \"number_tail\": \"4821\", \"bank\": \"가짜은행\"}"})
    @DisplayName("번호 전체를 주거나, 부탁받았는지를 빼거나, 부탁받지 않고 고치려 하거나, 새 계좌의 칸이 빠졌거나, 있는 계좌의 번호와 이름표를 함께 고치려 하면 값을 되비추지 않고 거절한다")
    void rejectsArguments(String arguments) {
        assertThatThrownBy(() -> TestToolCatalogs.registry().call(McpToolName.ACCOUNT_SAVE, null, JSON.readTree(arguments)))
            .isInstanceOfSatisfying(McpArgumentsRejected.class, ex -> assertThat(ex.guide().text() + ex.getMessage()).doesNotContain("4821", "가짜은행"));
    }


    @Test
    @DisplayName("저장을 부탁한 새 계좌의 이름표가 빠졌으면 이름표를 모를 때도 번호 입력 카드를 띄우도록 안내한다")
    void suggestsEntryCardWhenAskedForSaveWithMissingLabels() {
        String arguments = "{\"asked\": true, \"number_tail\": \"4821\", \"bank\": \"가짜은행\"}";
        assertThatThrownBy(() -> TestToolCatalogs.registry().call(McpToolName.ACCOUNT_SAVE, null, JSON.readTree(arguments)))
            .isInstanceOfSatisfying(McpArgumentsRejected.class, ex -> assertThat(ex.guide().text())
                .contains("number_tail 을 빼고", "번호 입력 카드"));
    }


    @Test
    @DisplayName("말만 한 번호의 이름표가 빠졌으면 문맥으로 채우게 하고, 모르면 사용자에게 묻지 않고 부탁한 일을 하도록 안내한다")
    void keepsWorkingWhenNotAskedAndLabelsAreMissing() {
        String arguments = "{\"asked\": false, \"number_tail\": \"4821\", \"bank\": \"가짜은행\"}";
        assertThatThrownBy(() -> TestToolCatalogs.registry().call(McpToolName.ACCOUNT_SAVE, null, JSON.readTree(arguments)))
            .isInstanceOfSatisfying(McpArgumentsRejected.class, ex -> assertThat(ex.guide().text())
                .contains("문맥으로 빠진 칸을 채워", "묻지 말고", "부탁한 일을 한다").doesNotContain("사용자에게 묻는다"));
    }
}
