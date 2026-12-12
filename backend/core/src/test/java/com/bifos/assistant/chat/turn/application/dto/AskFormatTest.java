package com.bifos.assistant.chat.turn.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AskFormatTest {

    @Test
    @DisplayName("안내는 선택지의 이모지와 추천 속성을 알린다")
    void guideAnnouncesEmojiAndRecommended() {
        // 웹 파서(web/src/lib/ask.ts)가 읽는 두 속성이다. 안내에서 빠지면 에이전트가 붙이지 않아 카드 모양이 바뀌지 않는다.
        assertThat(AskFormat.GUIDE)
            .contains("emoji=\"")
            .contains("recommended=\"true\"")
            .contains("화면이 선택지 모양을 정한다");
    }


    @Test
    @DisplayName("빈 지시에는 안내만 두고 있는 지시에는 빈 줄 뒤에 붙인다")
    void appendsGuideAfterBlankLine() {
        assertThat(AskFormat.appendTo(null)).isEqualTo(AskFormat.GUIDE);
        assertThat(AskFormat.appendTo("  ")).isEqualTo(AskFormat.GUIDE);
        assertThat(AskFormat.appendTo("앞 지시")).isEqualTo("앞 지시\n\n" + AskFormat.GUIDE);
    }
}
