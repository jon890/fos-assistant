package com.bifos.assistant.context.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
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
    @DisplayName("대화 turn 의 지시문 끝에 일을 나눠 맡길 때 쓰는 도구와 인자 이름, 연결 화면 주소를 넣는다")
    void appendsDelegationPathWithoutApproval() {
        AssembledContext result = instructions(true).appendTo(new AssembledContext("공통 지침", 5).withInstructionSet(InstructionTestSupport.sets().current()), InstructionScope.CONVERSATION);

        assertThat(result.instructions())
            .startsWith("공통 지침\n\n# ")
            .contains("agent_delegate_steps", "preview: true", "purchase_scope", "plan_only", "ask_user", "/connections")
            .as("후보 탐색을 먼저 시작하고 사람의 마지막 선택 승인과 결제 인증을 기다린다")
            .contains("후보 비교부터 결제 확인까지는 하나의 BUY 단계로 맡긴다", "예산이나 상품 옵션을 정하지 않았어도 후보 탐색부터 시작한다",
                "사용자가 정하지 않은 상품이나 포장 단위를 계획에서 미리 확정하지 않는다", "실제 주문 내역을 먼저 찾아", "더 나은 단위 가격이나 혜택을 내건 구성은 실제 상세를 열어 확인",
                "구매 담당에게 이번 사용자 질문 원문을 서버가 직접 전달한다", "known 에는 이번 질문에서 사용자가 직접 지정한 제한과 사용자가 직접 정한 지속 선호만 쓴다",
                "금액 구매 진행을 승인하면 비서가 결제 단추를 누른다", "결제 인증은 사람이 직접 한다", "비교한 후보와 구성별 금액", "추천과 근거, 사용자가 할 다음 행동을 쓴다")
            .doesNotContain("결제 최종 단추는 사용자가 누른다");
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
