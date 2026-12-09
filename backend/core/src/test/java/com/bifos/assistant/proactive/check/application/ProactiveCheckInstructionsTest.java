package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 아침 브리핑 지시가 새 소식을 다음 일로 잇는 질문을 쓰기로 바꾸지 않는지 본다. */
class ProactiveCheckInstructionsTest {

    @Test
    @DisplayName("새 소식이 사용자가 정해야 다음으로 이어지면 그 항목의 note에 한 번 묻거나 제안하고, 이미 묻는 일은 다시 묻지 않는다")
    void briefingAsksOnceInTheItemNote() {
        String rules = ProactiveCheckInstructions.briefing(BriefingContext.EMPTY);

        assertThat(rules).contains("그 항목의 note에 할지 한 번 묻거나 제안한다");
        assertThat(rules).contains("이미 묻고 있는 일과 같으면 다시 묻지 않는다");
        assertThat(rules).contains("쓰기는 하지 않는다");
        assertThat(rules).contains("이름과 note 에 마크다운을 넣지 않는다");
        assertThat(rules).contains("확인한 글의 주소는 그 항목의 href 에 둔다");
        assertThat(rules).doesNotContain("사용자에게 권하는 한 줄로 남긴다");
    }
}
