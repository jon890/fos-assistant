package com.bifos.assistant.context.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.context.application.dto.InstructionSectionKey;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class QueryRevisionInstructionsTest {

    private final String body = InstructionTestSupport.sets().current().body(InstructionCatalog.QUERY_REVISION);
    private final SharedInstructions shared = new SharedInstructions(mock(ServicePlaybooks.class), InstructionTestSupport.sets());


    @Test
    @DisplayName("바뀐 조건으로 이전 결과를 다시 확인하고 다음 조회와 답에 반영한다")
    void reviseQueryAndAnswer() {
        assertThat(body)
            .contains("바뀐 조건을 다음 조회와 최종 답에 반영한다", "바꾸지 않은 조건은 유지", "취소한 범위는 더 조회하지 않는다",
                "이미 시작한 조회 결과도 새 조건으로 다시 살핀다", "맞지 않는 결과는 빼고", "근거가 부족하면 새 조건으로 다시 조회한다",
                "실제로 적용한 조건과 확인한 결과", "확인하지 못한 조건은 그 사실을 밝힌다", "요청을 받았다는 이유만으로 반영했다고 말하지 않는다");
    }


    @Test
    @DisplayName("안내가 없어도 조회를 이어 가되 취소와 모호한 조건, 별도 승인은 구분한다")
    void optionalProgress() {
        assertThat(body)
            .contains("중간 안내를 보내지 못해도 명확한 조건으로 하는 조회는 계속한다", "빠른 조회에서는 생략한다",
                "조회 자체를 취소하면 멈춘다", "바뀐 조건이 모호해 결과가 달라지면 그 부분만 되묻는다", "별도 승인이 필요한 행동은 승인 전까지 멈춘다")
            .doesNotContain("반드시 먼저 확인 발화");
    }


    @Test
    @DisplayName("조회 조건 변경 절은 대화 실행에만 들어가고 예약 작업과 먼저 살펴보기 실행에는 들어가지 않는다")
    void onlyInConversationScope() {
        assertThat(InstructionSections.of(InstructionSectionKey.QUERY_REVISION).scopeList())
            .containsExactly(InstructionScope.CONVERSATION);
        assertThat(shared.compose(InstructionScope.CONVERSATION, true).text()).contains("# 조회 조건 변경");
        assertThat(shared.compose(InstructionScope.SCHEDULED, false).text()).doesNotContain("# 조회 조건 변경");
        assertThat(shared.compose(InstructionScope.PROACTIVE, false).text()).doesNotContain("# 조회 조건 변경");
    }
}
