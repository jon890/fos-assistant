package com.bifos.assistant.context.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 지식 문서와 작업 지식 지시문이 짧은 Markdown 본문을 말하는지 본다. 기억 절에는 그 형식을 넣지 않는다. */
class KnowledgeDocumentFormatTest {

    @Test
    @DisplayName("개인 지식과 작업 지식 지시문은 본문을 짧은 절과 항목으로 쓰라고 말한다")
    void knowledgeSectionsStateMarkdownShape() {
        assertThat(InstructionTestSupport.sets().current().body(InstructionCatalog.PERSONAL_KNOWLEDGE))
            .contains("Markdown", "##", "항목 하나에 정보 하나", "가운뎃점", "번호 목록", "옛 사실은 빠뜨리지 않는다");
        assertThat(InstructionTestSupport.sets().current().body(InstructionCatalog.TASK_KNOWLEDGE))
            .contains("Markdown", "##", "항목 하나에 정보 하나", "가운뎃점", "번호 목록", "옛 사실은 빠뜨리지 않는다");
    }


    @Test
    @DisplayName("기억 절은 지식 문서 본문 형식을 말하지 않는다")
    void memorySectionSkipsDocumentShape() {
        assertThat(InstructionTestSupport.sets().current().body(InstructionCatalog.MEMORY))
            .doesNotContain("항목 하나에 정보 하나")
            .doesNotContain("## 짧은 절");
    }
}
