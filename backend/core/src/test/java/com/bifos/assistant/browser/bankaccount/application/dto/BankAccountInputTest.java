package com.bifos.assistant.browser.bankaccount.application.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.bankaccount.domain.type.AccountOwner;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 계좌 본문을 읽는 규칙이다. 이름과 번호는 모두 지어낸 것이다. */
class BankAccountInputTest {

    private static BankAccountInput read(String json) {
        return BankAccountInput.read(json.getBytes(StandardCharsets.UTF_8));
    }


    private static BankAccountInput number(String number) {
        return read("{\"number\":\"" + number + "\"}");
    }


    @ParameterizedTest
    @ValueSource(strings = {"1234567", "12345678901234", "110-000-004821", "110 000 004821"})
    @DisplayName("번호는 붙임표와 빈칸을 뺀 숫자 7자리부터 14자리까지 받는다")
    void acceptsAccountNumbers(String given) {
        assertThat(new String(number(given).number(), StandardCharsets.US_ASCII)).isEqualTo(given.replaceAll("[- ]", ""));
    }


    @ParameterizedTest
    @ValueSource(strings = {"", "123456", "123456789012345", "1234567890123456", "110000a04821", "１１００００００４８２１", "110.000.004821"})
    @DisplayName("자릿수가 벗어나거나 다른 글자가 섞인 번호는 거절하고, 오류 글에 받은 번호를 넣지 않는다")
    void rejectsOtherNumbers(String given) {
        assertThatThrownBy(() -> number(given)).isInstanceOfSatisfying(ApiException.class, ex -> {
            assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
            assertThat(ex.getCause()).isNull();
            assertThat(given.isEmpty() || !ex.getMessage().contains(given)).isTrue();
        });
    }


    @Test
    @DisplayName("이름표는 앞뒤 빈칸을 빼고 20자까지 받으며, 예금주만 비울 수 있다")
    void readsLabels() {
        BankAccountInput input = read("{\"owner\":\"FAMILY\",\"holder\":\" \",\"bank\":\" 가짜은행 \",\"nickname\":\"" + "가".repeat(20) + "\"}");

        assertThat(input.owner()).isEqualTo(AccountOwner.FAMILY);
        assertThat(input.holder()).isEmpty();
        assertThat(input.bank()).isEqualTo("가짜은행");
        assertThat(input.nickname()).hasSize(20);
        assertThat(input.number()).isNull();
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "{\"bank\":\"\"}", "{\"nickname\":\"  \"}", "{\"holder\":\"가나다라마바사아자차카타파하가나다라마바사\"}", "{\"bank\":\"가짜\\u0007은행\"}",
        "{\"owner\":\"ME\"}", "{\"number\":1100000048}", "{\"number\":null}", "{\"id\":\"a1\"}", "{\"bank\":\"가\",\"bank\":\"나\"}", "[]",
        "{\"bank\":\"가\"} {}", "{\"bank\":"})
    @DisplayName("빈 이름표, 21자, 제어 문자, 모르는 칸과 주인 구분, 글이 아닌 값, 깨진 JSON 은 거절한다")
    void rejectsMalformedBodies(String json) {
        assertThatThrownBy(() -> read(json)).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }


    @Test
    @DisplayName("글로 바꿔도 값이 나오지 않는다")
    void hidesValuesInText() {
        BankAccountInput input = read("{\"owner\":\"SELF\",\"bank\":\"가짜은행\",\"nickname\":\"생활비\",\"number\":\"110000004821\"}");

        assertThat(input.toString()).doesNotContain("110000004821", "4821", "생활비", "가짜은행");
    }
}
