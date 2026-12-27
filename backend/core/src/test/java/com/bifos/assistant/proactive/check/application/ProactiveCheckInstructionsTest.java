package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.proactive.check.application.dto.CheckResultRead;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 살펴보기 지시가 새로 알릴 것을 모델이 정하게 하는지 본다. */
class ProactiveCheckInstructionsTest {

    private static final InstructionSet SET = InstructionTestSupport.sets().current();


    @Test
    @DisplayName("살펴보기 지시는 새로 알릴 것을 모델이 정하게 하고, 이미 알린 것과 유효하지 않은 것과 이미 챙기는 일을 거르는 기준을 준다. 신선도 칸은 받지 않는다")
    void checkLetsModelChooseWhatIsNew() {
        String rules = ProactiveCheckInstructions.event(SET, true);

        assertThat(rules).contains("무엇을 새로 알릴지는 네가 정한다", "입력의 지금 시각과 견준다", "「최근 보고에서 알린 것」", "「열린 할 일」");
        assertThat(rules).doesNotContain("freshness", "CLOSED", "STALE");
    }


    @Test
    @DisplayName("살펴보기 지시의 제안 예시는 서버 해석으로 읽혀 카드에 필요한 칸이 모두 있다")
    void suggestionExampleParses() {
        String rules = ProactiveCheckInstructions.wake(SET, true);
        String example = rules.substring(rules.lastIndexOf('\n') + 1);
        CheckResultRead read = new CheckResultParser().read("<fos-check-result>{\"version\":3,\"outcome\":\"NOTHING_NEW\",\"suggestions\":["
            + example + "]}</fos-check-result>");

        assertThat(rules).endsWith("꼴을 보이는 가상의 예:\n" + example);
        assertThat(read.block().suggestions()).singleElement().satisfies(suggestion -> assertThat(suggestion.text().problem()).isEmpty());
    }
}
