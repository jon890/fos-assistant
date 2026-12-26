package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AnswerCheckItemTest {

    @Test
    @DisplayName("모르는 이름이거나 이 칸을 읽지 않는 묶음에 적으면 거절한다")
    void onlyForAnswerQuality() {
        AnswerCheckItem item = new AnswerCheckItem();
        var question = ExpectSamples.plain(EvalExpect.NONE);

        assertThat(item.problem("nope")).isEqualTo("has an unsupported check nope");
        assertThat(item.problem(AnswerCheck.SOURCES)).isNull();
        assertThat(item.misplaced(AnswerCheck.SOURCES, question, ExpectSamples.RATIO)).isEqualTo("has an unsupported check sources");
        assertThat(item.misplaced(AnswerCheck.SOURCES, question, ExpectSamples.ANSWER_QUALITY)).isNull();
    }
}
