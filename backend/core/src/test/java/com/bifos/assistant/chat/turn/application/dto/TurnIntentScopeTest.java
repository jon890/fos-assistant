package com.bifos.assistant.chat.turn.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.context.application.dto.InstructionScope;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** turn 에 넣을 공통 답변 지침의 범위를 의도별로 본다. */
class TurnIntentScopeTest {

    @Test
    @DisplayName("사람이 보낸 turn 과 사람이 있는 트리의 결과를 전하는 turn 은 대화 범위다")
    void conversationTurns() {
        assertThat(TurnIntent.scope(new TurnIntent.Fresh())).isEqualTo(InstructionScope.CONVERSATION);
        assertThat(TurnIntent.scope(new TurnIntent.RetryQuestion(null))).isEqualTo(InstructionScope.CONVERSATION);
        assertThat(TurnIntent.scope(new TurnIntent.DelegationResults(null, false, List.of())))
            .isEqualTo(InstructionScope.CONVERSATION);
        assertThat(TurnIntent.scope(new TurnIntent.DelegationResults(null, true, List.of())))
            .isEqualTo(InstructionScope.CONVERSATION);
    }


    @Test
    @DisplayName("예약 작업과 사람이 없는 트리의 결과를 전하는 turn 은 예약 범위이고 먼저 살펴보기는 살펴보기 범위다")
    void unattendedTurns() {
        assertThat(TurnIntent.scope(new TurnIntent.Scheduled("알림"))).isEqualTo(InstructionScope.SCHEDULED);
        assertThat(TurnIntent.scope(new TurnIntent.DelegationResults(null, false, List.of(), true)))
            .isEqualTo(InstructionScope.SCHEDULED);
        assertThat(TurnIntent.scope(new TurnIntent.ProactiveCheck(null))).isEqualTo(InstructionScope.PROACTIVE);
    }


    @Test
    @DisplayName("예약 작업이 맡긴 일과 그 일이 질문을 올려 따로 돈 결과도 처음 전할 때와 다시 전할 때 모두 이미 정한 값을 다시 묻지 말라는 글을 받는다")
    void unattendedResultsKeepSettledChoices() {
        for (boolean retry : List.of(false, true)) {
            TurnIntent fromUnattended = new TurnIntent.DelegationResults(null, retry, List.of(), true);
            TurnIntent ownResult = new TurnIntent.DelegationResults(null, retry, List.of(), false, true, true, false, false, false, null, null);
            assertThat(List.of(fromUnattended, ownResult)).as("다시 전달: " + retry)
                .allSatisfy(intent -> assertThat(TurnIntent.instructionFor(intent)).contains(TurnIntent.SETTLED_CHOICE_RULE));
        }
    }


    @Test
    @DisplayName("이미 정한 값은 알려 주면 다시 하겠다고 쓰지도, 선택 카드로 묻지도 않고 맡은 에이전트의 글에 있는 그런 말도 빼게 한다")
    void settledChoiceRuleForbidsAskingAgain() {
        assertThat(TurnIntent.SETTLED_CHOICE_RULE)
            .contains("알려 주면 다시 하겠다고 쓰지 않고", "선택 카드로도 묻지 않는다", "그런 말이 있으면 뺀다");
    }


    @Test
    @DisplayName("다음 행동 제안과 필요한 질문을 먼저 허용한 뒤 이미 정한 조건만 다시 묻지 않게 한다")
    void settledChoiceRuleKeepsOtherQuestions() {
        assertThat(TurnIntent.SETTLED_CHOICE_RULE)
            .containsSubsequence("다음 행동을 제안하는 카드", "값이 없어 부탁한 일을 하지 못했을 때", "결제, 보내기, 지우기", "막지 않는다",
                "스스로 정했거나 정하지 않고 둔 조건은", "선택 카드로도 묻지 않는다");
    }


    @Test
    @DisplayName("점검 자리에서 결과를 전하는 turn 은 다시 전할 때도 앞 답을 다시 쓰라는 글 대신 새로 나온 것만 적으라는 글을 받는다")
    void checkSpotDoesNotRepeatEarlierAnswer() {
        for (boolean retry : List.of(false, true)) {
            for (boolean unattended : List.of(false, true)) {
                assertThat(TurnIntent.instructionFor(
                    new TurnIntent.DelegationResults(null, retry, List.of(), unattended, false, true, false, false, true, null, null)))
                        .contains(TurnIntent.CHECK_SPOT_RULE, TurnIntent.RESULT_HANDLING_RULES)
                        .doesNotContain(TurnIntent.FULL_ANSWER_RULE)
                        .doesNotContain(TurnIntent.OWN_RESULT_RULE);
            }
        }
        assertThat(TurnIntent.CHECK_SPOT_RULE).as("발견이 없어도 질문이나 제안이 있으면 블록을 둔다")
            .contains("새로 나온 발견, 질문, 제안 가운데 하나라도 있을 때만");
        assertThat(TurnIntent.instructionFor(new TurnIntent.DelegationResults(null, false, List.of())))
            .contains(TurnIntent.FULL_ANSWER_RULE)
            .doesNotContain(TurnIntent.CHECK_SPOT_RULE);
    }
}
