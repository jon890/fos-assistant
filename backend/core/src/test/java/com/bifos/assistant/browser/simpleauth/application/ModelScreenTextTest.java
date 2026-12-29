package com.bifos.assistant.browser.simpleauth.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.simpleauth.application.service.ModelScreenText;
import java.net.URLEncoder;
import tools.jackson.databind.json.JsonMapper;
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


    @ParameterizedTest
    @ValueSource(strings = {"button", "radio", "select"})
    @DisplayName("최근 인증한 호스트를 다시 읽을 때 순서가 바뀐 두 선택지의 이름은 남기고 현재 선택 상태는 가린다")
    void showsBothChoiceNamesWithoutTheirState(String shape) {
        String host = "auth.example.test";
        held.hold(OWNER, SimpleAuthsTest.values("gender", "FEMALE"), host, List.of("남성", "여성"));
        String elements = "select".equals(shape)
            ? """
                [{"ref":"e2","kind":"select","label":"성별","options":["고르기","여성","남성"],"selected":"여성","disabled":true,"pressable":false}]
                """
            : """
                [{"ref":"e2","kind":"button","label":"여성","pressed":true,"disabled":true,"pressable":false},
                 {"ref":"e3","kind":"button","label":"남성","pressed":false,"pressable":true}]
                """;
        if ("radio".equals(shape)) {
            elements = elements.replace("\"kind\":\"button\"", "\"kind\":\"input\",\"radio\":true").replace("\"pressed\"", "\"checked\"");
        }
        var json = JsonMapper.builder().build();
        var result = json.readTree(screens.result(OWNER, "{\"site\":\"" + host + "\",\"elements\":" + elements + ",\"page_text\":\"선택한 성별 여성\"}"));
        var first = result.path("elements").get(0);
        if ("select".equals(shape)) {
            assertThat(first.path("options").valueStream().map(option -> option.asString())).containsExactlyInAnyOrder("여성", "남성");
        } else {
            assertThat(first.path("label").asString()).isEqualTo("여성");
            assertThat(result.path("elements").get(1).path("label").asString()).isEqualTo("남성");
        }
        for (var row : result.path("elements")) {
            assertThat(row.path("value_withheld").asBoolean()).isTrue();
            assertThat(row.propertyNames()).doesNotContain("selected", "pressed", "checked", "disabled", "pressable");
        }
        assertThat(result.path("page_text").asString()).isEqualTo("선택한 성별 " + MASK);
    }


    @Test
    @DisplayName("인증한 호스트에 한 선택지의 이름과 선택 표시만 나타나면 둘 다 가린다")
    void masksChangedOrUnpairedChoiceNames() {
        held.hold(OWNER, SimpleAuthsTest.values("gender", "FEMALE"), "auth.example.test", List.of("남성", "여성"));
        String result = screens.result(OWNER, """
            {"site":"auth.example.test","elements":[{"ref":"e1","kind":"button","label":"여성 선택됨","disabled":true},
            {"ref":"e2","kind":"button","label":"남성"}],"page_text":"여성 선택됨"}
            """);
        assertThat(result).doesNotContain("여성", "남성", "선택됨", "disabled").contains(MASK);
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"✓ %s", "선택됨 %s", "%s 선택됨", "%s선택됨", "선택%s", "%s"})
    @DisplayName("선택 표시가 앞이나 뒤에 붙거나 띄어쓰기 없이 붙어도, 어느 쪽을 골랐는지에 따라 비서가 받는 글이 달라지지 않는다")
    void answersTheSameForEitherChoice(String chosen) {
        String host = "auth.example.test";
        for (List<String> pair : List.of(List.of("남성", "여성"), List.of("남", "여"), List.of("Male", "Female"))) {
            held.hold(OWNER, SimpleAuthsTest.values("gender", "FEMALE"), host, pair);
            for (String shape : List.of("button", "radio", "select", "expanded")) {
                String first = screens.result(OWNER, page(host, shape, chosen.formatted(pair.getFirst()), pair.getLast(), 0));
                String second = screens.result(OWNER, page(host, shape, pair.getFirst(), chosen.formatted(pair.getLast()), 1));

                assertThat(first).as("%s %s", pair, shape).isEqualTo(second).contains("value_withheld").doesNotContain("선택됨", "✓", "disabled", "checked", "expanded");
            }
        }
    }


    /** 고른 쪽만 이름과 상태가 다른 화면이다. 본문은 화면 도구처럼 이름을 먼저 가려 둔다. */
    private String page(String host, String shape, String male, String female, int chosen) {
        String elements = "select".equals(shape)
            ? """
                {"ref":"e1","kind":"select","label":"성별 %s","options":["%s","%s"],"selected":"%s"}
                """.formatted(chosen == 0 ? male : female, male, female, chosen == 0 ? male : female)
            : """
                {"ref":"e1","kind":"button","label":"%s"%s},{"ref":"e2","kind":"button","label":"%s"%s}
                """.formatted(male, chosen == 0 ? ",\"disabled\":true" : "", female, chosen == 1 ? ",\"disabled\":true" : "");
        if ("radio".equals(shape)) {
            elements = elements.replace("\"kind\":\"button\"", "\"kind\":\"input\",\"radio\":true").replace("disabled", "checked");
        }
        if ("expanded".equals(shape)) {
            elements = elements.replace("disabled", "expanded");
        }
        String text = screens.part(OWNER, host, "", male.replace(" ", "\n") + "\n" + female.replace(" ", "\n"), "").replace("\n", "\\n");
        return "{\"site\":\"" + host + "\",\"elements\":[" + elements.strip() + "],\"page_text\":\"" + text + "\"}";
    }


    @Test
    @DisplayName("성별 선택지가 한 글자여도 그 글자로 시작하는 지역 목록과 다른 단추는 이름과 상태를 그대로 준다")
    void keepsOtherControlsStartingWithTheSameLetter() {
        held.hold(OWNER, SimpleAuthsTest.values("gender", "FEMALE"), "auth.example.test", List.of("남", "여"));
        String passport = "{\"ref\":\"e2\",\"kind\":\"button\",\"label\":\"여권 발급\",\"disabled\":true}";
        String others = "{\"ref\":\"e1\",\"kind\":\"select\",\"label\":\"지역\",\"options\":[\"남구\",\"동구\"],\"selected\":\"남구\"}";
        String choices = "{\"ref\":\"e3\",\"kind\":\"button\",\"label\":\"✓ 남\"},{\"ref\":\"e4\",\"kind\":\"button\",\"label\":\"여\"}";

        String alone = "{\"site\":\"auth.example.test\",\"elements\":[" + others + "," + passport + "]}";
        assertThat(screens.result(OWNER, alone)).isEqualTo(alone);
        assertThat(screens.result(OWNER, "{\"site\":\"auth.example.test\",\"elements\":[" + others + "," + passport + "," + choices + "]}"))
            .contains(others, passport).doesNotContain("✓");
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
