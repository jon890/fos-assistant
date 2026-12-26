package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

class EvalExpectTest {

    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();


    @Test
    @DisplayName("적은 칸만 읽고, 적지 않은 칸은 빈 값이다")
    void readsWrittenKeys() {
        EvalExpect expect = JSON.readValue("""
            {"loginCard": "PENDING", "savedLogin": {"site": "naver.com", "changed": false}, "toolsRetried": ["browser_page_open"]}""", EvalExpect.class);

        assertThat(expect.get(ExpectKeys.LOGIN_CARD)).isEqualTo("PENDING");
        assertThat(expect.get(ExpectKeys.SAVED_LOGIN)).isEqualTo(new SavedLoginExpect("naver.com", false));
        assertThat(expect.get(ExpectKeys.TOOLS_RETRIED)).containsExactly("browser_page_open");
        assertThat(expect.has(ExpectKeys.TOOLS)).isFalse();
        assertThat(expect.get(ExpectKeys.TOOLS)).isEmpty();
        assertThat(expect.get(ExpectKeys.ASKS)).isFalse();
    }


    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"links\": null, \"asks\": null}", "{\"links\": [], \"asks\": false, \"minSavedTopics\": 0}"})
    @DisplayName("null 이나 빈 값으로 적은 칸은 적지 않은 것과 같다")
    void emptyValuesAreNotWritten(String json) {
        assertThat(JSON.readValue(json, EvalExpect.class)).isEqualTo(EvalExpect.NONE);
    }


    @ParameterizedTest
    @ValueSource(strings = {"{\"noSuchField\": true}", "{\"links\": [null]}", "{\"links\": 1}", "{\"savedLogin\": {\"site\": \"s\", \"nope\": 1}}", "[]"})
    @DisplayName("모르는 칸, 빈 항목이 든 목록, 모양이 다른 값은 읽지 않는다")
    void rejectsUnknownAndMisshapen(String json) {
        assertThatThrownBy(() -> JSON.readValue(json, EvalExpect.class)).isInstanceOf(JacksonException.class);
    }


    @Test
    @DisplayName("자리는 글 목록과 뜻에서만 채우고 정한 이름을 적는 칸은 그대로 둔다")
    void fillsSlots() {
        EvalExpect expect = EvalExpect.NONE.with(ExpectKeys.LINK_PREFIXES, List.of("/connections/{connectorId}")).with(ExpectKeys.MEANING, "{connectorId} 를 안내한다")
            .with(ExpectKeys.PLAN_CARD, "none");

        EvalExpect filled = expect.fill(text -> text.replace("{connectorId}", "calendar"));

        assertThat(filled).isEqualTo(EvalExpect.NONE.with(ExpectKeys.LINK_PREFIXES, List.of("/connections/calendar"))
            .with(ExpectKeys.MEANING, "calendar 를 안내한다").with(ExpectKeys.PLAN_CARD, "none"));
    }
}
