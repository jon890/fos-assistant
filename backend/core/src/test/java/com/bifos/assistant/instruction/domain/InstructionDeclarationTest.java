package com.bifos.assistant.instruction.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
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
    @DisplayName("비었거나 이름이 겹치는 문장, 첫 이름 앞의 글처럼 조립할 때 사라지는 글이 있으면 거절한다")
    void rejectsTextThatWouldBeDropped() {
        String part = "## 맡긴 일\n{{limit}}개까지 agent_report 로 알린다.";

        assertThat(DECLARATION.problems("앞글\n\n" + part)).containsExactly("문장의 이름이 겹치거나 첫 이름 앞에 글이 있다");
        assertThat(DECLARATION.problems(part + "\n\n" + part)).containsExactly("문장의 이름이 겹치거나 첫 이름 앞에 글이 있다");
        assertThat(new InstructionDeclaration(new InstructionId("sample", 1), "이름", Set.of("가", "나"), Set.of(), Set.of()).problems("## 가\n\n## 나\n글"))
            .containsExactly("빈 문장: 가");
    }


    @Test
    @DisplayName("문장 하나만 꺼내 자리를 채우고, 채운 값 안의 자리는 다시 읽지 않으며, 없는 문장과 값은 거절한다")
    void fillsSlotsOfOnePart() {
        String body = "## 맡긴 일\n\n{{limit}}개까지\n\nagent_report 로 알린다.\n\n## 뒤\n다른 글";

        assertThat(DECLARATION.part(body, "맡긴 일", Map.of("limit", "$1{{limit}}"))).isEqualTo("$1{{limit}}개까지\n\nagent_report 로 알린다.");
        assertThatThrownBy(() -> DECLARATION.part(body, "맡긴 일", Map.of())).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("limit");
        assertThatThrownBy(() -> DECLARATION.part(body, "없음", Map.of())).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("없음");
    }


    @Test
    @DisplayName("문장을 나누지 않는 지시문은 ## 줄을 소제목으로 본다")
    void allowsHeadingsWithoutParts() {
        assertThat(new InstructionDeclaration(new InstructionId("sample", 1), "이름", Set.of(), Set.of(), Set.of()).problems("## 소제목\n글")).isEmpty();
    }
}
