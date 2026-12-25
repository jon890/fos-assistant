package com.bifos.assistant.chat.search.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PastExcerptTest {

    @Test
    @DisplayName("짧은 글은 그대로 주고, 긴 글은 질문이 가장 많이 맞은 자리 둘레를 양쪽 말줄임표와 함께 준다")
    void cutsAroundBestMatch() {
        String text = "식당 이야기. " + "가 나 ".repeat(200) + "바닷가 식당은 달빛식당이에요. " + "다 라 ".repeat(200);

        assertThat(PastExcerpt.around("짧은 글", "식당", 200)).isEqualTo("짧은 글");
        assertThat(PastExcerpt.around(text, "바닷가 식당", 200)).startsWith("…").endsWith("…").contains("바닷가 식당은 달빛식당").hasSize(202);
        assertThat(PastExcerpt.around(text, null, 200)).startsWith("식당 이야기").endsWith("…").hasSize(201);
    }


    @Test
    @DisplayName("이모지를 반으로 가르지 않는다")
    void keepsSurrogatePairs() {
        String text = "😀".repeat(300);

        assertThat(PastExcerpt.around(text, "식당", 199).replace("…", "").replace("😀", "")).isEmpty();
        assertThat(PastExcerpt.head(text, 199)).hasSize(198);
        assertThat(PastExcerpt.head(text, 0)).isEmpty();
    }
}
