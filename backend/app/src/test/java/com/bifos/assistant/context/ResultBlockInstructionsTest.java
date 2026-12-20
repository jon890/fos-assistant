package com.bifos.assistant.context;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.TestContextAssemblers;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

/** 모든 실행의 공통 지시문에 「정리된 결과」 절이 드는지 확인한다(warm-companion 스펙 REQ7, DECISION19). */
@BackendIntegrationTest
class ResultBlockInstructionsTest {

    private static final String HEADER = "# 정리된 결과";

    @Autowired
    ContextAssembler assembler;


    private String instructions(InstructionScope scope) {
        return assembler.withResponseInstructions(AssembledContext.empty(), TestContextAssemblers.USER, scope).instructions();
    }


    @ParameterizedTest
    @EnumSource(InstructionScope.class)
    @DisplayName("모든 범위에서 결과 블록 절이 답변 형식 바로 다음, 도구 호출 앞에 같은 글로 든다")
    void sectionSitsAfterAnswerFormat(InstructionScope scope) {
        String instructions = instructions(scope);

        assertThat(instructions)
            .containsSubsequence("# 답변 형식", HEADER, "# 도구 호출")
            .contains("<result title=\"", "<item ", "</result>", "화면은 더하지 않으므로")
            .contains("내역을 물으면 focus=\"list\"", "총액을 물으면 focus=\"total\"", "둘 다 물으면 focus=\"list\"")
            .contains("비용 표", "지금처럼 표로 쓴다", "JSON 결과 블록과는 다른 것이다");
        assertThat(instructions(scope)).as("실행마다 같은 글이라 프롬프트 캐시를 깨지 않는다").isEqualTo(instructions);
        assertThat(instructions.split("# 정리된 결과\n\n", 2)[1].split("\n\n# 도구 호출", 2)[0])
            .as("다음 절 제목 앞까지가 이 절이고, 예시와 쓰는 법 사이에 빈 줄이 있다")
            .contains("</result>", "그림 문자 하나로", "\n\n");
    }


    @ParameterizedTest
    @EnumSource(InstructionScope.class)
    @DisplayName("답변 형식 절은 기록을 세고 더하는 답과 상품 후보를 결과 블록으로 돌린다")
    void tableRuleDefersToResultBlock(InstructionScope scope) {
        String format = instructions(scope).split("# 정리된 결과", 2)[0];
        assertThat(format).as("화면이 읽는 블록 이름").contains("<result>");
    }
}
