package com.bifos.assistant.shared.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 모델 답에서 JSON 객체를 떼어 읽는 규칙을 본다. */
class ModelAnswerJsonTest {

    @Test
    @DisplayName("답 앞뒤에 글이나 코드 울타리가 붙어도 가장 바깥 객체를 읽는다")
    void readsOutermostObject() {
        assertThat(ModelAnswerJson.object("판단은 이렇다.\n```json\n{\"a\": {\"b\": 1}}\n```").orElseThrow().path("a").path("b").asInt()).isEqualTo(1);
    }


    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "모르겠다", "} {", "{\"a\": 1", "{a b}"})
    @DisplayName("답이 없거나 객체로 읽을 수 없으면 빈 값이다")
    void returnsEmptyForUnreadableAnswer(String answer) {
        assertThat(ModelAnswerJson.object(answer)).isEmpty();
    }
}
