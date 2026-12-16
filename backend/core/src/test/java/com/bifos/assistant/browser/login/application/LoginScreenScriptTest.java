package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.LoginScreenDigest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
    @DisplayName("창 글 표시(dialog)를 옮기고, 16KB 덜어 내기는 뒤 글부터 빼므로 맨 앞 창 글이 마지막까지 남는다")
    void dialogTextsSurviveTrimming() {
        LoginScreenDigest digest = LoginScreenScript.digest(answer("""
            {"top":true,"url":"https://login.example.com/login","title":"로그인","timeOrigin":1,
             "texts":[{"n":0,"text":"데이터 요청에 실패 하였습니다","within":-1,"dialog":true},{"n":1,"text":"본문","within":-1}],
             "elements":[]}"""));

        assertThat(digest.texts().get(0).dialog()).isTrue();
        assertThat(digest.texts().get(1).dialog()).isFalse();
        assertThat(digest.firstTexts(1).texts()).extracting(LoginScreenDigest.Text::text).containsExactly("데이터 요청에 실패 하였습니다");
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


    @Test
    @DisplayName("조작 도구가 노리는 요소 번호를 주면 그 번호를 담은 요약 식이고, 없으면 기본 요약 식과 같다")
    void digestWithRefs() {
        assertThat(LoginScreenScript.digest(List.of())).isEqualTo(LoginScreenScript.DIGEST);
        assertThat(LoginScreenScript.digest(List.of("e12", "e3"))).contains("\"refs\":[\"e12\",\"e3\"]");
    }


    @Test
    @DisplayName("요약 식이 요소 번호를 셀 때 쓰는 선택자와 보이는 조건이 읽기 식(page-read.ts)과 같다")
    void refCountingMatchesPageRead() throws Exception {
        String pageRead = Files.readString(Path.of("../browser-image/service/page-read.ts"));
        String loginScreen = Files.readString(Path.of("../browser-image/service/login-screen.ts"));
        String legacyLoginScreen = Files.readString(Path.of("core/src/main/resources/browser/login-screen.js"));
        Matcher read = Pattern.compile("const\\s+selector\\s*=\\s*(\"[^\"]+\")\\s*;").matcher(pageRead);
        Matcher login = Pattern.compile("const\\s+REF_SELECTOR\\s*=\\s*(\"[^\"]+\")\\s*;").matcher(loginScreen);
        Matcher legacyLogin = Pattern.compile("const\\s+REF_SELECTOR\\s*=\\s*(\"[^\"]+\")\\s*;").matcher(legacyLoginScreen);

        assertThat(read.find()).isTrue();
        assertThat(login.find()).isTrue();
        assertThat(legacyLogin.find()).isTrue();
        assertThat(login.group(1)).isEqualTo(read.group(1));
        assertThat(legacyLogin.group(1)).isEqualTo(read.group(1));
        String visible = """
                const box = el.getBoundingClientRect();
                if (box.width <= 0 || box.height <= 0) return false;
                const style = getComputedStyle(el);
                return style.visibility !== "hidden" && style.display !== "none";
            """.lines().map(String::strip).reduce("", String::concat);
        assertThat(squeeze(pageRead)).contains(visible);
        assertThat(squeeze(loginScreen)).contains(visible);
        assertThat(squeeze(legacyLoginScreen)).contains(visible);
        Pattern nestedEditor = Pattern.compile(
            "if\\s*\\(\\s*el\\.isContentEditable\\s*&&\\s*el\\.parentElement\\s*&&\\s*el\\.parentElement\\.isContentEditable\\s*\\)\\s*continue;");
        assertThat(nestedEditor.matcher(pageRead).find()).as("읽기 식은 안쪽 편집기 조각을 건너뛴다").isTrue();
        assertThat(nestedEditor.matcher(loginScreen).find()).as("요약 식은 안쪽 편집기 조각을 건너뛴다").isTrue();
        assertThat(nestedEditor.matcher(legacyLoginScreen).find()).as("기존 요약 식은 안쪽 편집기 조각을 건너뛴다").isTrue();
    }


    @Test
    @DisplayName("유지 선택 읽기와 표시 명령은 요소 서명을 담고, 유지 질문 단추면 대화 상자 글을 읽으라는 표시를 함께 보낸다")
    void keepCommands() {
        LoginScreenDigest.Element box = new LoginScreenDigest.Element(4, "input", "checkbox", "", "로그인 상태 유지");

        JsonNode keep = LoginScriptCommand.of(LoginScreenScript.keep(12.5, box, true));
        JsonNode mark = LoginScriptCommand.of(LoginScreenScript.markKeep(12.5, box));

        assertThat(keep.path("op").asString()).isEqualTo("keep");
        assertThat(keep.path("n").asInt()).isEqualTo(4);
        assertThat(keep.path("type").asString()).isEqualTo("checkbox");
        assertThat(keep.path("dialog").asBoolean()).isTrue();
        assertThat(LoginScriptCommand.of(LoginScreenScript.keep(12.5, box, false)).path("dialog").asBoolean(true)).isFalse();
        assertThat(mark.path("op").asString()).isEqualTo("markKeep");
        assertThat(mark.path("label").asString()).isEqualTo("로그인 상태 유지");
    }


    @Test
    @DisplayName("유지 선택 답은 켜져 있으면 좌표 없이도 성공이고, 꺼져 있으면 좌표가 있어야 누를 수 있으며, 문서 층이 다르면 실패다")
    void readsKept() {
        LoginScreenScript.Kept on = LoginScreenScript.kept(answer("{\"top\":true,\"ok\":true,\"checked\":true,\"consent\":\"로그인 상태 유지\"}"), true);
        LoginScreenScript.Kept off = LoginScreenScript.kept(answer("{\"top\":true,\"ok\":true,\"checked\":false,\"x\":3,\"y\":4,\"consent\":\"유지\"}"), true);

        assertThat(on.ok()).isTrue();
        assertThat(on.checked()).isTrue();
        assertThat(on.consent()).isEqualTo("로그인 상태 유지");
        assertThat(List.of(off.ok(), off.checked(), off.x(), off.y())).containsExactly(true, false, 3.0, 4.0);
        assertThat(LoginScreenScript.kept(answer("{\"top\":true,\"ok\":true,\"checked\":false}"), true).ok()).isFalse();
        assertThat(LoginScreenScript.kept(answer("{\"top\":false,\"ok\":true,\"checked\":true}"), true).ok()).isFalse();
        assertThat(LoginScreenScript.kept(answer("{\"top\":false,\"ok\":true,\"checked\":true}"), false).ok()).isTrue();
    }


    @Test
    @DisplayName("유지 선택 답을 로그에 찍어도 동의 낱말 확인에 쓰는 화면 글은 나오지 않는다")
    void keptHidesConsentText() {
        LoginScreenScript.Kept kept = LoginScreenScript.kept(answer("{\"top\":true,\"ok\":true,\"checked\":true,\"consent\":\"마케팅 정보 수신 동의\"}"), true);

        assertThat(kept.toString()).doesNotContain("마케팅").contains("checked=true");
    }


    private static String squeeze(String source) {
        return source.lines().map(String::strip).reduce("", String::concat);
    }
}
