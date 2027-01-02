package com.bifos.assistant.browser.login;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("로그인 화면 판정")
class LoginFormTest {

    private static final String LOGIN = "https://nid.naver.com/nidlogin.login";
    private static final double FIRST = 1000.0;


    private static LoginForm form(String url, double origin, boolean newPassword, String... kinds) {
        List<LoginForm.Field> fields = new ArrayList<>();
        for (int i = 0; i < kinds.length; i++) {
            String[] parts = kinds[i].split(":");
            fields.add(new LoginForm.Field(i, parts[0], parts.length > 1 && parts[1].contains("e"), parts.length > 1 && parts[1].contains("i")));
        }
        return new LoginForm(url, origin, newPassword, fields);
    }


    private static LoginForm.Progress submitted(LoginStep step, String... filled) {
        return new LoginForm.Progress("nid.naver.com", Optional.of(step), FIRST, Set.of(filled), false);
    }


    @Test
    @DisplayName("아이디와 비밀번호 칸은 CREDENTIALS 이고 카드 칸은 둘이다")
    void credentials() {
        LoginForm form = form(LOGIN, FIRST, false, "username", "password");

        assertThat(form.step(LoginForm.Progress.FRESH)).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(form.cardFields(LoginStep.CREDENTIALS)).containsExactly("username", "password");
    }


    @Test
    @DisplayName("아이디만 받는 화면은 USERNAME, 비밀번호만 남은 다음 화면은 비밀번호 칸 하나다")
    void usernameFirst() {
        LoginForm first = form(LOGIN, FIRST, false, "username");
        assertThat(first.step(LoginForm.Progress.FRESH)).isEqualTo(LoginStep.USERNAME);
        assertThat(first.cardFields(LoginStep.USERNAME)).containsExactly("username", "password");

        LoginForm next = form(LOGIN, FIRST + 5, false, "password");
        assertThat(next.step(submitted(LoginStep.USERNAME, "username"))).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(next.cardFields(LoginStep.CREDENTIALS)).containsExactly("password");
    }


    @Test
    @DisplayName("로그인 호스트의 인증번호 칸은 CODE 이고 공개 웹이 아닌 주소나 다른 호스트에서는 아니다")
    void code() {
        LoginForm form = form(LOGIN, FIRST + 5, false, "code");

        assertThat(form.step(submitted(LoginStep.CREDENTIALS, "username", "password"))).isEqualTo(LoginStep.CODE);
        assertThat(form.step(new LoginForm.Progress("nid.naver.com", Optional.of(LoginStep.CREDENTIALS), FIRST, Set.of(), true)))
            .isEqualTo(LoginStep.UNKNOWN);
        assertThat(form("https://pay.naver.com/x", FIRST + 5, false, "code").step(submitted(LoginStep.CREDENTIALS))).isEqualTo(LoginStep.UNKNOWN);
    }


    @Test
    @DisplayName("카드 번호처럼 이름 규칙에 맞지 않는 칸(text)과 비밀번호가 함께면 UNKNOWN 이다")
    void extraField() {
        assertThat(form(LOGIN, FIRST, false, "username", "password", "text").step(LoginForm.Progress.FRESH)).isEqualTo(LoginStep.UNKNOWN);
    }


    @Test
    @DisplayName("비밀번호 칸 둘이나 새 비밀번호 표시는 UNKNOWN 이다")
    void passwordChange() {
        assertThat(form(LOGIN, FIRST, false, "password", "password").step(LoginForm.Progress.FRESH)).isEqualTo(LoginStep.UNKNOWN);
        assertThat(form(LOGIN, FIRST, true, "username", "password").step(LoginForm.Progress.FRESH)).isEqualTo(LoginStep.UNKNOWN);
    }


