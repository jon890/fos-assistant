package com.bifos.assistant.browser.login;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.OAuthRequests;
import com.bifos.assistant.browser.service.ServiceFixtures;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** OAuth 승인 요청 주소를 표준 인자로만 알아보는지 본다(docs/features/browser/in-chat-login/design.md 의 「PR9 비서 도구 거절」 의 탭 열기). */
@DisplayName("OAuth 승인 요청 주소 알아보기")
class OAuthRequestsTest {

    private static final String AUTHORIZE = "https://accounts.example.com/o/oauth2/auth?client_id=abc&response_type=code&scope=email";


    @Test
    @DisplayName("response_type 과 client_id 가 함께 있으면 승인 요청 주소이고, 이름이 인코딩돼 있거나 값이 없어도 같다")
    void bothParameters() {
        assertThat(OAuthRequests.authorize(AUTHORIZE)).isTrue();
        assertThat(OAuthRequests.authorize("https://id.example.net/authorize?response%5Ftype=code&client%5Fid=abc")).isTrue();
        assertThat(OAuthRequests.authorize("https://id.example.net/authorize?response_type&client_id")).isTrue();
    }


    @Test
    @DisplayName("URI 문법으로 읽지 못하는 글자(|, {x}, ^, 깨진 %)가 붙어도 브라우저는 열므로 승인 요청 주소로 본다")
    void oddCharactersStillCaught() {
        assertThat(OAuthRequests.authorize(AUTHORIZE + "|")).isTrue();
        assertThat(OAuthRequests.authorize(AUTHORIZE + "&x={x}")).isTrue();
        assertThat(OAuthRequests.authorize(AUTHORIZE + "^")).isTrue();
        assertThat(OAuthRequests.authorize(AUTHORIZE + "&state=%zz")).isTrue();
        assertThat(OAuthRequests.authorize("https://shop.example.com/a b?response_type=code&client_id=x")).isTrue();
    }


    @Test
    @DisplayName("PAR 방식(client_id 와 request_uri)과, 다른 인자 값 안에 한 번 인코딩해 넣은 승인 주소도 잡는다")
    void parAndNested() {
        assertThat(OAuthRequests.authorize("https://id.example.net/authorize?client_id=abc&request_uri=urn%3Aietf%3Aparams%3Aoauth%3Arequest_uri%3Ax"))
            .isTrue();
        assertThat(OAuthRequests.authorize("https://shop.example.com/login?continue=" + URLEncoder.encode(AUTHORIZE, StandardCharsets.UTF_8))).isTrue();
    }


    @Test
    @DisplayName("둘 가운데 하나만 있거나, 질의가 없거나, 조각(#) 안에만 있는 주소는 승인 요청 주소가 아니다")
    void otherwiseNot() {
        assertThat(OAuthRequests.authorize("https://shop.example.com/search?client_id=abc")).isFalse();
        assertThat(OAuthRequests.authorize("https://shop.example.com/cart?response_type=json")).isFalse();
        assertThat(OAuthRequests.authorize("https://shop.example.com/")).isFalse();
        assertThat(OAuthRequests.authorize("https://shop.example.com/page#?client_id=a&response_type=code")).isFalse();
        assertThat(OAuthRequests.authorize("https://shop.example.com/login?next=/cart")).isFalse();
        assertThat(OAuthRequests.authorize(null)).isFalse();
        assertThat(OAuthRequests.authorize(" ")).isFalse();
    }


    @Test
    @DisplayName("브라우저 서비스와 함께 쓰는 견본(oauth.json)의 주소마다 서비스의 판정과 같은 답을 낸다. 어긋나면 서버가 받은 여는 항목을 서비스가 끊거나 그 반대가 된다")
    void agreesWithServiceFixture() {
        JsonNode cases = ServiceFixtures.oauth().path("cases");

        assertThat(cases.size()).isPositive();
        for (JsonNode each : cases) {
            assertThat(OAuthRequests.authorize(each.path("url").asString())).as(each.path("url").asString()).isEqualTo(each.path("authorize").asBoolean());
        }
    }
}
