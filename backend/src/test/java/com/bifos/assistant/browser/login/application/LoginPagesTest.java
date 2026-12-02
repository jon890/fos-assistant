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
        assertThat(LoginPages.asks(form("https://www.linkedin.com/login", "username", "password"), false)).isTrue();
        assertThat(LoginPages.asks(form("https://www.linkedin.com/login", "password"), false)).isTrue();
        assertThat(LoginPages.asks(form("https://news.example.com/", "username"), false)).isFalse();
        assertThat(LoginPages.asks(form("https://www.example.com/join", "username", "password", "password"), false)).isFalse();
    }


    @Test
    @DisplayName("막는 사이트는 계정 로그인 화면 묶음의 아이디 단계와 비밀번호 단계만 신호를 내고, 은행 로그인과 계정 관리 화면은 내지 않는다")
    void blockedSitesOnlyAccountLogin() {
        assertThat(LoginPages.asks(form("https://accounts.google.com/signin", "username"), true)).isTrue();
        assertThat(LoginPages.asks(form("https://nid.naver.com/nidlogin.login", "username", "password"), true)).isTrue();
        assertThat(LoginPages.asks(form("https://nid.naver.com/user2/help/myInfo", "password", "password"), true)).isFalse();
        assertThat(LoginPages.asks(form("https://obank.kbstar.com/login", "username", "password"), true)).isFalse();
    }


    private static LoginForm form(String url, String... kinds) {
        List<LoginForm.Field> fields = new ArrayList<>();
        for (String kind : kinds) {
            fields.add(new LoginForm.Field(fields.size(), kind, true, false));
        }
        return new LoginForm(url, 1.0, false, fields);
    }
}
