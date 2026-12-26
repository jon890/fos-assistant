package com.bifos.assistant.context.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UnattendedInstructionsTest {

    @Test
    @DisplayName("열린 도구가 하나도 없으면 예약 작업의 글이 지금과 한 글자도 다르지 않다")
    void noOpenToolKeepsText() {
        assertThat(UnattendedInstructions.appendTo("앞 지침", true, List.of())).isEqualTo(UnattendedInstructions.appendTo("앞 지침", true));
        assertThat(UnattendedInstructions.appendTo(null, true, List.of())).isEqualTo(UnattendedInstructions.SECTION);
    }


    @Test
    @DisplayName("열린 도구가 있으면 그 이름과 부르는 기준을 보기만 하는 기준 뒤에 더하고, 허용은 사람만 켠다고 적는다")
    void openToolsAddRules() {
        String text = UnattendedInstructions.appendTo("앞 지침", true, List.of("mcp__gmail__trash_messages", "mcp__demo__move"));

        assertThat(text).startsWith("앞 지침\n\n" + UnattendedInstructions.SECTION)
            .contains("- `mcp__gmail__trash_messages`\n- `mcp__demo__move`", "허용은 사용자만 화면에서 켠다", "그 일을 할 일로 만들지 않고")
            .doesNotContain("%s");
    }


    @Test
    @DisplayName("사람과의 대화는 열린 도구를 주어도 글이 바뀌지 않는다")
    void attendedRunKeepsInstructions() {
        assertThat(UnattendedInstructions.appendTo("앞 지침", false, List.of("mcp__demo__move"))).isEqualTo("앞 지침");
    }
}
