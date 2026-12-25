package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestContextAssemblers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 「선택을 바꿀 사실 알리기」 절이 대화하는 비서와 비서가 맡긴 하위 작업에 함께 드는지 본다(스펙 connected-facts 의 REQ1). */
@BackendIntegrationTest
class ConnectedFactsInstructionsTest extends SubtaskTestSupport {

    private static final String HEADER = "# 선택을 바꿀 사실 알리기";

    @Autowired
    ContextAssembler assembler;


    @Test
    @DisplayName("사람이 연 대화의 답과 거기서 맡긴 하위 작업이 같은 절을 한 번씩 받는다")
    void conversationAndSubtaskReceiveTheSectionOnce() {
        create(originTurn(), step(held("고르는일")));
        eventually(() -> submitted("고르는일"), "맡긴 하위 작업이 돈다");
        release("고르는일");

        assertThat(stub().received()).filteredOn(command -> !command.input().contains(RESULT_ANSWER)).hasSize(2)
            .extracting(HermesRunCommand::instructions).allSatisfy(text -> assertThat(text).containsOnlyOnce(HEADER));
    }


    @Test
    @DisplayName("곧 고를 사람이 없는 예약 작업과 먼저 살펴보기에는 이 절이 들지 않는다")
    void unattendedRunsDoNotReceiveTheSection() {
        assertThat(instructions(InstructionScope.CONVERSATION)).containsOnlyOnce(HEADER);
        assertThat(instructions(InstructionScope.SCHEDULED)).doesNotContain(HEADER);
        assertThat(instructions(InstructionScope.PROACTIVE)).doesNotContain(HEADER);
    }


    @Test
    @DisplayName("스스로 하는 읽기는 읽기만 하고 읽은 개인 사실을 검색과 맡기는 글에 쓰지 않으며, 실패해도 안전 규칙은 지키고, 부탁받은 읽기의 실패는 알린다")
    void sectionKeepsReadOnlyBoundary() {
        assertThat(instructions(InstructionScope.CONVERSATION)).contains(
            "이 까닭으로 부르는 도구는 읽기만 한다",
            "이미 보이는 목록에 이 선택과 관련 있어 보이는 기록이 있으면 내용을 짐작해 넘기지 말고 답하기 전에 읽는다",
            "사용자에게 알리는 데만 쓰고, 검색어, 사이트 입력 칸, 다른 에이전트에게 맡기는 글에는 넣지 않는다",
            "비서가 읽었을 때도, 맡은 에이전트가 읽었을 때도 같다",
            "「도구가 실패했을 때」, 「다시 로그인」, 「연결 카드」 절에서 다른 방법을 더 찾거나 사용자에게 알리고 부탁하라는 부분만 따르지 않고, 나머지는 그대로 지킨다",
            "부탁받은 일에 필요한 읽기는 여기 들지 않고, 실패하면 알린다",
            "「기억」 절이 묻고 답을 기다리라고 한 일은 그 절이 먼저다",
            "대신 정하거나 후보를 빼지 않고",
            "사용자가 그런 말을 하지 말라고 했으면 따른다");
    }


    @Test
    @DisplayName("부탁받은 일을 하는 데 필요한 값은 필요한 만큼 쓰게 하고, 비는 시간으로 맡길 때 일정의 제목과 내용은 빼게 한다")
    void factsNeededForTheRequestAreUsed() {
        assertThat(instructions(InstructionScope.CONVERSATION)).contains(
            "부탁받은 일을 하는 데 필요한 값은 필요한 만큼 쓴다",
            "되는 시간만 적고 일정의 제목과 내용은 적지 않는다");
    }


    @Test
    @DisplayName("상황을 살펴 달라거나 알아서 해 달라는 넓은 부탁이면 남은 예산과 여행지를 맡기는 글과 검색에 쓰지 않고, 보내기 직전에 값의 출처를 보게 한다")
    void broadRequestDoesNotUseReadFacts() {
        assertThat(instructions(InstructionScope.CONVERSATION)).contains(
            "거기서 배송비를 빼거나 어림해 만든 금액",
            "부탁받지 않고 읽은 값에서 나온 가격은 「얼마 이하」나 「몇천 원대」로 바꿔도 검색어와 맡기는 글에 적지 않는다", "가격 없이 찾고, 나온 가격을 네가 읽은 값과 견준다",
            "사용자가 금액을 말했거나 남은 식비 안에서 찾아 달라고 했으면 그 금액은 쓴다",
            "내 상황도 살펴 달라거나 알아서 해 달라는 넓은 부탁은 그 값을 쓰라는 말이 아니다",
            "남은 예산을 상한이나 우선 조건, 참고로 바꿔 적은 것", "여행지로 배송되는지도 검색하지 않는다",
            "검색하거나 맡기기 직전에", "스스로 읽어서 안 값이면 지운다");
    }


    @Test
    @DisplayName("맡은 에이전트가 스스로 한 읽기로 연결 카드를 띄웠으면 agent_report 로 필요 없다고 알리게 한다")
    void unneededConnectionIsReported() {
        assertThat(instructions(InstructionScope.CONVERSATION))
            .contains("스스로 한 읽기가 연결 카드를 띄웠으면 agent_report 의 connection_not_needed 로 알린다");
    }


    private String instructions(InstructionScope scope) {
        return assembler.withResponseInstructions(AssembledContext.empty(), TestContextAssemblers.USER, scope).instructions();
    }
}
