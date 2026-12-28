package com.bifos.assistant.browser.login;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest.Element;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest.Text;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 화면 요약의 지문, 서명, 넣은 값 가리기를 본다(docs/features/browser/in-chat-login/design.md 의 「PR8 화면 요약」). */
@DisplayName("화면 요약")
class LoginScreenDigestTest {

    private static final Element USERNAME = new Element(1, "input", "text", "", "아이디", "username", "id", "id", 0, "", false);
    private static final Element PASSWORD = new Element(2, "input", "password", "", "비밀번호", "current-password", "pw", "pw", 0, "", false);


    private static LoginScreenDigest digest(double origin, String timer, Element... elements) {
        return new LoginScreenDigest("https://nid.example.com/login", "로그인", origin, List.of(new Text(0, "남은 시간 " + timer)), List.of(elements),
            List.of());
    }


    @Test
    @DisplayName("지문은 숫자만 바뀐 글에는 그대로이고 요소나 문서가 바뀌면 바뀐다")
    void fingerprintIgnoresDigits() {
        String first = digest(1, "4:59", USERNAME, PASSWORD).fingerprint();

        assertThat(digest(1, "4:58", USERNAME, PASSWORD).fingerprint()).isEqualTo(first);
        assertThat(digest(1, "4:58", USERNAME).fingerprint()).isNotEqualTo(first);
        assertThat(digest(2, "4:59", USERNAME, PASSWORD).fingerprint()).isNotEqualTo(first);
    }


    @Test
    @DisplayName("지문은 매초 바뀌는 단추 글의 숫자에도 그대로다")
    void fingerprintIgnoresDigitsInLabels() {
        Element first = new Element(3, "button", "button", "", "인증 다시 받기 (02:59)");
        Element next = new Element(3, "button", "button", "", "인증 다시 받기 (02:58)");

        assertThat(digest(1, "", first).fingerprint()).isEqualTo(digest(1, "", next).fingerprint());
    }


    @Test
    @DisplayName("접힌 단추가 눌리게 되면 지문이 바뀌어 앞 판단을 다시 쓰지 않지만, 누를 요소가 같은지 볼 때는 같은 요소로 본다")
    void pressableChangesFingerprintOnly() {
        Element shown = new Element(3, "button", "button", "", "네이버");
        Element folded = new Element(3, "button", "button", "", "네이버", "", "", "", -1, "", false, 0, false);

        assertThat(digest(1, "", folded).fingerprint()).isNotEqualTo(digest(1, "", shown).fingerprint());
        assertThat(digest(1, "", shown).keepsElements(digest(1, "", folded), List.of(3))).isTrue();
        assertThat(digest(1, "", folded).masked(List.of("비밀")).elements().getFirst().pressable()).isFalse();
        assertThat(folded.in(1).pressable()).isFalse();
    }


    @Test
    @DisplayName("체크 상자를 켜고 끄면 지문이 바뀌어 다시 판단하지만, 누를 요소가 같은지 볼 때는 같은 요소로 본다")
    void checkedChangesFingerprintOnly() {
        Element off = new Element(3, "input", "checkbox", "", "[선택] 소식 받기", "", "ads", "", 0, "", false, 0, null, false);
        Element on = new Element(3, "input", "checkbox", "", "[선택] 소식 받기", "", "ads", "", 0, "", false, 0, null, true);

        assertThat(digest(1, "", on).fingerprint()).isNotEqualTo(digest(1, "", off).fingerprint());
        assertThat(digest(1, "", on).keepsElements(digest(1, "", off), List.of(3))).isTrue();
        assertThat(digest(1, "", on).masked(List.of("비밀")).elements().getFirst().checked()).isTrue();
        assertThat(on.in(1).checked()).isTrue();
    }


    @Test
    @DisplayName("광고가 끼어 접힌 단추의 번호만 밀리면 지문이 그대로이고, 이름이 같은 다른 단추가 접히면 지문이 바뀐다")
    void shiftedFoldedButtonKeepsFingerprint() {
        String first = digest(1, "", button(3, false), button(4, true)).fingerprint();

        assertThat(digest(1, "", button(5, false), button(6, true)).fingerprint()).isEqualTo(first);
        assertThat(digest(1, "", button(3, true), button(4, false)).fingerprint()).isNotEqualTo(first);
    }


