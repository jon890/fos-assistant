package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.LoginForm;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 에이전트 도구가 로그인 카드를 낼 화면을 고르는지 본다(docs/features/browser/in-chat-login/design.md 의 「PR1 에이전트 도구의 로그인 신호」). */
class LoginPagesTest {

    @Test
    @DisplayName("비밀번호 칸이 하나인 로그인 화면은 신호를 내고, 이메일 칸 하나뿐인 보통 화면과 비밀번호 칸 둘인 화면은 내지 않는다")
    void credentialsOnly() {
        assertThat(LoginPages.asks(form("https://www.linkedin.com/login", "username", "password"))).isTrue();
        assertThat(LoginPages.asks(form("https://www.linkedin.com/login", "password"))).isTrue();
        assertThat(LoginPages.asks(form("https://news.example.com/", "username"))).isFalse();
        assertThat(LoginPages.asks(form("https://www.example.com/join", "username", "password", "password"))).isFalse();
    }


    @Test
    @DisplayName("계정 로그인 호스트는 아이디만 받는 단계도 신호를 내고, 같은 호스트의 계정 관리 화면은 내지 않는다")
    void accountLoginHosts() {
        assertThat(LoginPages.asks(form("https://accounts.google.com/signin", "username"))).isTrue();
        assertThat(LoginPages.asks(form("https://nid.naver.com/nidlogin.login", "username", "password"))).isTrue();
        assertThat(LoginPages.asks(form("https://nid.naver.com/user2/help/myInfo", "password", "password"))).isFalse();
        assertThat(LoginPages.accountLogin("ACCOUNTS.KAKAO.COM")).isTrue();
        assertThat(LoginPages.accountLogin("kakao.com")).isFalse();
    }


    private static LoginForm form(String url, String... kinds) {
        List<LoginForm.Field> fields = new ArrayList<>();
        for (String kind : kinds) {
            fields.add(new LoginForm.Field(fields.size(), kind, true, false));
        }
        return new LoginForm(url, 1.0, false, fields);
    }
}
