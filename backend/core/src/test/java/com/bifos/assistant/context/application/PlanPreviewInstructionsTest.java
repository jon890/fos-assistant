package com.bifos.assistant.context.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.dto.InstructionScope;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 사람과 대화하는 turn 의 지시문에 계획 카드를 먼저 보이라는 규칙을 넣는지 본다(docs/features/agent/plan-preview/design.md 의 「비서의 지시」).
 *
 * <p>모델이 실제로 계획을 먼저 보이는지는 가짜 Hermes 로 보일 수 없다. 여기서는 그 판단의 근거인 지시문의 글과 넣는 조건을 고정하고, 실제 행동은 품질 묶음
 * {@code plan-preview} 가 본다.
 */
class PlanPreviewInstructionsTest {

    private static PlanPreviewInstructions instructions(boolean planPreview) {
        return new PlanPreviewInstructions(() -> planPreview);
    }


    @Test
    @DisplayName("계획 카드가 켜진 대화 turn 의 지시문 끝에, 내 도구로 할 수 있는 사이트 일도 화면 도구를 쓰기 전에 계획 카드를 먼저 보이라는 규칙을 넣는다")
    void appendsPlanFirstRuleToConversationTurn() {
        AssembledContext result = instructions(true).appendTo(new AssembledContext("공통 지침", 5), InstructionScope.CONVERSATION);

        assertThat(result.instructions())
            .startsWith("공통 지침\n\n# 맡기기 전 계획 카드")
            .contains("preview: true", "계획 카드를 보이기 전에는 화면 도구", "돈이 드는 일", "/connections",
                "조건이 갖춰진 계획은 서버가 바로 진행한다");
        assertThat(result.chars()).as("실행 기록의 문맥 길이도 더한 글과 같다").isEqualTo(result.instructions().length());
    }


    @Test
    @DisplayName("플러그인 쓰기 한 건은 계획 카드 없이 진행하되 화면 조작과 유료 작업과 여러 작업에는 예외를 적용하지 않는다")
    void skipsPlanForSinglePluginWrite() {
        AssembledContext result = instructions(true).appendTo(new AssembledContext("공통 지침", 5), InstructionScope.CONVERSATION);

        assertThat(result.instructions()).contains(
            "내게 연결된 플러그인 도구로 쓰기 한 건을 처리하는 일은 필요한 첨부와 조건을 확인하고 계획 카드 없이 바로 한다",
            "사전 조회와 요약, 결과 확인은 그 한 건에 포함한다", "agent_delegate, agent_delegate_steps 를 부르지 않고 내가 직접 한다",
            "화면을 조작하거나 돈이 드는 일, 따로 할 작업이 여럿인 일에는 이 예외를 쓰지 않는다");
    }


    @Test
    @DisplayName("현재 지원하지 않는 플러그인은 재연결을 권하지 않고 이전 연결을 확인할 화면을 안내한다")
    void distinguishesUnsupportedPluginFromUnconnectedPlugin() {
        AssembledContext result = instructions(true).appendTo(new AssembledContext("공통 지침", 5), InstructionScope.CONVERSATION);

        assertThat(result.instructions()).contains(
            "제공 중이고 연결되지 않은 플러그인으로 확인한 경우에만 「외부 서비스 연결」(/connections)에서 연결하도록 안내한다",
            "목록에 없으면 지금 쓸 수 없다고 알린다",
            "이전 연결이 없거나 삭제됐다고 말하지 않는다",
            "예전 연결을 언급하면 「외부 서비스 연결」(/connections)에서 기록을 확인하도록 안내한다",
            "사이트 연결은 플러그인이 없어도 공통 지침의 외부 서비스 연결 절차를 따른다");
    }


    @Test
    @DisplayName("사용자가 맡은 에이전트가 직접 묻게 하라고 한 조건은 계획의 질문으로 옮기지 말고 그 단계의 일 글에 ask_user 로 물으라고 적으라는 규칙을 넣는다")
    void keepsDelegatedAskOutOfPlanQuestions() {
        AssembledContext result = instructions(true).appendTo(new AssembledContext("공통 지침", 5), InstructionScope.CONVERSATION);

        assertThat(result.instructions()).contains(
            "맡은 에이전트가 직접 자기에게 묻고 정하게 하라고 했으면 그 조건은 계획의 questions 에 넣지 않는다",
            "ask_user 로 사용자에게 물어 정하라고 적는다");
    }


    @Test
    @DisplayName("질문 카드에서 고른 답으로 남긴 기억은 정해진 조건으로 넘기지 말고, 맡은 에이전트가 ask_user 로 묻되 그 기억을 권장으로 고르게 적으라는 규칙을 넣는다")
    void passesCardMemoryAsRecommendationNotCondition() {
        AssembledContext result = instructions(true).appendTo(new AssembledContext("공통 지침", 5), InstructionScope.CONVERSATION);

        assertThat(result.instructions()).contains(
            "‘질문 카드에서 고름’ 이 적힌 선호는 질문 카드 답에서 넓혀 남긴 것이라 정해진 조건이 아니다",
            "계획의 questions 에 넣지 않고, 단계의 task 에도 정해진 조건으로 적지 않는다",
            "ask_user 로 물어 정하되 기억한 선호를 권장으로 고르라고 적는다",
            "직접 말해 둔 선호는 정해진 조건으로 적는다");
    }


    @Test
    @DisplayName("계획 카드 설정이 꺼져 있으면 대화 turn 의 지시문을 바꾸지 않는다")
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
