package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 결제 화면으로 본 규칙의 코드만 옮기는지 본다. */
class PaymentRuleReadTest {

    @Test
    @DisplayName("결제 화면으로 본 규칙은 정해 둔 코드 모양만 받고, 화면 글이 섞이거나 옛 서비스가 보내지 않았으면 비운다")
    void acceptsOnlyRuleCodes() {
        assertThat(rule(",\"payment_rule\":\"payment_submit:order_signal,choice\"")).isEqualTo("payment_submit:order_signal,choice");
        assertThat(rule(",\"payment_rule\":\"transfer_submit\"")).isEqualTo("transfer_submit");
        assertThat(rule(",\"payment_rule\":\"16,000원 결제하기\"")).isEmpty();
        assertThat(rule("")).isEmpty();
    }


    private static String rule(String field) {
        String page = "{\"url\":\"https://tickets.example.test/\",\"document\":\"1\",\"title\":\"\",\"text\":\"\",\"elements\":[],\"payment_screen\":true"
            + field + "}";
        var answer = JsonMapper.builder().build().readTree("{\"result\":{\"value\":" + page + "}}");
        return PageReadScript.parse(answer, "tickets.example.test").paymentRule();
    }
}