    @Test
    @DisplayName("돌아가는 배너의 그림과 링크가 접혔다 보였다 해도 지문이 그대로이고, 갈 곳이 없어 단추처럼 쓰는 링크와 입력 칸이 접히면 지문이 바뀐다")
    void rotatingBannerKeepsFingerprint() {
        String first = banner(false, true, true).fingerprint();

        assertThat(banner(true, true, true).fingerprint()).isEqualTo(first);
        assertThat(banner(false, false, true).fingerprint()).isNotEqualTo(first);
        assertThat(banner(false, true, false).fingerprint()).isNotEqualTo(first);
    }


    /** 배너 두 칸 가운데 하나만 보이는 로그인 화면이다. {@code next} 면 다음 칸으로 넘어갔다. */
    private static LoginScreenDigest banner(boolean next, boolean social, boolean field) {
        return digest(1, "", new Element(3, "a", "", "", "여름 행사", "", "", "", -1, "www.example.com", false, 0, !next),
            new Element(4, "a", "", "", "가을 행사", "", "", "", -1, "ad.example.net", false, 0, next),
            new Element(5, "img", "", "", "여름", "", "", "", -1, "", false, 0, !next),
            new Element(6, "a", "", "", "네이버로 로그인", "", "", "", -1, "", false, 0, social),
            new Element(7, "input", "text", "", "아이디", "username", "id", "id", 0, "", false, 0, field));
    }


    private static Element button(int n, boolean pressable) {
        return new Element(n, "button", "button", "", "네이버", "", "", "", -1, "", false, 0, pressable);
    }


    @Test
    @DisplayName("입력 칸이 새로 생겼는지는 칸의 수와 이름으로만 보고, 이름에 든 낱말과 바뀌는 안내 글은 보지 않는다")
    void newInputIgnoresWords() {
        Element plain = new Element(3, "input", "text", "", "메모", "", "memo", "", 0, "", false);
        Element search = new Element(4, "input", "text", "", "추천 검색어");
        Element rotated = new Element(4, "input", "text", "", "다른 추천");

        assertThat(digest(1, "", USERNAME, plain).hasNewInput(digest(1, "", USERNAME))).isTrue();
        assertThat(digest(1, "", USERNAME, rotated).hasNewInput(digest(1, "", USERNAME, search))).isFalse();
        assertThat(digest(1, "", USERNAME).hasNewInput(digest(1, "", USERNAME, PASSWORD))).isFalse();
        assertThat(digest(1, "", rotated).formPrint()).isEqualTo(digest(1, "", search).formPrint());
        assertThat(digest(1, "", rotated).keepsInputs(digest(1, "", search), List.of(4))).as("고른 칸은 라벨까지 본다").isFalse();
        assertThat(digest(1, "", rotated).keepsInputs(digest(1, "", search), List.of())).isTrue();
    }


    @Test
    @DisplayName("서명이 같은 요소는 다른 번호의 새 문서에서도 하나로 찾는다")
    void signatureFindsTheSameElement() {
        LoginScreenDigest stuck = digest(1, "", USERNAME, PASSWORD);
        Element moved = new Element(7, "input", "password", "", "비밀번호", "current-password", "pw", "pw", 0, "", false);
        LoginScreenDigest opened = digest(2, "", moved);

        assertThat(opened.bySignature(stuck.signatures().get(2))).contains(7);
        assertThat(opened.bySignature(stuck.signatures().get(1))).isEmpty();
    }


    @Test
    @DisplayName("넣은 값과 글자가 같은 부분은 가리고 빈 값은 보지 않는다")
    void masksHeldValues() {
        Element shown = new Element(3, "button", "", "", "user01 님으로 계속");
        LoginScreenDigest masked = new LoginScreenDigest("https://a.example.com/", "user01", 1, List.of(new Text(0, "user01 계정")), List.of(shown),
            List.of()).masked(List.of("user01", ""));

        assertThat(masked.texts().get(0).text()).isEqualTo("[입력한 값] 계정");
        assertThat(masked.elements().get(0).label()).isEqualTo("[입력한 값] 님으로 계속");
        assertThat(masked.title()).isEqualTo("[입력한 값]");
    }


