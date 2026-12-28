package com.bifos.assistant.browser.simpleauth.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.simpleauth.application.service.ModelScreenText;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("모델에 보내는 화면 글에서 넣은 본인 정보를 가린다")
class ModelScreenTextTest {

    private static final Long OWNER = 7L;
    private static final String MASK = "[입력한 값]";
    private final HeldIdentities held = new HeldIdentities(Clock.fixed(Instant.parse("2026-12-27T00:00:00Z"), ZoneOffset.UTC));
    private final ModelScreenText screens = new ModelScreenText(held);


    private void holdAll() {
        held.hold(OWNER, SimpleAuthsTest.values("name", "가짜이름", "birth", "19900101", "rrn_back", "2345678", "phone", "01012345678"));
    }


    @Test
    @DisplayName("도구 결과의 JSON 은 값마다 가려 모양을 지키고, 넣은 적이 없는 사용자의 글은 그대로 둔다")
    void masksInsideJson() {
        String text = "앞 글 {\"page_text\":\"가짜이름 님\",\"elements\":[{\"ref\":\"e1\",\"label\":\"가짜이름\"}]} 끝";
        held.hold(OWNER, SimpleAuthsTest.values("name", "가짜이름"));

        assertThat(screens.result(OWNER, text)).isEqualTo("앞 글 {\"page_text\":\"[입력한 값] 님\",\"elements\":[{\"ref\":\"e1\",\"label\":\"[입력한 값]\"}]} 끝");
        assertThat(screens.result(8L, text)).isEqualTo(text);
    }


    @Test
    @DisplayName("한 글자 성별 선택지는 인증한 호스트의 독립된 글자만 가린다")
    void scopesGenderChoicesToAuthenticationHost() {
        String authHost = "auth.example.test";
        String anotherHost = "shop.example.test";
        String text = "남은 금액과 여성용 상품, 성별 여. 항목 여2 A여";
        held.hold(OWNER, SimpleAuthsTest.values("gender", "FEMALE"), authHost, List.of("남", "여"));

        assertThat(screens.text(OWNER, anotherHost, text)).isEqualTo(text);
        assertThat(screens.text(OWNER, text)).isEqualTo(text);
        String masked = "남은 금액과 여성용 상품, 성별 " + MASK + ". 항목 여2 A여";
        assertThat(screens.part(OWNER, authHost, "", text, "")).isEqualTo(masked);
        assertThat(screens.result(OWNER, "{\"site\":\"auth.example.test\",\"page_text\":\"" + text + "\"}"))
            .contains(masked);
        assertThat(screens.result(OWNER, "{\"site\":\"shop.example.test\",\"page_text\":\"" + text + "\"}"))
            .contains(text);
    }


    @ParameterizedTest(name = "{0}")
    @DisplayName("사이트가 구분 기호나 나라 번호를 넣거나 다른 값을 붙여 되보인 값을 가린다")
    @ValueSource(strings = {"01012345678", "010-1234-5678", "010\n1234\n5678", "+82 10-1234-5678", "+821012345678", "0082 1012345678", "***-1234-5678", "1234-5678",
        "19900101", "900101", "1990년 1월 1", "90.01.01", "900101-2345678", "9001012345678", "19900101-2345678", "가짜이름", "가 짜 이 름", "2345678"})
    void masksEchoes(String written) {
        holdAll();

        assertThat(screens.text(OWNER, "안내 " + written + " 님").replace(MASK, "")).matches("안내 [-+*82 0]* 님").doesNotContain("0101");
    }


    @Test
    @DisplayName("뒷자리를 가려 적은 주민등록번호의 앞자리도 가린다")
    void masksHalfHiddenNumber() {
        holdAll();

        assertThat(screens.text(OWNER, "9001012****** 900101-2******")).isEqualTo(MASK + "2****** " + MASK + "-2******");
    }


