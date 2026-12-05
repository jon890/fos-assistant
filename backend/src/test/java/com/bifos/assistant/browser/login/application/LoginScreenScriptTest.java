package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.login.domain.ApprovalScreen;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.ProviderButton;
import java.util.List;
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


    @Test
    @DisplayName("간편 로그인 단추 답은 글 40자, 다섯 개, 이름이 글 안에 있는 줄만 옮기고 이름이 같은 줄은 하나만 둔다")
    void providersAreCut() {
        List<ProviderButton> found = LoginScreenScript.providers(answer("""
            {"top":true,"timeOrigin":1,"providers":[
              {"n":1,"label":"모모로 로그인","name":"모모"},
              {"n":2,"label":"모모로 로그인","name":"모모"},
              {"n":3,"label":"다른 글","name":"누리"},
              {"n":4,"label":"%s","name":"긴"},
              {"n":"5","label":"오리온으로 시작하기","name":"오리온"},
              {"n":6,"label":"Continue with Zeta","name":""},
              {"n":7,"label":"Continue with Zeta","name":"Zeta"},
              {"n":8,"label":"A login","name":"A"},
              {"n":9,"label":"B login","name":"B"},
              {"n":10,"label":"C login","name":"C"},
              {"n":11,"label":"D login","name":"D"}]}""".formatted("긴" + "x".repeat(40))));

        assertThat(found).extracting(ProviderButton::name).containsExactly("모모", "Zeta", "A", "B", "C");
        assertThatThrownBy(() -> LoginScreenScript.providers(answer("{\"top\":false,\"providers\":[]}")))
            .isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("화면 요약은 정한 칸과 길이만 옮기고 모양이 다른 줄은 버리며, 최상위 문서가 아니면 읽지 않는다")
    void digestKeepsOnlyKnownFields() {
        LoginScreenDigest digest = LoginScreenScript.digest(answer("""
            {"top":true,"url":"https://nid.example.com/login","title":"로그인","timeOrigin":7.5,
             "texts":[{"n":0,"text":"%s","within":-1},{"n":"1","text":"버림"},{"n":2,"text":"계정 항목","within":4}],
             "elements":[{"n":3,"tag":"input","type":"password","role":"","label":"비밀번호","autocomplete":"current-password","name":"pw","id":"pw",
               "form":0,"href":"","disabled":false,"value":"secret"},{"n":"9","tag":"button"},{"n":4,"tag":"button","label":"%s"}],
             "frames":[{"host":"captcha.example.net","width":300,"height":80}]}""".formatted("가".repeat(250), "나".repeat(100))));

        assertThat(digest.url()).isEqualTo("https://nid.example.com/login");
        assertThat(digest.timeOrigin()).isEqualTo(7.5);
        assertThat(digest.texts()).extracting(LoginScreenDigest.Text::n).containsExactly(0, 2);
        assertThat(digest.texts().get(0).text()).hasSize(200);
        assertThat(digest.texts().get(1).within()).isEqualTo(4);
        assertThat(digest.elements()).extracting(LoginScreenDigest.Element::n).containsExactly(3, 4);
        assertThat(digest.elements().get(0).password()).isTrue();
        assertThat(digest.elements().get(1).label()).hasSize(80);
        assertThat(digest.frames()).extracting(LoginScreenDigest.Frame::host).containsExactly("captcha.example.net");
        assertThat(digest.toString()).doesNotContain("비밀번호").doesNotContain("secret");
        assertThatThrownBy(() -> LoginScreenScript.digest(answer("{\"top\":false,\"url\":\"https://a\",\"timeOrigin\":1,\"texts\":[],\"elements\":[]}")))
            .isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("요소 좌표 답은 최상위 문서이고 ok 와 좌표가 있을 때만 누를 수 있다")
    void locatedNeedsCoordinates() {
        assertThat(LoginScreenScript.located(answer("{\"top\":true,\"ok\":true,\"x\":3,\"y\":4}"))).isEqualTo(new LoginScreenScript.Located(true, 3, 4));
        assertThat(LoginScreenScript.located(answer("{\"top\":true,\"ok\":true}")).ok()).isFalse();
        assertThat(LoginScreenScript.located(answer("{\"top\":false,\"ok\":true,\"x\":3,\"y\":4}")).ok()).isFalse();
    }
}
