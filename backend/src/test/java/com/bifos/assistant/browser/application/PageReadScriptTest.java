package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.application.dto.PageRead;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 페이지가 만든 읽기 답에서 정한 칸만 정한 길이로 옮기는지 본다. */
class PageReadScriptTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("읽기 식은 상한을 채운 채로 실린다")
    void expressionHasLimits() {
        assertThat(PageReadScript.EXPRESSION)
            .doesNotContain("__MAX_")
            .contains("const MAX_TEXT = " + PageReadScript.MAX_TEXT + ";")
            .contains("const MAX_ELEMENTS = " + PageReadScript.MAX_ELEMENTS + ";")
            .contains("const MAX_HUMAN_EXTRA = " + PageReadScript.MAX_HUMAN_EXTRA + ";")
            .contains("const MAX_PAYMENT_EXTRA = " + PageReadScript.MAX_PAYMENT_EXTRA + ";")
            .contains("const MAX_REF = " + PageReadScript.MAX_REF + ";");
    }


    @Test
    @DisplayName("모르는 종류와 번호의 요소는 버리고, 모르는 까닭은 unclear 로 바꾸고, 정하지 않은 칸은 옮기지 않는다")
    void keepsOnlyKnownFields() {
        String label = "가".repeat(200);
        PageRead read = PageReadScript.parse(JSON.readTree("""
            {"result":{"value":{"title":"t","text":"본문","elements":[
            {"ref":"e1","kind":"button","label":"%s","human_only":true,"reason":"steal","value":"비밀"},
            {"ref":"e2","kind":"iframe","label":"x"},
            {"ref":"<script>","kind":"link","label":"y"}]}}}
            """.formatted(label)), "example.com");

        assertThat(read.elements()).hasSize(1);
        assertThat(read.elements().get(0))
            .containsEntry("ref", "e1")
            .containsEntry("reason", "unclear")
            .doesNotContainKey("value");
        assertThat((String)read.elements().get(0).get("label")).hasSize(80);
        assertThat(read.site()).isEqualTo("example.com");
    }


    @Test
    @DisplayName("본문이 상한보다 길면 자르고 잘렸다고 적는다")
    void clipsLongText() {
        PageRead read = PageReadScript.parse(JSON.readTree("{\"result\":{\"value\":{\"text\":\"" + "a".repeat(PageReadScript.MAX_TEXT + 5)
            + "\",\"elements\":[]}}}"), "example.com");

        assertThat(read.text()).hasSize(PageReadScript.MAX_TEXT);
        assertThat(read.textTruncated()).isTrue();
    }


    @Test
    @DisplayName("식이 예외로 끝나면 페이지 글을 싣지 않은 예외다")
    void failsWithoutPageText() {
        assertThatThrownBy(() -> PageReadScript.parse(JSON.readTree(
            "{\"result\":{\"type\":\"object\"},\"exceptionDetails\":{\"text\":\"비밀 본문\"}}"), "example.com"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("비밀");
    }


    @Test
    @DisplayName("승인 지문은 본문과 대상이 아닌 요소가 바뀌어도 같고, 대상 요소의 이름이나 주소나 문서가 바뀌면 달라진다. 편집기 요소를 옮긴다")
    void screenFollowsDocumentAndTargets() {
        String base = "{\"result\":{\"value\":{\"url\":\"%s\",\"document\":\"%s\",\"text\":\"%s\",\"elements\":["
            + "{\"ref\":\"e1\",\"kind\":\"editor\",\"label\":\"%s\"},{\"ref\":\"e2\",\"kind\":\"link\",\"label\":\"%s\"}]}}}";
        String url = "https://a.example.com/";
        List<String> target = List.of("e1");
        PageRead first = read(base.formatted(url, "100.5", "초안 하나", "본문", "소식 1"));

        assertThat(first.elements()).first().extracting(element -> element.get("kind")).isEqualTo("editor");
        assertThat(read(base.formatted(url, "100.5", "초안 하나 둘", "본문", "소식 2")).screen(target)).isEqualTo(first.screen(target));
        assertThat(read(base.formatted(url, "100.5", "초안 하나", "제목", "소식 1")).screen(target)).isNotEqualTo(first.screen(target));
        assertThat(read(base.formatted(url + "2", "100.5", "초안 하나", "본문", "소식 1")).screen(target)).isNotEqualTo(first.screen(target));
        assertThat(read(base.formatted(url, "200.5", "초안 하나", "본문", "소식 1")).screen(target)).isNotEqualTo(first.screen(target));
        assertThat(first.screen(List.of("e2"))).isNotEqualTo(first.screen(target));
    }


    @Test
    @DisplayName("요소 하나를 다루는 식은 그 요소의 번호, 할 일, 종류, 이름을 넣고 읽기 식은 명령 없이 돈다")
    void commandCarriesTarget() {
        assertThat(PageReadScript.EXPRESSION).endsWith("})(null)\n").doesNotContain("__COMMAND__");
        assertThat(PageReadScript.command("e3", "click", "button", "다음 \"단계\""))
            .contains("({\"ref\":\"e3\",\"op\":\"click\",\"kind\":\"button\",\"label\":\"다음 \\\"단계\\\"\"})");
        assertThat(PageReadScript.command("e4", "select", "select", "연도", Map.of("option", "2026")))
            .contains("\"label\":\"연도\",\"option\":\"2026\"})");
    }


    @Test
    @DisplayName("목적지가 막는 사이트이거나 공개 웹 주소가 아닌 링크는 사람만 할 요소로 바꾸고 목적지는 옮기지 않는다")
    void blocksLinksToBlockedSites() {
        PageRead read = PageReadScript.parse(JSON.readTree("""
            {"result":{"value":{"url":"https://a.example.com/","elements":[
            {"ref":"e1","kind":"link","label":"로그인","href":"https://accounts.google.com/"},
            {"ref":"e2","kind":"link","label":"스크립트","href":"javascript:void(0)"},
            {"ref":"e3","kind":"link","label":"다음 글","href":"https://a.example.com/2"}]}}}
            """), "a.example.com", url -> url.startsWith("https://a.example.com/"));

        assertThat(read.elements()).extracting(element -> element.get("human_only")).containsExactly(true, true, null);
        assertThat(read.elements().get(0)).containsEntry("reason", "blocked").doesNotContainKey("href");
        assertThat(read.elements().get(2)).doesNotContainKey("href");
    }


    @Test
    @DisplayName("요소가 상한을 넘으면 뒤쪽 요소는 버리되 사람만 할 요소는 정한 수까지 더 받고, 등록 단추가 많아도 구매 단추 몫은 남긴다")
    void keepsHumanOnlyPastLimit() {
        StringBuilder rows = new StringBuilder();
        for (int i = 1; i <= PageReadScript.MAX_ELEMENTS + 1; i++) {
            rows.append(row(i, "link", "메뉴 " + i, null));
        }
        int others = PageReadScript.MAX_HUMAN_EXTRA - PageReadScript.MAX_PAYMENT_EXTRA;
        for (int i = 0; i <= others; i++) {
            rows.append(row(500 + i, "button", "리뷰 등록", "publish"));
        }
        for (int i = 0; i <= PageReadScript.MAX_PAYMENT_EXTRA; i++) {
            rows.append(row(700 + i, "button", "구매하기", "payment"));
        }
        rows.append(row(900, "button", "장바구니", null));
        PageRead read = read("{\"result\":{\"value\":{\"elements_truncated\":true,\"elements\":[" + rows.substring(0, rows.length() - 1) + "]}}}");

        assertThat(read.elements()).hasSize(PageReadScript.MAX_ELEMENTS + PageReadScript.MAX_HUMAN_EXTRA);
        assertThat(read.element("e151")).isEmpty();
        assertThat(read.element("e900")).isEmpty();
        assertThat(read.element("e" + (500 + others - 1))).isPresent();
        assertThat(read.element("e" + (500 + others))).isEmpty();
        assertThat(read.element("e700")).hasValueSatisfying(element -> assertThat(element).containsEntry("human_only", true)
            .containsEntry("reason", "payment"));
        assertThat(read.element("e" + (700 + PageReadScript.MAX_PAYMENT_EXTRA - 1))).isPresent();
        assertThat(read.element("e" + (700 + PageReadScript.MAX_PAYMENT_EXTRA))).isEmpty();
        assertThat(read.elementsTruncated()).isTrue();
    }


    @Test
    @DisplayName("요소 번호는 정한 끝 번호까지 받고 그 뒤는 버린다")
    void acceptsRefsUpToLimit() {
        PageRead read = read("{\"result\":{\"value\":{\"elements\":[" + row(PageReadScript.MAX_REF, "link", "끝", null)
            + row(PageReadScript.MAX_REF + 1, "link", "넘침", null).replaceAll(",$", "") + "]}}}");

        assertThat(read.elements()).extracting(element -> element.get("label")).containsExactly("끝");
    }


    @Test
    @DisplayName("카드 없이 눌러도 되는 판정을 옮기고, 링크 목적지는 요소 표가 아닌 따로 둔 칸에만 담으며, 막는 링크와 사람 몫과 꺼진 요소는 판정을 잃는다")
    void keepsFreeClickAndHidesHref() {
        PageRead read = PageReadScript.parse(JSON.readTree("""
            {"result":{"value":{"url":"https://a.example.com/","elements":[
            {"ref":"e1","kind":"link","label":"다음 글","href":"https://a.example.com/2","free_click":true},
            {"ref":"e2","kind":"link","label":"로그인","href":"https://accounts.google.com/","free_click":true},
            {"ref":"e3","kind":"button","label":"더 보기","free_click":true},
            {"ref":"e4","kind":"button","label":"보내기","free_click":true,"human_only":true,"reason":"publish"},
            {"ref":"e5","kind":"button","label":"펼치기","free_click":true,"disabled":true},
            {"ref":"e6","kind":"input","label":"이름","free_click":true}]}}}
            """), "a.example.com", url -> url.startsWith("https://a.example.com/"));

        assertThat(read.elements()).extracting(element -> element.get("free_click")).containsExactly(true, null, true, null, null, null);
        assertThat(read.elements()).allSatisfy(element -> assertThat(element).doesNotContainKey("href"));
        assertThat(read.links()).containsExactly(Map.entry("e1", "https://a.example.com/2"));
    }


    @Test
    @DisplayName("켜짐 상태는 참과 거짓만 옮기고, 고르기 칸은 선택지를 칸마다 그리고 화면마다 정한 수까지만 옮긴다")
    void keepsTogglesAndOptions() {
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < PageReadScript.MAX_OPTIONS + 5; i++) {
            many.append(i == 0 ? "" : ",").append('"').append(2000 + i).append('"');
        }
        StringBuilder selects = new StringBuilder();
        for (int i = 3; i <= 7; i++) {
            selects.append(",{\"ref\":\"e").append(i).append("\",\"kind\":\"select\",\"label\":\"연도 ").append(i)
                .append("\",\"selected\":\"2001\",\"options\":[").append(many).append("]}");
        }
        PageRead read = read("{\"result\":{\"value\":{\"elements\":["
            + "{\"ref\":\"e1\",\"kind\":\"input\",\"label\":\"진행 중\",\"toggle\":true,\"checked\":true},"
            + "{\"ref\":\"e2\",\"kind\":\"button\",\"label\":\"알림\",\"toggle\":true,\"checked\":\"mixed\"}"
            + selects + "]}}}");

        assertThat(read.element("e1").orElseThrow()).containsEntry("toggle", true).containsEntry("checked", true);
        assertThat(read.element("e2").orElseThrow()).containsEntry("toggle", true).doesNotContainKey("checked");
        assertThat(read.element("e3").orElseThrow()).containsEntry("selected", "2001").containsEntry("options_truncated", true);
        assertThat((List<?>)read.element("e3").orElseThrow().get("options")).hasSize(PageReadScript.MAX_OPTIONS);
        assertThat((List<?>)read.element("e7").orElseThrow().get("options")).isEmpty();
        assertThat(read.element("e7").orElseThrow()).containsEntry("options_truncated", true);
    }


    @Test
    @DisplayName("켜고 끄는 대상의 승인 지문은 켜짐 상태를 담고, 다른 요소의 켜짐 상태와 고른 선택지는 담지 않는다")
    void screenCarriesTargetToggleOnly() {
        String base = "{\"result\":{\"value\":{\"document\":\"1\",\"elements\":["
            + "{\"ref\":\"e1\",\"kind\":\"button\",\"label\":\"알림\",\"toggle\":true,\"checked\":%s},"
            + "{\"ref\":\"e2\",\"kind\":\"input\",\"label\":\"진행 중\",\"toggle\":true,\"checked\":%s},"
            + "{\"ref\":\"e3\",\"kind\":\"button\",\"label\":\"담기\"},{\"ref\":\"e4\",\"kind\":\"button\",\"label\":\"담기\"}]}}}";
        PageRead on = read(base.formatted("true", "true"));

        assertThat(read(base.formatted("false", "true")).screen(List.of("e1"))).isNotEqualTo(on.screen(List.of("e1")));
        assertThat(read(base.formatted("true", "false")).screen(List.of("e1"))).isEqualTo(on.screen(List.of("e1")));
        assertThat(read(base.formatted("true", "false")).screen(List.of("e3"))).isEqualTo(on.screen(List.of("e3")));
    }


    @Test
    @DisplayName("앞 단계로 요소가 사라져 번호가 밀려도 이름이 하나뿐인 대상은 다시 찾고, 이름이 같은 대상은 목록이 바뀌면 찾지 않으며, 켜짐 상태가 바뀐 대상도 찾지 않는다")
    void locatesByName() {
        PageRead approved = read("{\"result\":{\"value\":{\"document\":\"1\",\"elements\":["
            + "{\"ref\":\"e1\",\"kind\":\"input\",\"label\":\"진행 중\",\"toggle\":true,\"checked\":false},"
            + "{\"ref\":\"e2\",\"kind\":\"select\",\"label\":\"종료 연도\"},"
            + "{\"ref\":\"e3\",\"kind\":\"button\",\"label\":\"담기\"},{\"ref\":\"e4\",\"kind\":\"button\",\"label\":\"담기\"},"
            + "{\"ref\":\"e5\",\"kind\":\"button\",\"label\":\"저장\"}]}}}");
        PageRead after = read("{\"result\":{\"value\":{\"document\":\"1\",\"elements\":["
            + "{\"ref\":\"e1\",\"kind\":\"input\",\"label\":\"진행 중\",\"toggle\":true,\"checked\":true},"
            + "{\"ref\":\"e2\",\"kind\":\"button\",\"label\":\"담기\"},{\"ref\":\"e3\",\"kind\":\"button\",\"label\":\"담기\"},"
            + "{\"ref\":\"e4\",\"kind\":\"button\",\"label\":\"저장\"}]}}}");

        assertThat(after.locate(approved, "e5")).contains("e4");
        assertThat(after.locate(approved, "e4")).isEmpty();
        assertThat(after.locate(approved, "e1")).isEmpty();
        assertThat(after.locate(approved, "e2")).isEmpty();
        assertThat(approved.locate(approved, "e4")).contains("e4");
    }


    private static String row(int ref, String kind, String label, String reason) {
        String human = reason == null ? "" : ",\"human_only\":true,\"reason\":\"" + reason + "\"";
        return "{\"ref\":\"e" + ref + "\",\"kind\":\"" + kind + "\",\"label\":\"" + label + "\"" + human + "},";
    }


    private static PageRead read(String answer) {
        return PageReadScript.parse(JSON.readTree(answer), "a.example.com");
    }
}
