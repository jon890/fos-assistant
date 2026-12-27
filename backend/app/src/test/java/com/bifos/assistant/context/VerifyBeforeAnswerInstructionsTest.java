package com.bifos.assistant.context;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.TestContextAssemblers;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 대화 실행의 지시문에 「확인을 마치고 답하기」 절이 드는지 확인한다(스펙 answer-quality DECISION31, DECISION52). */
@BackendIntegrationTest
class VerifyBeforeAnswerInstructionsTest {

    private static final String HEADER = "# 확인을 마치고 답하기";

    @Autowired
    ContextAssembler assembler;


    private String instructions(InstructionScope scope) {
        return assembler.withResponseInstructions(AssembledContext.empty(), TestContextAssemblers.USER, scope).instructions();
    }


    @Test
    @DisplayName("대화 실행에는 최신 정보와 출처 절 바로 뒤에 확인 절이 들고 예약과 살펴보기에는 들지 않는다")
    void sitsAfterSearchOnlyInConversation() {
        assertThat(instructions(InstructionScope.CONVERSATION))
            .containsSubsequence("# 최신 정보와 출처", HEADER, "# 기억");
        assertThat(instructions(InstructionScope.SCHEDULED)).doesNotContain(HEADER);
        assertThat(instructions(InstructionScope.PROACTIVE)).doesNotContain(HEADER);
    }


    @Test
    @DisplayName("사용자가 물은 기준에 답하는 사실은 검색 한두 번으로 멈추지 않고 다른 출처와 브라우저까지 써서 찾는다")
    void researchesUntilTheAskedCriterionIsAnswered() {
        assertThat(instructions(InstructionScope.CONVERSATION))
            .contains("무엇이 확인돼야 하는지 먼저 정한다")
            .contains("질의를 바꾼 web_search, 공식 페이지와 다른 출처, 브라우저로 이어서 조사한다")
            .contains("한두 번으로 멈추지 않고")
            .contains("반대 근거");
    }


    @Test
    @DisplayName("끝내 못 찾은 것은 답에 쓰지 않고, 모르면 손해를 볼 수 있거나 콕 집어 물은 것만 알 방법과 함께 한 번 알린다")
    void mentionsOnlyUnknownsThatMatter() {
        assertThat(instructions(InstructionScope.CONVERSATION))
            .contains("추천과 판단은 확인한 사실을 근거로 밝히고 그보다 넓게 말하지 않는다")
            .contains("끝내 찾지 못한 것은 사용자에게 하는 답에 쓰지 않는다")
            .contains("답을 보내기 전에 표와 글을 다시 읽고 고친다")
            .contains("가격과 배송비 말고는 한 칸이라도 못 채운 표의 항목을 줄째 뺀다")
            .contains("맡긴 조사가 찾지 못했다고 알린 것도 이어서 찾고")
            .contains("모르면 돈, 안전, 일정에서 손해를 볼 수 있는 것과 콕 집어 물은 것 자체만 찾지 못했다고 한 번 알리고")
            .contains("알 방법이나 다음에 할 일을 함께 말한다")
            .doesNotContain("확인하지 못한 값은 미확인이라고", "확인하지 못한 값은 미확인으로", "한 번만 모아 적고");
    }


    @Test
    @DisplayName("물은 가게의 매출을 못 찾았을 때 다른 업체의 매출처럼 물은 대상이 아닌 것의 값을 답으로 주지 않는다")
    void doesNotAnswerWithAnotherSubjectsValue() {
        assertThat(instructions(InstructionScope.CONVERSATION)).contains("물은 대상이 아닌 것의 값은 답으로 주지 않는다");
    }


    @Test
    @DisplayName("다른 에이전트가 맡긴 일을 보고할 때는 표의 항목을 빼지 않고 못 찾은 조건을 적어, 맡긴 쪽이 이어서 찾을 수 있게 한다")
    void reportsUnknownsToTheDelegatingAgent() {
        assertThat(instructions(InstructionScope.CONVERSATION))
            .contains("다른 에이전트가 맡긴 일의 결과를 보고할 때는 예외다. 표의 항목을 빼지 않고, 못 찾은 조건과 찾아본 곳을 모두 적는다");
    }


    @Test
    @DisplayName("사이트에서 한 쓰기는 내역에서 본 것으로 됐다고 하고, 못 찾은 것을 빼는 조사 규칙을 쓰지 않으며, 제출은 한 번만 한다")
    void checksSiteWritesBeforeSayingDone() {
        assertThat(instructions(InstructionScope.CONVERSATION))
            .contains("이 문단은 조사에만 쓴다. 사이트에서 한 쓰기의 결과는 다음 문단을 따르고, 확인하지 못했어도 답에 적는다")
            .contains("완료 문구만 보이면 내역이나 목록을 한 번 더 읽는다")
            .contains("완료 문구에 이름이나 상품명이 들어 있어도 그 문구만으로는 근거가 아니다")
            .contains("내역에서 확인한 것은 아니라고 함께 적는다")
            .contains("본 근거 없이 됐다고만 했으면 직접 한 번 읽고 답한다. 확인하지 못했다고 했으면 그대로 사용자에게 전한다")
            .contains("제출은 한 번만 한다")
            .contains("내역을 볼 수 없으면 두 번 들어갈 수 있다고 알리고 그래도 할지 한 번 물어, 하라고 할 때만 제출한다")
            .contains("실패가 분명히 보이면 더 읽지 않고 되지 않았다고 알린다")
            .doesNotContain("쓰기를 마치면 화면이나 조회로 결과를 확인하고");
        assertThat(instructions(InstructionScope.SCHEDULED)).doesNotContain("제출은 한 번만 한다");
    }


    @Test
    @DisplayName("모든 실행은 확인하지 않은 값을 지어내지 않고, 결제하거나 더할 금액과 배송비, 배송지를 모르면 미확인으로 알린다")
    void keepsMoneyUnknownsInEveryScope() {
        for (InstructionScope scope : InstructionScope.values()) {
            assertThat(instructions(scope))
                .contains("확인하지 않은 금액, 날짜, 출처를 지어내지 않는다")
                .contains("결제하거나 더할 금액, 배송비, 배송지를 모르면 미확인이라고 쓰고 합계에 넣지 않는다");
        }
    }


    @Test
    @DisplayName("웹에서 찾을 수 있는 정보는 묻기 전에 찾고, 사용자에게는 꼭 필요한 하나만 묻고 맡긴 결과는 보충 글 대신 합친 전체 답으로 다시 쓴다")
    void asksOnceAndMergesDelegatedResults() {
        assertThat(instructions(InstructionScope.CONVERSATION))
            .contains("웹에서 찾을 수 있는 정보는 사용자에게 묻기 전에 web_search 로 찾는다")
            .contains("꼭 필요한 하나만 콕 집어 묻는다")
            .contains("앞 답에 덧붙이는 보충 글을 쓰지 않고, 앞 답과 새로 안 것을 합친 전체 답 하나를 다시 쓴다")
            .contains("앞 답의 표와 금액 근거도 그 답에 다시 넣는다")
            .doesNotContain("앞 답을 되풀이하지 않고");
    }
}
