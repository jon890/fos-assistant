package com.bifos.assistant.chat.conversation.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SuggestionStartTextTest {

    @Test
    @DisplayName("비서의 제안으로 시작한 글은 머리와 근거를 떼고 목표 글부터 남긴다")
    void dropsHeadAndEvidence() {
        assertThat(SuggestionStartText.withoutHead("비서의 제안\n교환 기한이 금요일이에요\n\n교환 방법을 확인해 줘\n\n이렇게 해 줘\n1) 조건 보기"))
            .isEqualTo("교환 방법을 확인해 줘\n\n이렇게 해 줘\n1) 조건 보기");
    }


    @ParameterizedTest
    @ValueSource(strings = {"교환 방법을 확인해 줘", "비서의 제안", "비서의 제안\n근거\n목표", "비서의 제안\n \n\n목표", "비서의 제안\n근거\n\n ", "앞글\n비서의 제안\n근거\n\n목표"})
    @DisplayName("머리, 근거, 빈 줄, 목표 글의 꼴이 아니면 글을 그대로 둔다")
    void keepsOtherTexts(String text) {
        assertThat(SuggestionStartText.withoutHead(text)).isEqualTo(text);
    }
}
