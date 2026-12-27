package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.application.dto.PageRead;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 결제 화면으로 본 규칙의 코드와 합친 화면의 번호, 번호가 밀린 요소를 확인할 근거를 옮기는지 본다. */
class PaymentRuleReadTest {

    @Test
    @DisplayName("결제 화면으로 본 규칙은 정해 둔 코드 모양만 받고, 화면 글이 섞이거나 옛 서비스가 보내지 않았으면 비운다")
    void acceptsOnlyRuleCodes() {
        assertThat(rule(",\"payment_rule\":\"payment_submit:order_signal,choice\"")).isEqualTo("payment_submit:order_signal,choice");
        assertThat(rule(",\"payment_rule\":\"transfer_submit\"")).isEqualTo("transfer_submit");
        assertThat(rule(",\"payment_rule\":\"16,000원 결제하기\"")).isEmpty();
        assertThat(rule("")).isEmpty();
    }


    @Test
    @DisplayName("본인 인증 화면으로 본 규칙도 정해 둔 코드 모양만 받고, 화면 글이 섞였거나 오지 않았으면 비운다")
    void acceptsOnlyAuthenticationRuleCodes() {
        assertThat(read(",\"authentication_rule\":\"heading,one_time_code,keypad\"").authenticationRule()).isEqualTo("heading,one_time_code,keypad");
        assertThat(read(",\"authentication_rule\":\"인증번호 입력\"").authenticationRule()).isEmpty();
        assertThat(read("").authenticationRule()).isEmpty();
    }


    @Test
    @DisplayName("승인한 구매에서 합친 끼워진 화면의 번호를 옮기고, 오지 않았으면 비운다")
    void keepsMergedFrames() {
        assertThat(read(",\"frames\":[12,345]").frames()).containsExactly("12", "345");
        assertThat(read("").frames()).isEmpty();
    }


    @Test
    @DisplayName("다른 화면으로 가는 링크만 목적지를 확인할 근거로 남기고 모델에는 주지 않으며, 앞 버전 이미지가 보낸 둘레 글은 버린다")
    void keepsEvidenceForMovedElements() {
        String page = """
            {"result":{"value":{"url":"https://tickets.example.test/","document":"1","title":"","text":"","elements":[
            {"ref":"e1","kind":"link","label":"상세","href":"https://tickets.example.test/detail"},
            {"ref":"e2","kind":"link","label":"담기","href":"https://tickets.example.test/#none","around":"가 상품"},
            {"ref":"e3","kind":"button","label":"담기","around":""}]}}}""";
        PageRead read = PageReadScript.parse(JsonMapper.builder().build().readTree(page), "tickets.example.test");

        assertThat(read.elements().get(0)).containsEntry(PageRead.DESTINATION, "https://tickets.example.test/detail");
        assertThat(read.elements().subList(1, 3)).allSatisfy(row -> assertThat(row).doesNotContainKeys("around", PageRead.DESTINATION));
        assertThat(read.modelElements()).allSatisfy(row -> assertThat(row).doesNotContainKey(PageRead.DESTINATION));
    }


    private static String rule(String field) {
        return read(field).paymentRule();
    }


    private static PageRead read(String field) {
        String page = "{\"url\":\"https://tickets.example.test/\",\"document\":\"1\",\"title\":\"\",\"text\":\"\",\"elements\":[],\"payment_screen\":true"
            + field + "}";
        var answer = JsonMapper.builder().build().readTree("{\"result\":{\"value\":" + page + "}}");
        return PageReadScript.parse(answer, "tickets.example.test");
    }
}
