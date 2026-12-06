package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest.Element;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 기억한 간편 로그인 단추를 글로 찾는 규칙을 본다(docs/features/browser/in-chat-login/design.md 의 「PR8 값 넣기와 제출의 경계」). */
@DisplayName("글로 찾는 간편 로그인 단추")
class LoginElementsTest {

    private static LoginScreenDigest screen(Element... elements) {
        return new LoginScreenDigest("https://login.shop.example.com/login", "", 1, List.of(), List.of(elements), List.of());
    }


    private static Element link(int n, String label, String host) {
        return new Element(n, "a", "", "", label, "", "", "", -1, host, false);
    }


    @Test
    @DisplayName("링크는 화면과 같은 등록 도메인이나 고른 제공자로 갈 때만 찾고, 다른 곳으로 가는 같은 글의 링크는 찾지 않는다")
    void linkMustGoToSiteOrProvider() {
        assertThat(LoginElements.button(screen(link(1, "모모로 로그인", "auth.shop.example.com")), "momo-id.net", "모모로 로그인")).isPresent();
        assertThat(LoginElements.button(screen(link(1, "모모로 로그인", "accounts.momo-id.net")), "momo-id.net", "모모로 로그인")).isPresent();
        assertThat(LoginElements.button(screen(link(1, "모모로 로그인", "")), "momo-id.net", "모모로 로그인")).isPresent();
        assertThat(LoginElements.button(screen(link(1, "모모로 로그인", "evil.example.net")), "momo-id.net", "모모로 로그인")).isEmpty();
        assertThat(LoginElements.button(screen(new Element(1, "button", "button", "", "모모로 로그인")), "momo-id.net", "모모로 로그인")).isPresent();
    }
}
