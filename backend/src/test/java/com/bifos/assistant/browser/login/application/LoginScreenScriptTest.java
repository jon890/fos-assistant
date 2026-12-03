package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.login.domain.ApprovalScreen;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 승인 읽기 식의 답을 서버가 정한 칸과 길이로만 옮기고, 그 결과로 승인 화면을 판정하는 길을 본다(docs/features/browser/in-chat-login/design.md 의
 * 「PR6 승인 화면 읽기」, 스펙 DECISION62). 답은 {@code Runtime.evaluate} 의 모양이다.
 */
@DisplayName("승인 읽기 식의 답")
class LoginScreenScriptTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    private static JsonNode answer(String value) {
        return JSON.readTree("{\"result\":{\"type\":\"object\",\"value\":" + value + "}}");
    }


    @Test
    @DisplayName("로그인 뒤 같은 주소에 머무는 화면은 안내가 있어도 글쓰기 칸과 많은 단추 때문에 승인 화면이 아니다")
    void largeScreenIsNotApproval() {
        ApprovalScreen screen = LoginScreenScript.parse(answer("""
            {"top":true,"timeOrigin":1.5,"guide":["앱에서 알림을 확인하세요"],"remaining":null,"expired":false,
             "buttons":[{"n":3,"label":"게시","resend":false}],"clickables":41,"writing":true,"textInput":true}"""));

        assertThat(screen.writing()).isTrue();
        assertThat(screen.textInput()).isTrue();
        assertThat(screen.clickables()).isEqualTo(41);
        assertThat(screen.approval(false)).isFalse();
        assertThat(screen.approval(true)).isFalse();
    }


    @Test
    @DisplayName("화면 조건의 칸이 빠진 답은 작은 화면으로 읽지 않는다")
    void missingConditionsAreNotSmall() {
        ApprovalScreen screen = LoginScreenScript.parse(answer("""
            {"top":true,"timeOrigin":1,"guide":["앱에서 승인해 주세요"],"remaining":299,"expired":false,"buttons":[],"clickables":2}"""));

        assertThat(screen.approval(false)).isFalse();
    }


    @Test
    @DisplayName("안내는 3개 100자, 단추는 4개 30자까지 자르고, 남은 초는 0부터 1800 까지의 정수만 받는다")
    void cutsPageValues() {
        String longText = "가".repeat(120);
        ApprovalScreen screen = LoginScreenScript.parse(answer("""
            {"top":true,"timeOrigin":1,"guide":["%1$s","b","c","d"],"remaining":1801,"expired":false,
             "buttons":[{"n":1,"label":"%1$s","resend":true},{"n":2,"label":"b"},{"n":3,"label":"c"},{"n":4,"label":"d"},{"n":5,"label":"e"},
                        {"n":"6","label":"f"},{"n":7,"label":"  "}],
             "clickables":7,"writing":false,"textInput":false}""".formatted(longText)));

        assertThat(screen.guide()).hasSize(3);
        assertThat(screen.guide().getFirst()).hasSize(100);
        assertThat(screen.buttons()).hasSize(4);
        assertThat(screen.buttons().getFirst().label()).hasSize(30);
        assertThat(screen.buttons().getFirst().resend()).isTrue();
        assertThat(screen.remaining()).isNull();
        for (String remaining : new String[] {"-1", "1.5", "\"299\""}) {
            assertThat(LoginScreenScript.parse(answer("""
                {"top":true,"timeOrigin":1,"guide":[],"remaining":%s,"expired":false,"buttons":[],"clickables":0,"writing":false,"textInput":false}"""
                .formatted(remaining))).remaining()).as(remaining).isNull();
        }
    }


    @Test
    @DisplayName("최상위 문서가 아니거나 식이 예외로 끝난 답은 페이지 글 없는 메시지의 예외다")
    void rejectsUnexpectedAnswers() {
        assertThatThrownBy(() -> LoginScreenScript.parse(answer("""
            {"top":false,"timeOrigin":1,"guide":["fos-test-guide 앱에서 승인"],"buttons":[],"clickables":0}""")))
            .isInstanceOf(IllegalStateException.class).message().doesNotContain("fos-test-guide");
        assertThatThrownBy(() -> LoginScreenScript.parse(JSON.readTree("{\"exceptionDetails\":{\"text\":\"fos-test-guide\"}}")))
            .isInstanceOf(IllegalStateException.class).message().doesNotContain("fos-test-guide");
    }
}
