package com.bifos.assistant.instruction.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 저장할 때와 기동할 때 같은 선언으로 글을 확인하는지 본다. */
class InstructionDeclarationTest {

    private static final InstructionDeclaration DECLARATION = new InstructionDeclaration(
        new InstructionId("sample", 1), "이름", Set.of("맡긴 일"), Set.of("limit"), Set.of("agent_report"));


    @Test
    @DisplayName("문장과 자리, 코드가 쓰는 이름이 빠지거나 모르는 문장과 자리가 있으면 그 이름만 적어 알린다")
    void namesEveryMismatch() {
        assertThat(DECLARATION.problems("## 맡긴 일\n{{limit}}개까지 `agent_report` 로 알린다.")).isEmpty();
        assertThat(DECLARATION.problems("## 다른 일\n{{count}}개까지 agent_reports 로 알린다.")).containsExactlyInAnyOrder(
            "없는 문장: 맡긴 일", "모르는 문장: 다른 일", "없는 자리: limit", "모르는 자리: count", "코드가 쓰는 이름이 없다: agent_report");
        assertThat(DECLARATION.problems(" \n")).containsExactly("글이 비었다");
    }


    @Test
    @DisplayName("문장을 나누지 않는 지시문은 ## 줄을 소제목으로 본다")
    void allowsHeadingsWithoutParts() {
        assertThat(new InstructionDeclaration(new InstructionId("sample", 1), "이름", Set.of(), Set.of(), Set.of()).problems("## 소제목\n글")).isEmpty();
    }
}
