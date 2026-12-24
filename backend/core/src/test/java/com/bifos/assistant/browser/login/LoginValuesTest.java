package com.bifos.assistant.browser.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("로그인 카드 본문 읽기")
class LoginValuesTest {

    private static final String SECRET = "fos-test-secret-Lq2";


    private static LoginValues read(String json) {
        return LoginValues.read(json.getBytes(StandardCharsets.UTF_8));
    }


    @Test
    @DisplayName("아는 칸을 UTF-8 바이트로 꺼내고 문자열 표시에 값을 내지 않는다")
    void readsKnownFields() {
        LoginValues values = read("{\"username\":\"사용자\",\"password\":\"" + SECRET + "\"}");

        assertThat(values.fields()).containsExactlyInAnyOrder("username", "password");
        assertThat(new String(values.get("username").orElseThrow(), StandardCharsets.UTF_8)).isEqualTo("사용자");
        assertThat(values.toString()).doesNotContain(SECRET);
        values.wipe();
        assertThat(values.get("password").orElseThrow()).containsOnly((byte)0);
    }


    @Test
    @DisplayName("보안 질문의 답과 그림 글자도 아는 칸으로 받는다")
    void readsAnswerAndCaptcha() {
        LoginValues values = read("{\"answer\":\"초등학교\",\"captcha\":\"XK3P9\"}");

        assertThat(values.fields()).containsExactlyInAnyOrder("answer", "captcha");
        assertThat(new String(values.get("answer").orElseThrow(), StandardCharsets.UTF_8)).isEqualTo("초등학교");
    }


    @Test
    @DisplayName("카드 본문의 사이트는 사이트에 넣는 칸과 따로 꺼내고, 없으면 빈 값이다")
    void readsShownSiteApartFromFields() {
        LoginValues sent = LoginValues.readCard(("{\"site\":\"example.com\",\"password\":\"" + SECRET + "\"}").getBytes(StandardCharsets.UTF_8));
        LoginValues before = LoginValues.readCard("{\"code\":\"123456\"}".getBytes(StandardCharsets.UTF_8));

        assertThat(sent.shownSite()).contains("example.com");
        assertThat(sent.fields()).containsExactly("password");
        assertThat(before.shownSite()).isEmpty();
        assertThat(before.fields()).containsExactly("code");
    }


    @Test
    @DisplayName("카드 본문의 사이트가 비었거나 도메인보다 길면 거절하고, 제출 감지가 받은 값에는 사이트를 받지 않는다")
    void rejectsMalformedShownSite() {
        for (String site : new String[] {"", "a".repeat(254)}) {
            byte[] body = ("{\"site\":\"" + site + "\",\"password\":\"" + SECRET + "\"}").getBytes(StandardCharsets.UTF_8);
            assertThatThrownBy(() -> LoginValues.readCard(body)).isInstanceOfSatisfying(ApiException.class, ex -> {
                assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                assertThat(ex.getMessage()).doesNotContain(SECRET);
            });
        }
        assertThatThrownBy(() -> read("{\"site\":\"example.com\",\"password\":\"" + SECRET + "\"}")).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("모르는 칸, 글이 아닌 값, 같은 칸 두 번, 배열, 상한을 넘는 값은 거절하고 메시지에 본문 조각이 없다")
    void rejectsMalformedBodies() {
        for (String body : new String[] {
            "{\"username\":\"a\",\"token\":\"" + SECRET + "\"}",
            "{\"password\":1}",
            "{\"password\":\"" + SECRET + "\",\"password\":\"b\"}",
            "[\"" + SECRET + "\"]",
            "{\"password\":\"" + SECRET + "\"} {}",
            "{\"password\":\"" + "가".repeat(200) + SECRET + "\"}",
            "{\"password\":\"" + SECRET}) {
            assertThatThrownBy(() -> read(body)).as(body)
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(ex.getMessage()).doesNotContain(SECRET);
                    assertThat(String.valueOf(ex.getCause())).doesNotContain(SECRET);
                });
        }
    }
}