    @ParameterizedTest(name = "{0}")
    @DisplayName("금액과 다른 번호의 가운데는 넣은 값과 숫자가 같아도 그대로 둔다")
    @ValueSource(strings = {"1,012,345,678원", "합계 12,345,678", "900,101원", "12345678원", "₩900101", "19,900,101", "2,345,678원", "운송장 6010123456789",
        "운송장 501012345678", "주문 1234567890012345678", "카드 0000-1234-5678-9999", "90010155", "123456789", "합계,900,101, 배송비 3,000", "2026-01-01 01:01"})
    void keepsAmountsAndOtherNumbers(String text) {
        holdAll();
        String longer = "가".repeat(90) + " " + text;

        assertThat(screens.text(OWNER, text)).isEqualTo(text);
        assertThat(screens.text(OWNER, longer)).isEqualTo(longer);
    }


    @Test
    @DisplayName("주소에서 퍼센트로 바뀐 값은 그 자리만 가리고 나머지 주소는 그대로 둔다")
    void masksEncodedAddress() {
        holdAll();
        String utf = URLEncoder.encode("가짜이름", StandardCharsets.UTF_8);
        String old = URLEncoder.encode("가짜이름", Charset.forName("MS949"));
        String rest = "&next=%2Forder%3Fid%3D7&tail=%ZZ%";

        for (String value : List.of(utf, old, URLEncoder.encode(utf, StandardCharsets.UTF_8), "010%2D1234%2D5678", "%30%31%30%31%32%33%34%35%36%37%38", "1990%2F01%2F01")) {
            String json = "{\"url\":\"https://a.example/done?v=" + value + rest + "\"}";
            assertThat(screens.result(OWNER, json)).as(value).isEqualTo("{\"url\":\"https://a.example/done?v=" + MASK + rest + "\"}");
        }
        assertThat(screens.result(OWNER, "{\"url\":\"https://a.example/%EA%B0%80%EB%B0%A9\"}")).contains("%EA%B0%80%EB%B0%A9");
    }


    @Test
    @DisplayName("나눠 읽은 글의 경계에 걸린 값은 두 조각에서 모두 가린다")
    void masksValueAcrossParts() {
        holdAll();
        String whole = "가".repeat(100) + " 010-1234-5678 가짜이름 끝 1,234원";

        for (int at = 95; at < whole.length(); at++) {
            String first = whole.substring(0, at);
            String second = whole.substring(at);
            String shown = screens.part(OWNER, "", first, second) + "|" + screens.part(OWNER, first, second, "");
            assertThat(shown).as("%d", at).doesNotContain("010", "5678", "12-", "가짜", "짜이", "이름").contains("원");
        }
        assertThat(screens.part(OWNER, "앞 ", "1,234원 ", "뒤")).isEqualTo("1,234원 ");
    }


    @Test
    @DisplayName("글의 끝에서 끊긴 값은 가리고, 긴 주소의 끝 번호는 그대로 둔다")
    void keepsTailOfLongAddress() {
        held.hold(OWNER, SimpleAuthsTest.values("phone", "01012345678"));
        String url = "https://shop.example.com/" + "a".repeat(80) + "/101";
        String label = "가".repeat(80) + " ";

        assertThat(screens.result(OWNER, "{\"url\":\"" + url + "\",\"href\":\"" + url + "\",\"destination\":\"" + url + "\",\"label\":\"" + label + "010123\"}"))
            .isEqualTo("{\"url\":\"" + url + "\",\"href\":\"" + url + "\",\"destination\":\"" + url + "\",\"label\":\"" + label + "[입력한 값]\"}");
        assertThat(screens.result(OWNER, "{\"url\":\"" + url + "2345678\"}")).doesNotContain("12345678");
    }


    @Test
    @DisplayName("다시 넣은 값도 앞의 값과 함께 가린다")
    void keepsEarlierValues() {
        held.hold(OWNER, SimpleAuthsTest.values("phone", "01000001234"));
        held.hold(OWNER, SimpleAuthsTest.values("phone", "01000005678"));
        held.hold(OWNER, SimpleAuthsTest.values("phone", "01000005678"));

        assertThat(held.of(OWNER)).as("같은 값은 한 벌만 둔다").hasSize(2);
        assertThat(screens.text(OWNER, "010-0000-1234 010-0000-5678")).isEqualTo("[입력한 값] [입력한 값]");
    }
}
