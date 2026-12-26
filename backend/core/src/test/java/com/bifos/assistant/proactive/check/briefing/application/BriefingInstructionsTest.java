package com.bifos.assistant.proactive.check.briefing.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Stop;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 아침 브리핑 지시가 새 소식을 다음 일로 잇는 질문을 쓰기로 바꾸지 않는지 본다. */
class BriefingInstructionsTest {

    private static final InstructionSet SET = InstructionTestSupport.sets().current();


    @Test
    @DisplayName("새 소식이 사용자가 정해야 다음으로 이어지면 그 항목의 note에 한 번 묻거나 제안하고, 이미 묻는 일은 다시 묻지 않는다")
    void briefingAsksOnceInTheItemNote() {
        String rules = BriefingInstructions.briefing(SET, BriefingContext.EMPTY);

        assertThat(rules).contains("그 항목의 note에 할지 한 번 묻거나 제안한다");
        assertThat(rules).contains("이미 묻고 있는 일과 같으면 다시 묻지 않는다");
        assertThat(rules).contains("비밀값과 다른 사용자의 자료를 밖으로 보내지 않는다").doesNotContain("승인 없는 쓰기");
        assertThat(rules).contains("이름과 note 에 마크다운을 넣지 않는다");
        assertThat(rules).contains("확인한 글의 주소는 그 항목의 href 에 둔다");
        assertThat(rules).doesNotContain("사용자에게 권하는 한 줄로 남긴다");
    }


    @Test
    @DisplayName("브리핑 지시는 맡길 에이전트가 맡는 서비스만 맡기고 그 밖에 연결된 서비스는 직접 읽게 한다. 연결한 서비스를 모두 맡기라고 시키지 않는다")
    void briefingReadsAttachedServicesDirectly() {
        String rules = BriefingInstructions.briefing(SET, BriefingContext.EMPTY);

        assertThat(rules).contains("그 밖에 이 비서에 연결 도구가 있는 서비스는 그 도구를 직접 불러 읽는다");
        assertThat(rules).contains("「맡길 수 있는 에이전트」 code 의 에이전트가 맡는 서비스는 그 에이전트에게 agent_delegate 로 맡긴다");
        assertThat(rules).contains("그 서비스의 연결 도구가 이 비서에도 있으면 맡기지 않고 직접 읽는다");
        assertThat(rules).contains("사용자가 빼라고 적은 서비스는 읽지 않는다", "증권과 금융 계좌의 연결 도구는 「플러그인 브리핑 안내」 가 시키는 것만 쓴다");
        assertThat(rules).doesNotContain("연결한 서비스의 일은 「맡길 수 있는 에이전트」");
    }


    @Test
    @DisplayName("직접 읽다 막힌 서비스는 소식이 없다고 말하지 않고 확인하지 못했다고 적어 조용히 끝내지 않으며, 읽은 메일의 원문과 주소와 번호를 답에 옮기지 않는다")
    void briefingMarksUnreadServiceAndKeepsRawMailOut() {
        String rules = BriefingInstructions.briefing(SET, BriefingContext.EMPTY);

        assertThat(rules).contains("읽지 못한 서비스는 새 소식이나 일정이 없다고 말하지 않는다", "확인하지 못했다고 짧게 적고",
            "[SILENT] 로 답하지 않는다");
        assertThat(rules).contains("메일 주소, 전화번호, 계좌와 카드와 주문 번호, 집 주소는 답에 옮겨 적지 않고");
    }


    @Test
    @DisplayName("멈춘 일이 있으면 브리핑 지시는 자리의 주소를 사용자에게 보이는 줄에 그대로 옮기라고 한다")
    void briefingCopiesAddressIntoTheNote() {
        Stop stop = new Stop("r1", "장보기", "네이버 (naver.com) 로그인", Instant.EPOCH, true, List.of("action:r1"), "action:r1", 1L, null);
        String rules = BriefingInstructions.briefing(SET, BriefingContext.EMPTY.withStops(List.of(stop)));

        assertThat(rules).contains("멈춘 자리에 이름과 주소가 함께 있으면 그 괄호 안의 주소도 note 에 그대로 옮겨 적고, 주소만 있으면 주소만 적는다.");
    }
}
