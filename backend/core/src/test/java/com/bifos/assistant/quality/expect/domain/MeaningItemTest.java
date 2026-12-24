package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MeaningItemTest {

    @Test
    @DisplayName("빈 뜻이거나 이 칸을 읽지 않는 답변 품질 묶음에 적으면 거절한다")
    void rejectsBlankAndAnswerQuality() {
        MeaningItem item = new MeaningItem();
        var question = ExpectSamples.plain(EvalExpect.NONE);

        assertThat(item.problem(" ")).isEqualTo("has an unsupported meaning");
        assertThat(item.problem("예산을 묻는다")).isNull();
        assertThat(item.misplaced("예산을 묻는다", question, ExpectSamples.ANSWER_QUALITY)).isEqualTo("has an unsupported meaning");
        assertThat(item.misplaced("예산을 묻는다", question, ExpectSamples.RATIO)).isNull();
    }
}
