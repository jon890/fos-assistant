package com.bifos.assistant.context.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.dto.InstructionScope;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 사람과 대화하는 turn 의 지시문에 일을 나눠 맡기는 길을 넣는지 본다(docs/features/agent/plan-preview/design.md 의 「비서의 지시」).
 *
 * <p>모델이 실제로 승인 없이 바로 시작하는지는 가짜 Hermes 로 보일 수 없다. 여기서는 그 판단의 근거인 지시문의 조건과 넣는 범위를 고정하고, 실제 행동은 품질 묶음
 * {@code plan-preview} 가 본다.
 */
class PlanPreviewInstructionsTest {

    private static PlanPreviewInstructions instructions(boolean planPreview) {
        return new PlanPreviewInstructions(() -> planPreview);
    }


    @Test
    @DisplayName("대화 turn 의 지시문 끝에 일을 나눠 맡기는 길을 넣고, 계획 승인이나 화면 도구 금지, 다시 묻기를 시키지 않는다")
    void appendsDelegationPathWithoutApproval() {
        AssembledContext result = instructions(true).appendTo(new AssembledContext("공통 지침", 5), InstructionScope.CONVERSATION);

        assertThat(result.instructions())
            .startsWith("공통 지침\n\n# ")
            .contains("agent_delegate_steps", "preview: true", "purchase_scope", "결제 최종 단추는 사용자가 누른다", "plan_only", "ask_user", "/connections")
            .doesNotContain("먼저 보인다", "화면 도구", "질문 카드에서 고름", "이대로 시작");
        assertThat(result.chars()).as("실행 기록의 문맥 길이도 더한 글과 같다").isEqualTo(result.instructions().length());
    }


    @Test
    @DisplayName("계획 설정이 꺼져 있으면 대화 turn 의 지시문을 바꾸지 않는다")
    void leavesInstructionsWhenPlanPreviewIsOff() {
        AssembledContext context = new AssembledContext("공통 지침", 5);

        assertThat(instructions(false).appendTo(context, InstructionScope.CONVERSATION)).isSameAs(context);
    }


    @Test
    @DisplayName("예약 작업과 먼저 살펴보기 범위의 turn 은 계획을 만들지 못하므로 규칙을 넣지 않는다")
    void skipsUnattendedScopes() {
        AssembledContext context = new AssembledContext("공통 지침", 5);
        PlanPreviewInstructions on = instructions(true);

        assertThat(on.appendTo(context, InstructionScope.SCHEDULED)).isSameAs(context);
        assertThat(on.appendTo(context, InstructionScope.PROACTIVE)).isSameAs(context);
    }
}
