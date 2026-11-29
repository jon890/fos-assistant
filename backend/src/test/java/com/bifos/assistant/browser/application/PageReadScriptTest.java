package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.application.dto.PageRead;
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
            .contains("const MAX_ELEMENTS = " + PageReadScript.MAX_ELEMENTS + ";");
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
    @DisplayName("화면 지문은 본문이 바뀌어도 같고 요소 이름이 바뀌면 달라진다. 편집기 요소를 옮긴다")
    void screenFollowsElementsOnly() {
        String base = "{\"result\":{\"value\":{\"url\":\"https://a.example.com/\",\"text\":\"%s\",\"elements\":["
            + "{\"ref\":\"e1\",\"kind\":\"editor\",\"label\":\"%s\"}]}}}";
        PageRead first = PageReadScript.parse(JSON.readTree(base.formatted("초안 하나", "본문")), "a.example.com");
        PageRead typed = PageReadScript.parse(JSON.readTree(base.formatted("초안 하나 둘", "본문")), "a.example.com");
        PageRead renamed = PageReadScript.parse(JSON.readTree(base.formatted("초안 하나", "제목")), "a.example.com");

        assertThat(first.elements()).singleElement().extracting(element -> element.get("kind")).isEqualTo("editor");
        assertThat(typed.screen()).isEqualTo(first.screen());
        assertThat(renamed.screen()).isNotEqualTo(first.screen());
    }


    @Test
    @DisplayName("요소 하나를 다루는 식은 그 요소의 번호, 할 일, 종류, 이름을 넣고 읽기 식은 명령 없이 돈다")
    void commandCarriesTarget() {
        assertThat(PageReadScript.EXPRESSION).endsWith("})(null)\n").doesNotContain("__COMMAND__");
        assertThat(PageReadScript.command("e3", "click", "button", "다음 \"단계\""))
            .contains("({\"ref\":\"e3\",\"op\":\"click\",\"kind\":\"button\",\"label\":\"다음 \\\"단계\\\"\"})");
    }
}