    @Test
    @DisplayName("아이디가 비밀번호의 앞부분이어도 비밀번호를 통째로 가리고, 주소와 링크 주소도 가리며 지문은 가리기 전 값이다")
    void masksLongerValueFirstAndUrls() {
        Element link = new Element(3, "a", "", "", "내 정보", "", "", "", -1, "https://a.example.com/u/user01", false);
        LoginScreenDigest digest = new LoginScreenDigest("https://a.example.com/user01/login", "", 1, List.of(new Text(0, "user01secret 오류")),
            List.of(link), List.of());

        LoginScreenDigest masked = digest.masked(List.of("user01", "user01secret"));

        assertThat(masked.texts().get(0).text()).isEqualTo("[입력한 값] 오류");
        assertThat(masked.url()).isEqualTo("https://a.example.com/[입력한 값]/login");
        assertThat(masked.elements().get(0).href()).isEqualTo("https://a.example.com/u/[입력한 값]");
        assertThat(digest.url()).contains("user01");
    }


    @Test
    @DisplayName("두 글자 아이디가 호칭에 붙어 보여도 가린다")
    void masksShortValueInsideWord() {
        LoginScreenDigest digest = new LoginScreenDigest("https://a.example.com/login", "", 1, List.of(new Text(0, "ab님, 다시 로그인해 주세요")), List.of(),
            List.of());

        assertThat(digest.masked(List.of("ab")).texts().get(0).text()).isEqualTo("[입력한 값]님, 다시 로그인해 주세요");
    }


    @Test
    @DisplayName("보이는 비밀번호 칸 수와 새 비밀번호 표시를 센다")
    void countsBoundaryFacts() {
        Element fresh = new Element(4, "input", "password", "", "새 비밀번호", "new-password", "", "", 0, "", false);

        assertThat(digest(1, "", USERNAME, PASSWORD).passwords()).isEqualTo(1);
        assertThat(digest(1, "", PASSWORD, fresh).newPassword()).isTrue();
        assertThat(digest(1, "", USERNAME, PASSWORD).newPassword()).isFalse();
    }


    @Test
    @DisplayName("사이트 문구는 줄바꿈과 겹친 공백을 한 칸으로 줄이고 100자에서 자르며, 두 글자로 된 문자의 가운데에서 자르지 않고 넣은 값이 든 글은 버린다")
    void siteMessageIsOneLineAndCut() {
        String long1 = "가".repeat(120);
        String emoji = "나".repeat(99) + "😀" + "다";

        assertThat(LoginScreenDigest.siteMessage("잠시 후\n  다시 시도해 주세요", List.of())).contains("잠시 후 다시 시도해 주세요");
        assertThat(LoginScreenDigest.siteMessage(long1, List.of())).contains("가".repeat(100));
        assertThat(LoginScreenDigest.siteMessage(emoji, List.of())).contains("나".repeat(99));
        assertThat(LoginScreenDigest.siteMessage("FOS-TEST-USER 계정을 찾을 수 없습니다", List.of("fos-test-user"))).isEmpty();
    }


    @Test
    @DisplayName("비밀번호 화면의 해시는 이름표만 달라도 다르고, 이름표와 이름이 모두 빈 칸이나 끼워진 화면의 칸이면 없다")
    void passwordScreenNeedsNamedTopField() {
        assertThat(passwordScreen("비밀번호", "pw")).isPresent().isNotEqualTo(passwordScreen("계좌 비밀번호", "pw"));
        assertThat(passwordScreen("비밀번호", "")).isPresent();
        assertThat(passwordScreen("", "")).isEmpty();
        LoginScreenDigest.Element inner = new LoginScreenDigest.Element(1, "input", "password", "", "비밀번호").in(1);
        assertThat(new LoginScreenDigest(List.of(), List.of(inner)).passwordScreens()).isEmpty();
    }


    private static Optional<String> passwordScreen(String label, String name) {
        return new LoginScreenDigest("https://login.example.com/login", "로그인", 1, List.of(),
            List.of(new LoginScreenDigest.Element(1, "input", "password", "", label, "", name, "", -1, "", false)), List.of()).passwordScreen(1);
    }

}
