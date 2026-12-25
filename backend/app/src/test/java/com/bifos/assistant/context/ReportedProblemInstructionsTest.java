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

/** 대화 실행의 지시문에 「문제를 말하면 고치기」 절이 드는지 확인한다(스펙 infer-and-continue 의 REQ1, REQ2). */
@BackendIntegrationTest
class ReportedProblemInstructionsTest {

    private static final String HEADER = "# 문제를 말하면 고치기";

    @Autowired
    ContextAssembler assembler;


    private String instructions(InstructionScope scope) {
        return assembler.withResponseInstructions(AssembledContext.empty(), TestContextAssemblers.USER, scope).instructions();
    }


    @Test
    @DisplayName("대화 실행에는 확인 절 바로 뒤에 고치기 절이 들고 예약과 살펴보기에는 들지 않는다")
    void sitsAfterVerifyOnlyInConversation() {
        assertThat(instructions(InstructionScope.CONVERSATION))
            .containsSubsequence("# 확인을 마치고 답하기", HEADER, "# 기억");
        assertThat(instructions(InstructionScope.SCHEDULED)).doesNotContain(HEADER);
        assertThat(instructions(InstructionScope.PROACTIVE)).doesNotContain(HEADER);
    }


    @Test
    @DisplayName("문제를 말하면 고쳐 달라는 요청으로 보고 같은 turn 에 고치는 도구까지 부르거나 맡긴다")
    void fixesInsteadOfOnlyExplaining() {
        assertThat(instructions(InstructionScope.CONVERSATION))
            .contains("고쳐 달라는 말이 없어도 고쳐 달라는 요청으로 본다")
            .contains("원인만 설명하고 답을 마치지 않는다")
            .contains("같은 turn 에 원인을 찾고, 고친 안을 만들고, 그 도구까지 부른다")
            .contains("쓰기 도구는 대화로 먼저 확인받지 않고 부른다")
            .contains("승인 카드가 뜨면 무엇을 고칠지(고칠 안) 짧게 보이고")
            .contains("이 에이전트에서는 부르지 말라고 하면 그 일을 할 수 있는 에이전트에게 agent_delegate 로 맡긴다")
            .contains("하나로 정할 수 없을 때만 선택 카드로 짧게 묻는다")
            .contains("돈이 나가는 일처럼 위험이 큰 일은 그 도구와 결제의 규칙을 그대로 따른다");
    }


    @Test
    @DisplayName("문제를 짐작하는 말은 고칠 요청으로 보고 이유만 묻거나 고치지 말라거나 의견만 구하면 고치는 도구를 부르지 않는다")
    void separatesFixRequestsFromQuestions() {
        assertThat(instructions(InstructionScope.CONVERSATION))
            .contains("문제를 짐작하며 말하는 것도 고쳐 달라는 뜻이다")
            .contains("이유만 묻거나(「왜 7시로 잡았어?」), 고치지 말라고 하거나, 의견만 구하면 고치는 도구를 부르지 않고 설명과 함께 고칠 안을 보인다");
    }


    @Test
    @DisplayName("필요 없다는 예약 알림은 지우고, 그만 봐 달라는 지켜보기는 지우지 않고 멈춘다")
    void pausesWatchInsteadOfDeleting() {
        assertThat(instructions(InstructionScope.CONVERSATION))
            .contains("앞으로 필요 없다고 하면 task_delete 로 바로 지운다")
            .contains("그만 봐 달라고 하면 지우지 않고 task_set_state 로 멈추고");
    }


    @Test
    @DisplayName("절 본문의 빈 줄은 다음 절 제목 앞에 남는다")
    void blankLinesStayInsideTheSection() {
        String conversation = instructions(InstructionScope.CONVERSATION);
        int start = conversation.indexOf(HEADER) + HEADER.length() + 2;
        String body = conversation.substring(start, conversation.indexOf("\n\n# 선택을 바꿀 사실 알리기", start));

        assertThat(body).contains("\n\n").doesNotContain("\n\n# ");
    }
}
