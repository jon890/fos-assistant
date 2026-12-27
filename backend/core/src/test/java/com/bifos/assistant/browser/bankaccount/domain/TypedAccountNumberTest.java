package com.bifos.assistant.browser.bankaccount.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 사용자가 쓴 글에서 계좌번호를 꺼내는 규칙이다. 이름과 번호는 모두 지어낸 것이다. */
class TypedAccountNumberTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "110000004821",
        "지수 신한 110-000-004821 기억해 줘",
        "지수 신한 110000004821이야",
        "지수 신한 １１０－０００－００４８２１ 기억해",
        "1. 신한 110-000-004821",
        "계좌는 110-000-004821 이고 휴대폰은 010-0000-1234, 주문 번호는 20261227000099 야",
        "110-000-004821 로 50,000원 환불받아 줘",
        "신한 110-000-004821\n국민 333-000-000973"})
    @DisplayName("뒤 네 자리로 끝나는 덩어리가 하나이고 다른 숫자와 사이에 글자가 있으면 숫자만 꺼낸다")
    void findsNumber(String text) {
        assertThat(TypedAccountNumber.find(text, "4821")).hasValueSatisfying(
            number -> assertThat(new String(number, StandardCharsets.US_ASCII)).isEqualTo("110000004821"));
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "",
        "지수 신한 기억해 줘",
        "1. 110-000-004821",
        "신한 110 000 004821",
        "신한 110.000.004821",
        "신한 110\n000-0004821",
        "신한 110--000-0004821",
        "신한 110–000–0004821",
        "신한 110-000-004821, 50000",
        "신한 ١ 110-000-004821",
        "신한 110-000-004821 국민 333-000-004821",
        "신한 110-000-009999",
        "신한 004821",
        "카드 0000-0000-0000-4821"})
    @DisplayName("없거나, 둘이거나, 나눠 적었거나, 다른 숫자가 붙어 있거나, 자릿수가 벗어나면 짐작하지 않는다")
    void refusesToGuess(String text) {
        assertThat(TypedAccountNumber.find(text, "4821")).isEmpty();
    }
}
