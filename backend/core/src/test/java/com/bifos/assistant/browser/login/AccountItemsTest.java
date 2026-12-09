package com.bifos.assistant.browser.login;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.AccountItems;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 계정 고르기 화면의 항목 맞추기를 본다(docs/features/browser/in-chat-login/design.md 의 「PR9 동의와 계정 고르기」, 스펙 DECISION81). 서버가 고르는
 * 것은 맞는 항목이 하나뿐일 때다.
 */
@DisplayName("계정 고르기 화면의 항목 맞추기")
class AccountItemsTest {

    /** 글을 그대로 HMAC 처럼 쓰는 대역이다. 맞추기 규칙만 본다. */
    private static final Function<String, Optional<String>> MAC = text -> Optional.of("mac:" + text);


    /** 항목 1번(이름, 이메일)과 항목 2번(이름, 이메일), 다른 계정 사용 단추 3번이 있는 화면이다. */
    private static LoginScreenDigest screen(String firstName, String firstMail, String secondName, String secondMail) {
        return new LoginScreenDigest("https://accounts.example.com/choose", "계정 선택", 1,
            List.of(new LoginScreenDigest.Text(0, "계정 선택"), new LoginScreenDigest.Text(1, firstName, 1), new LoginScreenDigest.Text(2, firstMail, 1),
                new LoginScreenDigest.Text(3, secondName, 2), new LoginScreenDigest.Text(4, secondMail, 2)),
            List.of(new LoginScreenDigest.Element(1, "div", "", "link", firstName), new LoginScreenDigest.Element(2, "div", "", "link", secondName),
                new LoginScreenDigest.Element(3, "button", "", "", "다른 계정 사용")),
            List.of());
    }


    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }


    @Test
    @DisplayName("저장 아이디와 글자가 같은 덩어리가 있는 항목이 하나면 그 항목을 고르고 받은 아이디 바이트를 지운다")
    void picksTheOnlyUsernameMatch() {
        AccountItems items = AccountItems.of(screen("홍길동", "a@example.com", "홍길동", "b@example.com"), List.of(1, 2), null);
        byte[] username = bytes("b@example.com");

        assertThat(items.byUsername(username)).hasValueSatisfying(element -> assertThat(element.n()).isEqualTo(2));
        assertThat(username).containsOnly(0);
    }


    @Test
    @DisplayName("같은 글자의 계정 항목이 둘이면 고르지 않는다")
    void twoSameItemsPickNothing() {
        AccountItems items = AccountItems.of(screen("홍길동", "a@example.com", "홍길동", "a@example.com"), List.of(1, 2), null);

        assertThat(items.byUsername(bytes("a@example.com"))).isEmpty();
        assertThat(items.byRemembered(List.of("mac:홍길동", "mac:a@example.com"), MAC)).isEmpty();
    }


    @Test
    @DisplayName("대소문자가 다르거나 일부만 같은 덩어리는 같은 글자가 아니라 고르지 않는다. 앞뒤와 이어진 공백은 정리하고 맞춘다")
    void exactTextOnly() {
        AccountItems items = AccountItems.of(screen("홍길동", "  A@example.com ", "김철수", "c@example.com"), List.of(1, 2), null);

        assertThat(items.byUsername(bytes("a@example.com"))).isEmpty();
        assertThat(items.byUsername(bytes("example.com"))).isEmpty();
        assertThat(items.byUsername(bytes("A@example.com"))).hasValueSatisfying(element -> assertThat(element.n()).isEqualTo(1));
        assertThat(items.chunks(1)).containsExactly("홍길동", "A@example.com");
    }


    @Test
    @DisplayName("기억한 계정의 덩어리를 모두 품은 항목이 하나면 고른다")
    void picksRememberedAccount() {
        AccountItems items = AccountItems.of(screen("홍길동", "a@example.com", "홍길동", "b@example.com"), List.of(1, 2), null);

        assertThat(items.byRemembered(List.of("mac:홍길동", "mac:b@example.com"), MAC)).hasValueSatisfying(element -> assertThat(element.n()).isEqualTo(2));
    }


    @Test
    @DisplayName("기억한 계정이 화면에 없고 이름만 같은 다른 계정이 있으면 고르지 않는다")
    void rememberedAccountMissing() {
        AccountItems items = AccountItems.of(screen("홍길동", "b@example.com", "김철수", "c@example.com"), List.of(1, 2), null);

        assertThat(items.byRemembered(List.of("mac:홍길동", "mac:a@example.com"), MAC)).isEmpty();
    }


    @Test
    @DisplayName("기억한 계정이 비면 항목이 하나뿐이어도 고르지 않는다")
    void emptyRememberedPicksNothing() {
        AccountItems items = AccountItems.of(screen("홍길동", "a@example.com", "", ""), List.of(1), null);

        assertThat(items.items()).hasSize(1);
        assertThat(items.byRemembered(List.of(), MAC)).isEmpty();
        assertThat(items.byUsername(new byte[0])).isEmpty();
    }


    @Test
    @DisplayName("동의 허용 단추로 정한 번호는 항목에서 빼고, 요약에 없는 번호와 같은 번호는 한 번만 둔다")
    void excludesAllowButton() {
        AccountItems items = AccountItems.of(screen("홍길동", "a@example.com", "김철수", "b@example.com"), List.of(1, 2, 2, 9), 2);

        assertThat(items.items()).extracting(LoginScreenDigest.Element::n).containsExactly(1);
        assertThat(items.byUsername(bytes("b@example.com"))).isEmpty();
        assertThat(items.toString()).doesNotContain("example.com");
    }


    @Test
    @DisplayName("품은 글이 없는 항목은 요소 이름표를 덩어리로 쓴다")
    void labelWhenNoTexts() {
        LoginScreenDigest digest = new LoginScreenDigest(List.of(),
            List.of(new LoginScreenDigest.Element(1, "button", "", "", "a@example.com"), new LoginScreenDigest.Element(2, "button", "", "", " ")));

        AccountItems items = AccountItems.of(digest, List.of(1, 2), null);

        assertThat(items.items()).extracting(LoginScreenDigest.Element::n).containsExactly(1);
        assertThat(items.byUsername(bytes("a@example.com"))).isPresent();
    }
}
