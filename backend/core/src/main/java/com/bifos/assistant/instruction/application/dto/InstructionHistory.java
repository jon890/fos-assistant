package com.bifos.assistant.instruction.application.dto;

import com.bifos.assistant.instruction.domain.InstructionDeclaration;
import com.bifos.assistant.instruction.domain.InstructionDocument;
import java.util.List;

/**
 * 지시문 하나의 지금 글과 버전이다.
 *
 * @param document 머리까지 읽은 지금 글
 * @param versions 새것부터의 버전. 첫 항목이 지금 글이다. 목록 읽기에서는 지금 글 하나뿐이다
 */
public record InstructionHistory(InstructionDeclaration declaration, InstructionDocument document, List<InstructionVersion> versions) {

    /** 지금 버전이다. */
    public InstructionVersion latest() {
        return versions.getFirst();
    }
}
