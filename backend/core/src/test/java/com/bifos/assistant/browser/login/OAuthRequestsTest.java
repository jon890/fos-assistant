package com.bifos.assistant.browser.login;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.OAuthRequests;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** OAuth 승인 요청 주소를 표준 인자로만 알아보는지 본다(docs/features/browser/in-chat-login/design.md 의 「PR9 비서 도구 거절」 의 탭 열기). */
class OAuthRequestsTest {

    @Test
    @DisplayName("response_type 과 client_id 가 함께 있으면 승인 요청 주소이고, 이름이 인코딩돼 있어도 같다")
    void bothParameters() {
        assertThat(OAuthRequests.authorize("https://accounts.example.com/o/oauth2/auth?client_id=abc&response_type=code&scope=email")).isTrue();
        assertThat(OAuthRequests.authorize("https://id.example.net/authorize?response%5Ftype=code&client%5Fid=abc")).isTrue();
        assertThat(OAuthRequests.authorize("https://id.example.net/authorize?response_type&client_id")).isTrue();
    }


    @Test
    @DisplayName("둘 가운데 하나만 있거나, 질의가 없거나, 읽지 못하는 주소는 승인 요청 주소가 아니다")
    void otherwiseNot() {
        assertThat(OAuthRequests.authorize("https://shop.example.com/search?client_id=abc")).isFalse();
        assertThat(OAuthRequests.authorize("https://shop.example.com/cart?response_type=json")).isFalse();
        assertThat(OAuthRequests.authorize("https://shop.example.com/")).isFalse();
        assertThat(OAuthRequests.authorize("https://shop.example.com/a b?response_type=code&client_id=x")).isFalse();
        assertThat(OAuthRequests.authorize(null)).isFalse();
        assertThat(OAuthRequests.authorize(" ")).isFalse();
    }
}
