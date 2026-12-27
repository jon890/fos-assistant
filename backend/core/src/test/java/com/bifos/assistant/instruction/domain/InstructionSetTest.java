package com.bifos.assistant.instruction.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.List;
import java.util.TreeMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 도구 설명은 본문과 함께 머리의 영어 요지까지 있어야 한 벌이 되는지 본다. */
class InstructionSetTest {

    private static final InstructionDeclaration TOOL = ToolInstructions.of(McpToolName.CONVERSATION_READ).orElseThrow();
    private static final String BODY = "conversation_search 가 준 message 번호로 읽는다. cut 과 isError 를 본다.";


    @Test
    @DisplayName("도구 설명은 머리의 영어 요지를 함께 주고, 요지가 없거나 비었으면 한 벌을 만들지 않는다")
    void requiresLeadForTools() {
        assertThat(set("lead: Read one past message.\n").lead(TOOL)).isEqualTo("Read one past message.");
        for (String header : List.of("", "lead: \n")) {
            assertThatThrownBy(() -> set(header)).as(header).isInstanceOf(IncompleteInstructionsException.class).hasMessageContaining("영어 요지가 없다");
        }
    }


    private static InstructionSet set(String header) {
        InstructionId id = TOOL.id();
        String content = "---\nkey: " + id.key() + "\ncontract: " + id.contract() + "\n" + header + "---\n" + BODY;
        InstructionEdition edition = new InstructionEdition(new TreeMap<>()).with(id, 1);
        return InstructionSet.of(new InstructionCatalog(List.of(TOOL)),
            List.of(new StoredInstruction(id.documentKey(), 1, content), new StoredInstruction(InstructionId.EDITION_DOCUMENT, 1, edition.render())));
    }
}
