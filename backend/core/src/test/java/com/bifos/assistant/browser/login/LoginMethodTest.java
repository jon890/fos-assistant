package com.bifos.assistant.browser.login;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.LoginMethod;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 로그인 방식 JSON 의 제공자 등록 도메인과 같은 제공자 판정을 본다(docs/features/browser/in-chat-login/design.md 의 「PR8 다시 로그인과 기억한 방식」). */
@DisplayName("로그인 방식의 제공자 등록 도메인")
class LoginMethodTest {

    @Test
    @DisplayName("site 가 없는 옛 JSON 도 읽히고 site 는 비어 있다")
    void readsOldJsonWithoutSite() {
        LoginMethod read = LoginMethod.parse("{\"kind\":\"PROVIDER\",\"label\":\"카카오로 로그인\",\"name\":\"카카오\","
            + "\"options\":[{\"name\":\"카카오\",\"label\":\"카카오로 로그인\"}]}").orElseThrow();

        assertThat(read.providerSite()).isNull();
        assertThat(read.options()).singleElement().satisfies(option -> assertThat(option.site()).isNull());
    }


    @Test
    @DisplayName("site 를 넣은 방식은 JSON 으로 쓰고 다시 읽어도 같고, 고를 거리를 바꾸면 고른 단추의 site 를 쓴다")
    void roundTripsSite() {
        LoginMethod method = LoginMethod.provider("카카오로 로그인", "카카오", "kakao.com",
            List.of(new LoginMethod.Option("네이버", "네이버로 로그인", "naver.com")));

        assertThat(LoginMethod.parse(method.toJson())).contains(method);
        assertThat(method.choose("네이버로 로그인")).hasValueSatisfying(chosen -> assertThat(chosen.providerSite()).isEqualTo("naver.com"));
    }


    @Test
    @DisplayName("둘 다 site 가 있으면 글이 달라도 같은 제공자이고, 한쪽이라도 없으면 글로 본다")
    void sameProvider() {
        LoginMethod withSite = LoginMethod.provider("카카오로 로그인", "카카오", "kakao.com", List.of());
        LoginMethod old = LoginMethod.provider("카카오로 로그인", "카카오", List.of());

        assertThat(withSite.sameProvider("kakao.com", "카카오 계정으로 계속")).isTrue();
        assertThat(withSite.sameProvider("naver.com", "카카오로 로그인")).isFalse();
        assertThat(old.sameProvider("kakao.com", "카카오로 로그인")).isTrue();
        assertThat(old.sameProvider("kakao.com", "카카오 계정으로 계속")).isFalse();
    }
}
