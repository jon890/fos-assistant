package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.domain.SuggestionBlock;
import java.util.Set;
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


    @Test
    @DisplayName("제안 지시의 예시 블록은 서버 해석으로 읽혀 카드가 남는다. 예시가 옛 꼴이면 모델이 따라 써 모든 카드가 버려진다")
    void suggestExampleBlockParses() {
        String rules = ProactiveCheckInstructions.TASK_SUGGEST_RULES;

        SuggestionBlock.Read read = SuggestionBlock.read(rules, Set.of("life"));

        assertThat(read.invalid()).isNull();
        assertThat(read.dropped()).isEmpty();
        assertThat(read.cards()).singleElement().satisfies(card -> {
            assertThat(card.evidence()).isNotBlank();
            assertThat(card.readIds()).isNotEmpty();
        });
        assertThat(read.skipped()).isNotEmpty();
    }


    @Test
    @DisplayName("제안 지시는 읽은 결과에 나온 것만 근거로 쓰고, 세 칸과 읽은 곳 기록, 건너뛴 기록, 기한 요령을 담는다")
    void suggestRulesCarryGrounding() {
        assertThat(ProactiveCheckInstructions.TASK_SUGGEST_RULES)
            .contains("결과에 나온 것만 근거로 쓴다", "evidence", "why", "offer", "readIds", "readFrom", "skipped")
            .contains("휴지통", "교환과 반품 기한", "그 사이트의 작업 지식이 있으면 먼저 읽는다");
    }
}
