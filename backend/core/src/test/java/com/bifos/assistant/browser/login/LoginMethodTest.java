package com.bifos.assistant.browser.login;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.LoginMethod;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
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
        assertThat(read.userSelected()).isFalse();
        assertThat(read.options()).singleElement().satisfies(option -> assertThat(option.site()).isNull());
    }


    @Test
    @DisplayName("site 를 넣은 방식은 JSON 으로 쓰고 다시 읽어도 같고, 고를 거리를 바꾸면 고른 단추의 site 를 쓴다")
    void roundTripsSite() {
        LoginMethod method = LoginMethod.provider("카카오로 로그인", "카카오", "kakao.com",
            List.of(new LoginMethod.Option("네이버", "네이버로 로그인", "naver.com"))).confirmedByUser();

        assertThat(LoginMethod.parse(method.toJson())).contains(method);
        assertThat(method.toJson()).contains("\"picked\":true");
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


    @Test
    @DisplayName("사용자가 고른 제공자의 단추만 기억한 방식으로 알리고, 다른 제공자이거나 사용자가 고르지 않았으면 알리지 않는다")
    void remembersOnlyProviderUserPicked() {
        LoginMethod seen = LoginMethod.provider("카카오로 로그인", "카카오", "kakao.com", List.of());
        LoginMethod picked = seen.confirmedByUser();

        assertThat(picked.remembers(new LoginMethod.Option("카카오", "카카오 계정으로 계속", "kakao.com"))).as("글이 달라도 같은 제공자").isTrue();
        assertThat(picked.remembers(new LoginMethod.Option("네이버", "네이버로 로그인", "naver.com"))).isFalse();
        assertThat(seen.remembers(new LoginMethod.Option("카카오", "카카오로 로그인", "kakao.com"))).as("사용자가 고르지 않음").isFalse();
    }


    @Test
    @DisplayName("기억한 계정은 JSON 으로 쓰고 다시 읽어도 같고, 없으면 JSON 에 account 칸이 없으며, 목록용 방식은 기억한 계정을 뺀다")
    void roundTripsAccount() {
        LoginMethod method = LoginMethod.provider("Google 로 계속", "Google", "google.com", List.of()).withAccount(List.of("a1", "b2"));

        assertThat(LoginMethod.parse(method.toJson())).contains(method);
        assertThat(method.forList().toJson()).doesNotContain("account", "picked");
        assertThat(method.forList().account()).isEmpty();
    }


    @Test
    @DisplayName("목록에서 같은 제공자 단추를 고르면 기억한 계정이 남고, 다른 제공자를 고르면 버린다")
    void chooseKeepsAccountOnlyForSameProvider() {
        LoginMethod method = LoginMethod.provider("Google 로 계속", "Google", "google.com",
            List.of(new LoginMethod.Option("네이버", "네이버로 로그인", "naver.com"))).withAccount(List.of("a1"));

        assertThat(method.choose("Google 로 계속")).hasValueSatisfying(chosen -> assertThat(chosen.account()).containsExactly("a1"));
        assertThat(method.choose("네이버로 로그인")).hasValueSatisfying(chosen -> assertThat(chosen.account()).isEmpty());
    }


    @Test
    @DisplayName("새 방식에 기억한 계정이 없으면 같은 제공자의 지난 계정을 남기고, 제공자가 바뀌면 버리며, 새 계정이 있으면 새 것을 쓴다")
    void keepsAccountOfSameProvider() {
        LoginMethod before = LoginMethod.provider("Google 로 계속", "Google", "google.com", List.of()).withAccount(List.of("old"));
        LoginMethod same = LoginMethod.provider("Google 계정으로 로그인", "Google", "google.com", List.of());
        LoginMethod other = LoginMethod.provider("네이버로 로그인", "네이버", "naver.com", List.of());

        assertThat(same.keepingAccountOf(Optional.of(before)).account()).containsExactly("old");
        assertThat(other.keepingAccountOf(Optional.of(before)).account()).isEmpty();
        assertThat(same.withAccount(List.of("new")).keepingAccountOf(Optional.of(before)).account()).containsExactly("new");
        assertThat(same.keepingAccountOf(Optional.empty())).isEqualTo(same);
    }


    @Test
    @DisplayName("계정 고르기 없이 아이디와 비밀번호를 넣어 로그인한 방식은 같은 제공자의 지난 기억을 남기지 않고, 그 표시는 칸의 JSON 에 들어가지 않는다")
    void typedLoginReplacesAccount() {
        LoginMethod before = LoginMethod.provider("Google 로 계속", "Google", "google.com", List.of()).withAccount(List.of("old"));
        LoginMethod typed = LoginMethod.provider("Google 로 계속", "Google", "google.com", List.of()).replacingAccount();

        assertThat(typed.keepingAccountOf(Optional.of(before)).account()).isEmpty();
        assertThat(typed.toJson()).doesNotContain("replaces").doesNotContain("account");
        assertThat(LoginMethod.parse(typed.toJson()).orElseThrow().replacesAccount()).isFalse();
    }


    @Test
    @DisplayName("칸의 글자 상한(1000자)을 넘는 JSON 이면 기억한 계정을 빼고 쓴다")
    void dropsAccountWhenTooLong() {
        String longText = "가".repeat(LoginMethod.MAX_TEXT);
        String site = "p".repeat(34) + ".com";
        List<LoginMethod.Option> options = IntStream.range(0, LoginMethod.MAX_OPTIONS - 1)
            .mapToObj(i -> new LoginMethod.Option(longText.substring(1) + i, longText.substring(1) + i, i + site)).toList();
        LoginMethod method = LoginMethod.provider(longText, longText, site, options).confirmedByUser()
            .withAccount(List.of("x".repeat(22), "y".repeat(22), "z".repeat(22)));

        String json = method.toJson();

        // 기억한 계정을 빼면 상한 안이고 넣으면 넘는 방식이다
        assertThat(method.forList().toJson().length()).isLessThanOrEqualTo(1000);
        assertThat(json.length()).isLessThanOrEqualTo(1000);
        assertThat(LoginMethod.parse(json).orElseThrow().account()).isEmpty();
        assertThat(LoginMethod.parse(json).orElseThrow().userSelected()).isTrue();
        assertThat(method.withAccount(List.of("x")).toJson()).contains("account");
    }
}
