package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 화면 요약 식의 답을 서버가 정한 칸과 길이로만 옮기는 길을 본다(docs/features/browser/in-chat-login/design.md 의 「PR8 화면 요약」). 답은
 * {@code Runtime.evaluate} 의 모양이다.
 */
@DisplayName("화면 요약 식의 답")
class LoginScreenScriptTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    private static JsonNode answer(String value) {
        return JSON.readTree("{\"result\":{\"type\":\"object\",\"value\":" + value + "}}");
    }


    @Test
    @DisplayName("최상위 문서가 아니거나 식이 예외로 끝난 답은 페이지 글 없는 메시지의 예외다")
    void rejectsUnexpectedAnswers() {
        assertThatThrownBy(() -> LoginScreenScript.digest(answer("""
            {"top":false,"url":"https://a.example.com/","timeOrigin":1,"texts":[{"n":0,"text":"fos-test-guide"}],"elements":[]}""")))
            .isInstanceOf(IllegalStateException.class).message().doesNotContain("fos-test-guide");
        assertThatThrownBy(() -> LoginScreenScript.digest(JSON.readTree("{\"exceptionDetails\":{\"text\":\"fos-test-guide\"}}")))
            .isInstanceOf(IllegalStateException.class).message().doesNotContain("fos-test-guide");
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


    @Test
    @DisplayName("그림 위치 답은 최상위 문서이고 그림이며 화면 넓이의 절반보다 작을 때만 자른다")
    void boxMustBeSmallPicture() {
        LoginScreenScript.Box box = LoginScreenScript.box(answer(
            "{\"top\":true,\"ok\":true,\"x\":1,\"y\":2,\"width\":160,\"height\":60,\"viewWidth\":360,\"viewHeight\":640}"));

        assertThat(box).isEqualTo(new LoginScreenScript.Box(true, 1, 2, 160, 60, 360, 640));
        assertThat(box.small()).isTrue();
        assertThat(LoginScreenScript.box(answer("{\"top\":true,\"ok\":true,\"x\":0,\"y\":0,\"width\":360,\"height\":320,\"viewWidth\":360,"
            + "\"viewHeight\":640}")).small()).as("화면의 절반").isFalse();
        assertThat(LoginScreenScript.box(answer("{\"top\":false,\"ok\":true,\"x\":1,\"y\":2,\"width\":10,\"height\":10,\"viewWidth\":360,"
            + "\"viewHeight\":640}")).small()).isFalse();
        assertThat(LoginScreenScript.box(answer("{\"top\":true,\"ok\":false}")).small()).isFalse();
    }
}
