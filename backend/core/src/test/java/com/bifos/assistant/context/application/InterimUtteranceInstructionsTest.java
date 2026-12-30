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

/**
 * 중간 발화 절이 계획·판단 발화와 방향 변경 확인 발화를 정하고 대화 실행에만 들어가는지 본다(이슈 #3812).
 *
 * <p>모델이 실제로 도구 호출 사이에 말하는지는 가짜 Hermes 로 보일 수 없다. 여기서는 그 판단의 근거인 지시문의 규칙과 넣는 범위를 고정한다.
 */
class InterimUtteranceInstructionsTest {

    private final String body = InstructionTestSupport.sets().current().body(InstructionCatalog.INTERIM_UTTERANCE);
    private final SharedInstructions shared = new SharedInstructions(mock(ServicePlaybooks.class), InstructionTestSupport.sets());


    @Test
    @DisplayName("중간 발화 절은 긴 작업의 시작과 판단 발화, 빠른 작업의 무발화를 정한다")
    void interimUtteranceRules() {
        assertThat(body)
            .contains("도구 호출이 두 번 이상 이어지거나 오래 걸릴 것 같으면, 시작할 때 무엇을 확인할지 한 줄로 먼저 말한다",
                "도구 결과를 보고 방향이 정해지면, 그 판단을 한 줄로 말한다",
                "승인 경계에서 멈출 때는, 왜 멈추는지 한 줄로 말한다",
                "도구 한 번으로 끝나는 빠른 작업에서는 중간 발화를 하지 않는다");
    }


    @Test
    @DisplayName("방향을 바꾸면 다음 도구 호출 전에 이해한 변경, 버리는 것, 다음 행동을 담은 확인 발화를 한다")
    void steerAcknowledgementRules() {
        assertThat(body)
            .contains("작업 중간에 사용자가 방향을 바꾸면, 다음 도구 호출 전에 반드시 먼저 확인 발화를 한다",
                "확인 발화는 세 가지를 담는다: 이해한 변경, 버리는 것, 다음 행동",
                "이해가 불확실하면 추측으로 진행하지 말고, 확인 발화에서 되묻는다");
    }


    @Test
    @DisplayName("중간 발화 절은 대화 실행에만 들어가고 예약 작업과 먼저 살펴보기 실행에는 들어가지 않는다")
    void onlyInConversationScope() {
        assertThat(InstructionSections.of(InstructionSectionKey.INTERIM_UTTERANCE).scopeList())
            .containsExactly(InstructionScope.CONVERSATION);
        assertThat(shared.compose(InstructionScope.CONVERSATION, true).text()).contains("# 중간 발화");
        assertThat(shared.compose(InstructionScope.SCHEDULED, false).text()).doesNotContain("# 중간 발화");
        assertThat(shared.compose(InstructionScope.PROACTIVE, false).text()).doesNotContain("# 중간 발화");
    }
}
