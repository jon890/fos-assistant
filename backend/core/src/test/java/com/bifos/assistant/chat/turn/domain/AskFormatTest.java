package com.bifos.assistant.chat.turn.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.shared.util.Sha256;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AskFormatTest {

    private static final InstructionSet SET = InstructionTestSupport.sets().current();
    private static final String GUIDE = "# 사용자에게 물을 때\n\n" + SET.body(InstructionCatalog.ASK_FORMAT);


    @Test
    @DisplayName("안내는 선택지의 이모지와 추천 속성을 알린다")
    void guideAnnouncesEmojiAndRecommended() {
        // 웹 파서(web/src/lib/ask.ts)가 읽는 두 속성이다. 안내에서 빠지면 에이전트가 붙이지 않아 카드 모양이 바뀌지 않는다.
        assertThat(GUIDE)
            .contains("emoji=\"")
            .contains("recommended=\"true\"")
            .contains("화면이 선택지 모양을 정한다");
    }


    @Test
    @DisplayName("빈 지시에는 안내만 두고 있는 지시에는 빈 줄 뒤에 붙인다")
    void appendsGuideAfterBlankLine() {
        assertThat(AskFormat.appendTo(null, SET)).isEqualTo(GUIDE);
        assertThat(AskFormat.appendTo("  ", SET)).isEqualTo(GUIDE);
        assertThat(AskFormat.appendTo("앞 지시", SET)).isEqualTo("앞 지시\n\n" + GUIDE);
        assertThat(Sha256.hex(AskFormat.appendTo(null, SET))).isEqualTo("3391e949df2109f16778ced27f53700055d5fe40c3d5f3a87a7594e410b3a8ff");
    }
}
