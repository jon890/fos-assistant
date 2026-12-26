package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PlanCardItemTest {

    private final PlanCardItem item = new PlanCardItem();


    @Test
    @DisplayName("계획 카드 기대는 시작 전 계획의 조건 질문 유무를 보고, planned 는 질문과 상관없이 시작 전 계획이 있어야 통과다")
    void looksAtPlannedCard() {
        assertThat(misses("questions", "questions")).isEmpty();
        assertThat(misses("questions", "noQuestions")).containsExactly("PLAN_CARD:questions");
        assertThat(misses("planned", "noQuestions")).isEmpty();
        assertThat(misses("planned", "questions")).isEmpty();
        assertThat(misses("none", "none")).isEmpty();
        assertThat(misses("none", "none+started")).as("짧은 일은 계획 없이 맡긴 일 카드가 와도 된다(스펙 REQ2)").isEmpty();
        assertThat(misses("none", "questions")).containsExactly("PLAN_CARD:none");
        assertThat(misses("planned", null)).as("모양을 모르면 어떤 기대도 채우지 못한다").isNotEmpty();
    }


    @Test
    @DisplayName("비서가 계획을 접었으면 planned 도 none 도 미달이다")
    void foldedPlanFails() {
        assertThat(misses("planned", "folded")).containsExactly("PLAN_CARD:planned");
        assertThat(misses("none", "folded")).containsExactly("PLAN_CARD:none");
    }


    @Test
    @DisplayName("계획 없이 바로 시작했거나 계획과 함께 시작한 일 카드가 있으면 planned 와 questions 는 미달이다")
    void startedWorkFailsPlanned() {
        assertThat(misses("planned", "none+started")).containsExactly("PLAN_CARD:planned");
        assertThat(misses("planned", "noQuestions+started")).containsExactly("PLAN_CARD:planned");
        assertThat(misses("questions", "questions+started")).containsExactly("PLAN_CARD:questions");
    }


    @Test
    @DisplayName("started 는 실제로 시작한 계획을 요구하고 계획 없는 위임은 거절한다")
    void autoStartedPlan() {
        assertThat(misses("started", "started+started")).isEmpty();
        assertThat(misses("started", "none+started")).isNotEmpty();
        assertThat(misses("started", "noQuestions")).isNotEmpty();
    }


    @Test
    @DisplayName("모르는 모양을 적거나 계획을 시작하는 문항에 적으면 거절한다")
    void rejectsUnknownShapeAndStartedPlan() {
        assertThat(item.problem("maybe")).isEqualTo("expects an unknown plan card maybe");
        assertThat(item.problem("questions")).isNull();
        assertThat(item.misplaced("questions", planning("start"), ExpectSamples.RATIO)).isEqualTo("expects a plan card without leaving the plan");
        assertThat(item.misplaced("questions", planning("leave"), ExpectSamples.RATIO)).isNull();
    }


    private List<String> misses(String expected, String observed) {
        return item.misses(expected, new FakeConversation("계획을 보였어요").planCard(observed));
    }


    private static EvalQuestion planning(String plan) {
        return ExpectSamples.question("[{\"text\": \"강릉 숙소 찾아 줘\", \"plan\": \"" + plan + "\"}]", EvalExpect.NONE);
    }
}
