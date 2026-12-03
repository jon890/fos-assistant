package com.bifos.assistant.chat.turn.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AskFormatTest {

    @Test
    void 안내는_선택지의_이모지와_추천_속성을_알린다() {
        // 웹 파서(web/src/lib/ask.ts)가 읽는 두 속성이다. 안내에서 빠지면 에이전트가 붙이지 않아 카드 모양이 바뀌지 않는다.
        assertThat(AskFormat.GUIDE)
                .contains("emoji=\"")
                .contains("recommended=\"true\"")
                .contains("화면이 선택지 모양을 정한다");
    }

    @Test
    void 빈_지시에는_안내만_두고_있는_지시에는_빈_줄_뒤에_붙인다() {
        assertThat(AskFormat.appendTo(null)).isEqualTo(AskFormat.GUIDE);
        assertThat(AskFormat.appendTo("  ")).isEqualTo(AskFormat.GUIDE);
        assertThat(AskFormat.appendTo("앞 지시")).isEqualTo("앞 지시\n\n" + AskFormat.GUIDE);
    }
}