    @Test
    @DisplayName("제출 뒤 같은 호스트의 로그인 칸은 새 문서, aria-invalid, 넣은 칸이 빈 것으로 WRONG 이다")
    void wrong() {
        var progress = submitted(LoginStep.CREDENTIALS, "username", "password");

        assertThat(form(LOGIN, FIRST + 5, false, "username", "password").step(progress)).isEqualTo(LoginStep.WRONG);
        LoginForm invalid = form(LOGIN, FIRST, false, "username", "password:i");
        assertThat(invalid.step(progress)).isEqualTo(LoginStep.WRONG);
        assertThat(invalid.sureWrong()).isTrue();
        LoginForm emptied = form(LOGIN, FIRST, false, "username", "password:e");
        assertThat(emptied.step(progress)).isEqualTo(LoginStep.WRONG);
        assertThat(emptied.sureWrong()).isFalse();
        // 같은 문서에서 아직 값이 남아 있으면 사이트가 처리하는 중이다
        assertThat(form(LOGIN, FIRST, false, "username", "password").step(progress)).isEqualTo(LoginStep.CREDENTIALS);
    }


    @Test
    @DisplayName("판정 식은 로그인 끝을 정하지 않는다. 로그인 호스트 밖은 판단을 부를 차례라는 LEFT 이고, 같은 호스트에서 로그인 칸이 사라진 화면은 UNKNOWN 이다")
    void formNeverDecidesDone() {
        var progress = submitted(LoginStep.CREDENTIALS, "username", "password");

        assertThat(form("https://shopping.naver.com/", FIRST + 5, false, "text").step(progress)).isEqualTo(LoginStep.LEFT);
        assertThat(form("https://nid.naver.com/approve", FIRST + 5, false).step(progress)).isEqualTo(LoginStep.UNKNOWN);
        assertThat(form("https://nid.naver.com/approve", FIRST + 5, false, "text").step(progress)).isEqualTo(LoginStep.UNKNOWN);
        assertThat(form("https://nid.naver.com/approve", FIRST, false).step(progress)).isEqualTo(LoginStep.UNKNOWN);
        assertThat(form("https://nid.naver.com/approve", FIRST, false, "text").step(progress)).isEqualTo(LoginStep.UNKNOWN);
        assertThat(form("https://nid.naver.com/approve", FIRST + 5, false).step(LoginForm.Progress.FRESH)).isEqualTo(LoginStep.UNKNOWN);
    }


    @Test
    @DisplayName("카카오 계정 로그인 화면은 칸이 보이고, 제출 뒤 같은 문서에 그린 추가 인증은 판정 식이 정하지 않고 판단에 넘긴다")
    void kakaoAdditionalAuthInSameDocument() {
        String kakao = "https://accounts.kakao.com/login/?continue=https%3A%2F%2Faccounts.kakao.com%2Fweblogin%2Faccount#login";
        LoginForm login = form(kakao, FIRST, false, "username", "password");

        assertThat(login.step(LoginForm.Progress.FRESH)).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(login.cardFields(LoginStep.CREDENTIALS)).containsExactly("username", "password");
        assertThat(LoginSites.name(LoginSites.site(login.host()).orElseThrow())).isEqualTo("카카오");

        // 카카오 계정은 제출 뒤 추가 인증 화면을 새 문서 없이 같은 문서 안에서 그린다. 글자 칸이 없다
        var progress = new LoginForm.Progress("accounts.kakao.com", Optional.of(LoginStep.CREDENTIALS), FIRST, Set.of("username", "password"), false);
        assertThat(form(kakao, FIRST, false).step(progress)).isEqualTo(LoginStep.UNKNOWN);
    }


    @Test
    @DisplayName("사이트는 공개 접미사 목록의 등록 도메인이고 IP 와 내부 이름은 빈 값이다")
    void sites() {
        assertThat(LoginSites.site("nid.naver.com")).contains("naver.com");
        assertThat(LoginSites.site("WWW.LinkedIn.com.")).contains("linkedin.com");
        assertThat(LoginSites.site("accounts.google.co.kr")).contains("google.co.kr");
        assertThat(LoginSites.site("someone.github.io")).contains("someone.github.io");
        assertThat(LoginSites.site("10.0.0.1")).isEmpty();
        assertThat(LoginSites.site("localhost")).isEmpty();
    }
}
